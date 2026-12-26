"""On-demand Khmer dub builder using OpenRouter (Fish Audio free TTS + chat translation).

Reads an SRT/VTT transcript, translates cues to Khmer unless the source is already
Khmer, synthesizes each cue with Fish Audio free speech models, assembles a
timeline-aligned WAV, and writes a Khmer VTT plus a JSON manifest.

The OpenRouter API key is read only from the OPENROUTER_API_KEY environment
variable. It is never written to output files or logs.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
import wave
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from pathlib import Path

OPENROUTER_BASE = "https://openrouter.ai/api/v1"
DEFAULT_TRANSLATE_MODEL = "deepseek/deepseek-chat-v3.1"
DEFAULT_TRANSLATE_FALLBACKS = (
    "qwen/qwen3-235b-a22b-2507",
    "meta-llama/llama-3.3-70b-instruct",
)
DEFAULT_TTS_MODELS = (
    "fish-audio/s3-pro:free",
    "fish-audio/s2.1-pro-free:free",
)
SAMPLE_RATE = 44100
BYTES_PER_SAMPLE = 2  # signed 16-bit little-endian mono
BYTES_PER_MS = SAMPLE_RATE * BYTES_PER_SAMPLE / 1000.0
KHMER_RE = re.compile(r"[ក-៿]")
TIMESTAMP_RE = re.compile(
    r"(\d{1,3}):(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,3}):(\d{2}):(\d{2})[.,](\d{3})"
)
SHORT_TIMESTAMP_RE = re.compile(
    r"(\d{1,3}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,3}):(\d{2})[.,](\d{3})"
)
TAG_RE = re.compile(r"<[^>]+>")


@dataclass
class Cue:
    index: int
    start_ms: int
    end_ms: int
    text: str
    khmer: str | None = None


def _ms(hours: str, minutes: str, seconds: str, millis: str) -> int:
    return ((int(hours) * 60 + int(minutes)) * 60 + int(seconds)) * 1000 + int(millis)


def parse_subtitles(raw: str) -> list[Cue]:
    """Parse SRT or WebVTT into cues with millisecond timings."""
    text = raw.lstrip("﻿").replace("\r\n", "\n").replace("\r", "\n")
    blocks = re.split(r"\n\s*\n", text)
    cues: list[Cue] = []
    for block in blocks:
        lines = [line.strip() for line in block.split("\n") if line.strip()]
        if not lines:
            continue
        if lines[0].startswith(("WEBVTT", "NOTE", "STYLE", "REGION")):
            lines = lines[1:]
            if not lines:
                continue
        # Optional cue identifier (numeric SRT or named WebVTT).
        if len(lines) > 1 and "-->" not in lines[0]:
            lines = lines[1:]
        if not lines:
            continue
        match = TIMESTAMP_RE.search(lines[0])
        if match:
            start = _ms(*match.groups()[:4])
            end = _ms(*match.groups()[4:])
        else:
            short = SHORT_TIMESTAMP_RE.search(lines[0])
            if not short:
                continue
            start = _ms("0", short.group(1), short.group(2), short.group(3))
            end = _ms("0", short.group(4), short.group(5), short.group(6))
        body = " ".join(TAG_RE.sub("", line).strip() for line in lines[1:]).strip()
        body = re.sub(r"\s+", " ", body)
        if not body or end <= start:
            continue
        cues.append(Cue(index=len(cues) + 1, start_ms=start, end_ms=end, text=body))
    return cues


def format_vtt_timestamp(ms: int) -> str:
    ms = max(0, int(ms))
    hours, rem = divmod(ms, 3_600_000)
    minutes, rem = divmod(rem, 60_000)
    seconds, millis = divmod(rem, 1000)
    return f"{hours:02d}:{minutes:02d}:{seconds:02d}.{millis:03d}"


def build_vtt(cues: list[Cue]) -> str:
    blocks = ["WEBVTT", ""]
    for cue in cues:
        body = cue.khmer or cue.text
        blocks.append(f"{format_vtt_timestamp(cue.start_ms)} --> {format_vtt_timestamp(cue.end_ms)}")
        blocks.append(body)
        blocks.append("")
    return "\n".join(blocks)


def contains_khmer(text: str) -> bool:
    return bool(KHMER_RE.search(text))


def _openrouter_request(
    path: str,
    payload: dict | None,
    key: str,
    *,
    timeout: int = 240,
    retries: int = 4,
) -> bytes:
    url = f"{OPENROUTER_BASE}{path}"
    key = key.replace(chr(0xFEFF), "").strip()
    headers = {
        "Authorization": f"Bearer {key}",
        "User-Agent": "NovaFlix/0.3 (Khmer dub pipeline)",
        "Accept": "*/*",
    }
    data = None
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    last: Exception | None = None
    for attempt in range(retries):
        request = urllib.request.Request(url, data=data, headers=headers, method="POST" if data else "GET")
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return response.read()
        except urllib.error.HTTPError as exc:
            body = exc.read()
            last = RuntimeError(f"HTTP {exc.code} from {path}: {body[:300].decode('utf-8', 'replace')}")
            if exc.code in (429, 500, 502, 503, 504) and attempt + 1 < retries:
                retry_after = exc.headers.get("Retry-After", "")
                try:
                    wait = min(max(float(retry_after), 1.0), 60.0)
                except ValueError:
                    wait = min(2.0 * (attempt + 1), 20.0)
                print(f"OpenRouter {path} HTTP {exc.code}; retrying in {wait:.0f}s", file=sys.stderr)
                time.sleep(wait)
                continue
            break
        except (urllib.error.URLError, TimeoutError) as exc:
            last = exc
            if attempt + 1 < retries:
                time.sleep(min(2.0 * (attempt + 1), 20.0))
                continue
            break
    raise RuntimeError(str(last))


def translate_text(
    text: str,
    key: str,
    *,
    model: str,
    fallbacks: tuple[str, ...] = DEFAULT_TRANSLATE_FALLBACKS,
) -> tuple[str, str]:
    """Translate one cue to spoken Khmer. Returns (text, model_used)."""
    messages = [
        {
            "role": "system",
            "content": (
                "You are a dubbing script translator for a Chinese short-drama app. "
                "The user sends one line of spoken Chinese dialogue; translate it "
                "into short, natural, colloquial spoken Khmer (Cambodian) that a "
                "voice actor would say, matching the tone (insult, threat, teasing, "
                "respect). Keep it concise - roughly the same length as the Chinese. "
                "Use common everyday Khmer words, not formal or literary vocabulary. "
                "Keep names/titles/places in Khmer script when natural. "
                "Do not add explanations, stage directions, or punctuation-only lines. "
                "Output ONLY the Khmer translation in Khmer script, with no quotes, "
                "no romanization and no English.\n"
                "Drama glossary: 穿越/穿 (in this genre) = travel to another time/world "
                "(transmigrate); 太子 = crown prince; 荒淫太子 = lecherous crown prince; "
                "太监 = eunuch; 假太监 = fake eunuch; 女帝 = empress; 县令 = county "
                "magistrate; 劫匪 = bandit; 碎银两 = loose silver coins; 屁股后面 = "
                "right behind someone; 有种 = I dare you / if you've got guts; 要杀要剐 "
                "= kill me or cut me, do whatever you want; 芝麻绿豆大点 = tiny/"
                "trifling; 不同凡响 = extraordinary; 穷鬼 = penniless wretch; "
                "值钱 = valuable; 滚 = get lost / scram (never stab or inject); "
                "快看 = quick, look!; 罢了 (sentence-final) = forget it / never mind / "
                "whatever; 不穿也罢 (穿 = transmigrate in this genre) = then I'd "
                "rather not transmigrate at all; 这样的越 = a transmigration like "
                "this; 恐怕 = I'm afraid / probably; 大哥 (calling a man or a "
                "bandit leader) = បងប្រុស / បងធំ; 鸟样子 = pathetic look; 他娘 = damn "
                "(intensifier); 到我这可好 (sarcastic) = and as for me, how wonderful."
            ),
        },
        {"role": "user", "content": text},
    ]
    errors: list[str] = []
    for candidate in (model, *[m for m in fallbacks if m != model]):
        payload = {
            "model": candidate,
            "messages": messages,
            "temperature": 0.2,
            "max_tokens": 500,
        }
        if candidate.endswith(":free"):
            payload["reasoning"] = {"effort": "low", "exclude": True}
        try:
            raw = _openrouter_request("/chat/completions", payload, key, timeout=120, retries=2)
            data = json.loads(raw.decode("utf-8"))
            choices = data.get("choices") or []
            content = (choices[0].get("message") or {}).get("content") if choices else None
            if not isinstance(content, str):
                errors.append(f"{candidate}: empty content")
                continue
            cleaned = re.sub("[​-‏‪-‮﻿]", "", content)
            cleaned = cleaned.strip().strip('"').strip("'")
            cleaned = re.sub(r"^\s*(?:Khmer|ខ្មែរ)\s*:\s*", "", cleaned, flags=re.I).strip()
            cleaned = " ".join(cleaned.split())
            if not cleaned or not contains_khmer(cleaned):
                errors.append(f"{candidate}: non-Khmer output")
                continue
            return cleaned, candidate
        except Exception as exc:  # noqa: BLE001 - fall through to next model
            errors.append(f"{candidate}: {exc}")
            print(f"Translation attempt with {candidate} failed: {exc}", file=sys.stderr)
    raise RuntimeError("All translation models failed: " + " | ".join(errors[:3]))


def synthesize_pcm(text: str, key: str, *, models: tuple[str, ...] = DEFAULT_TTS_MODELS) -> tuple[bytes, str]:
    """Synthesize Khmer speech with a free Fish Audio model. Returns (pcm, model_used)."""
    errors: list[str] = []
    for model in models:
        payload = {
            "model": model,
            "input": text,
            "response_format": "pcm",
        }
        try:
            audio = _openrouter_request("/audio/speech", payload, key, timeout=240, retries=3)
            if len(audio) < 100 or len(audio) % 2:
                errors.append(f"{model}: unexpected audio payload ({len(audio)} bytes)")
                continue
            # OpenRouter returns raw 44.1 kHz mono s16le PCM for Fish Audio.
            return audio, model
        except Exception as exc:  # noqa: BLE001 - fall through to next model
            errors.append(f"{model}: {exc}")
            print(f"TTS attempt with {model} failed: {exc}", file=sys.stderr)
    raise RuntimeError("All speech models failed: " + " | ".join(errors[:3]))


def _fade_out(pcm: bytes, fade_samples: int = 441) -> bytes:
    if not pcm:
        return pcm
    samples = len(pcm) // 2
    fade_samples = min(fade_samples, samples)
    if fade_samples <= 0:
        return pcm
    data = bytearray(pcm)
    start = samples - fade_samples
    for index in range(fade_samples):
        offset = (start + index) * 2
        value = int.from_bytes(data[offset:offset + 2], "little", signed=True)
        value = int(value * (fade_samples - index) / fade_samples)
        data[offset:offset + 2] = value.to_bytes(2, "little", signed=True)
    return bytes(data)


def assemble_timeline(cues: list[Cue], pcm_by_index: dict[int, bytes]) -> tuple[bytes, int]:
    """Place cue PCM on a 44.1 kHz mono timeline; trim spill before the next cue."""
    track = bytearray()
    last_end = 0
    for position, cue in enumerate(cues):
        pcm = pcm_by_index.get(cue.index, b"")
        start_bytes = int(cue.start_ms * BYTES_PER_MS) // 2 * 2
        if len(track) < start_bytes:
            track.extend(b"\x00" * (start_bytes - len(track)))
        elif len(track) > start_bytes:
            # Previous audio ended after this cue starts; skip the overlap tail.
            track = track[:start_bytes]
        if position + 1 < len(cues):
            limit_ms = max(cue.start_ms, cues[position + 1].start_ms - 30)
        else:
            limit_ms = cue.end_ms + 8000
        limit_bytes = max(0, int((limit_ms - cue.start_ms) * BYTES_PER_MS)) // 2 * 2
        if limit_bytes and len(pcm) > limit_bytes:
            pcm = _fade_out(pcm[:limit_bytes])
        elif pcm:
            pcm = pcm
        track.extend(pcm)
        last_end = max(last_end, cue.end_ms, cue.start_ms + int(len(pcm) / BYTES_PER_MS))
        # Ensure silence up to this cue's end so following cues keep their timing.
        end_bytes = int(cue.end_ms * BYTES_PER_MS) // 2 * 2
        if len(track) < end_bytes:
            track.extend(b"\x00" * (end_bytes - len(track)))
    return bytes(track), last_end


def write_wav(path: Path, pcm: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(BYTES_PER_SAMPLE)
        handle.setframerate(SAMPLE_RATE)
        handle.writeframes(pcm)


def build_dub(
    cues: list[Cue],
    key: str,
    *,
    source_lang: str,
    translate_model: str,
    translate_fallbacks: tuple[str, ...],
    tts_models: tuple[str, ...],
    max_cues: int | None = None,
) -> tuple[list[Cue], dict[int, bytes], dict]:
    selected = cues[:max_cues] if max_cues else cues
    if not selected:
        raise RuntimeError("No subtitle cues parsed")
    skip_translation = source_lang == "km" or (
        source_lang == "auto" and all(contains_khmer(cue.text) for cue in selected)
    )
    translation_model_used: str | None = None
    pcm_by_index: dict[int, bytes] = {}
    tts_models_used: list[str] = []
    for cue in selected:
        if skip_translation:
            cue.khmer = cue.text
        else:
            print(f"[translate {cue.index}/{len(selected)}]", file=sys.stderr)
            cue.khmer, model_used = translate_text(
                cue.text,
                key,
                model=translate_model,
                fallbacks=translate_fallbacks,
            )
            translation_model_used = model_used
        print(f"[tts {cue.index}/{len(selected)}]", file=sys.stderr)
        pcm, model_used = synthesize_pcm(cue.khmer, key, models=tts_models)
        pcm_by_index[cue.index] = pcm
        if model_used not in tts_models_used:
            tts_models_used.append(model_used)
    track, duration_ms = assemble_timeline(selected, pcm_by_index)
    meta = {
        "cueCount": len(selected),
        "durationMs": duration_ms,
        "sourceLanguage": "km" if skip_translation else "translated",
        "translationModel": translation_model_used,
        "ttsModelsUsed": tts_models_used,
        "sampleRate": SAMPLE_RATE,
        "channels": 1,
        "cueTimings": [
            {
                "index": cue.index,
                "startMs": cue.start_ms,
                "endMs": cue.end_ms,
                "text": cue.khmer,
            }
            for cue in selected
        ],
    }
    return selected, pcm_by_index, {"track": track, "durationMs": duration_ms, "meta": meta}


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate a Khmer dub track from an SRT/VTT transcript.")
    parser.add_argument("--input", type=Path, required=True, help="Source .srt or .vtt file")
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--platform", default="youtube")
    parser.add_argument("--video-id", required=True)
    parser.add_argument("--title", default="")
    parser.add_argument("--source-lang", choices=("auto", "en", "km"), default="auto")
    parser.add_argument("--translate-model", default=DEFAULT_TRANSLATE_MODEL)
    parser.add_argument(
        "--translate-fallback",
        action="append",
        default=None,
        help="Fallback translation model; repeatable",
    )
    parser.add_argument(
        "--tts-model",
        action="append",
        default=None,
        help="Fish Audio speech model; repeatable, tries in order",
    )
    parser.add_argument("--max-cues", type=int, default=None, help="Limit cues for a quick test")
    parser.add_argument("--manifest-name", default="dub.json")
    args = parser.parse_args()

    key = os.environ.get("OPENROUTER_API_KEY", "").strip()
    if not key:
        print("ERROR: OPENROUTER_API_KEY is not set in the environment", file=sys.stderr)
        return 2

    raw = args.input.read_text(encoding="utf-8-sig")
    cues = parse_subtitles(raw)
    if not cues:
        print("ERROR: no cues parsed from input", file=sys.stderr)
        return 2
    translate_fallbacks = tuple(args.translate_fallback) if args.translate_fallback else DEFAULT_TRANSLATE_FALLBACKS
    tts_models = tuple(args.tts_model) if args.tts_model else DEFAULT_TTS_MODELS

    selected, _, result = build_dub(
        cues,
        key,
        source_lang=args.source_lang,
        translate_model=args.translate_model,
        translate_fallbacks=translate_fallbacks,
        tts_models=tts_models,
        max_cues=args.max_cues,
    )
    track: bytes = result["track"]
    meta: dict = result["meta"]
    args.output_dir.mkdir(parents=True, exist_ok=True)
    audio_name = "km.wav"
    subtitles_name = "km.vtt"
    write_wav(args.output_dir / audio_name, track)
    (args.output_dir / subtitles_name).write_text(build_vtt(selected), encoding="utf-8")
    manifest = {
        "key": f"{args.platform}:{args.video_id}",
        "platform": args.platform,
        "videoId": args.video_id,
        "title": args.title,
        "language": "km",
        "audioFile": audio_name,
        "subtitlesFile": subtitles_name,
        "generatedAt": datetime.now(UTC).isoformat(),
        "apiProvider": "openrouter",
        "sourceFile": args.input.name,
        **meta,
    }
    (args.output_dir / args.manifest_name).write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(
        f"Wrote {len(selected)} cues, {meta['durationMs']} ms, "
        f"{len(track)} PCM bytes to {args.output_dir}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
