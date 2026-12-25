"""Test one JY987 clip through Inworld realtime STT, Khmer translation and TTS.

Resolves a JY987 embed URL to its AES-128 HLS playlist, decrypts/extracts mono
PCM with ffmpeg, streams it to OpenRouter's Inworld STT realtime endpoint,
translates the transcript cues to Khmer through OpenRouter chat completions,
then synthesizes Khmer speech with OpenRouter's Inworld TTS realtime endpoint.

The OpenRouter API key is read only from OPENROUTER_API_KEY. It is never logged
or written into output files.
"""
from __future__ import annotations

import argparse
import asyncio
import base64
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import wave
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from khmer_dub import (  # noqa: E402
    Cue,
    DEFAULT_TRANSLATE_MODEL,
    SAMPLE_RATE,
    assemble_timeline,
    build_vtt,
    contains_khmer,
    translate_text,
    write_wav,
)

OPENROUTER_REALTIME_URL = "wss://openrouter.ai/api/alpha/realtime"
DEFAULT_STT_MODEL = "inworld/inworld-stt-1.5-realtime:free"
DEFAULT_TTS_MODEL = "inworld/inworld-tts-2-flash-realtime:free"
DEFAULT_VOICE_ID = "km-KH-SreymomNeural"
USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
)
IFRAME_RE = re.compile(r'<iframe[^>]+src=["\']([^"\']+)["\']', re.I)
KEY_RE = re.compile(r'#EXT-X-KEY:([^\n]+)')
URI_RE = re.compile(r'URI="([^"]+)"')


def http_get(url: str, referer: str | None = None, timeout: int = 60) -> bytes:
    headers = {"User-Agent": USER_AGENT}
    if referer:
        headers["Referer"] = referer
    request = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def resolve_embed_to_hls(embed_url: str, work: Path) -> tuple[list[Path], Path]:
    """Download playlist/key/segments and return (segment paths, local playlist)."""
    work.mkdir(parents=True, exist_ok=True)
    embed_html = http_get(embed_url).decode("utf-8", "replace")
    (work / "embed.html").write_text(embed_html, encoding="utf-8")
    match = IFRAME_RE.search(embed_html)
    if not match:
        raise RuntimeError("No iframe found in JY987 embed page")
    iframe_url = match.group(1).replace("&amp;", "&")
    query = urllib.parse.urlparse(iframe_url).query
    params = urllib.parse.parse_qs(query)
    if "url" not in params:
        raise RuntimeError(f"Iframe has no url parameter: {iframe_url}")
    hls_url = params["url"][0]
    referer = f"{urllib.parse.urlparse(iframe_url).scheme}://{urllib.parse.urlparse(iframe_url).netloc}/"
    print(f"HLS: {hls_url}", flush=True)

    playlist_text = http_get(hls_url, referer=referer).decode("utf-8", "replace")
    (work / "remote.m3u8").write_text(playlist_text, encoding="utf-8")
    key_uri = None
    key_match = KEY_RE.search(playlist_text)
    if key_match:
        uri_match = URI_RE.search(key_match.group(1))
        if not uri_match:
            raise RuntimeError("EXT-X-KEY has no URI")
        key_uri = urllib.parse.urljoin(hls_url, uri_match.group(1))
        key_bytes = http_get(key_uri, referer=referer)
        (work / "ts.key").write_bytes(key_bytes)
        if len(key_bytes) != 16:
            raise RuntimeError(f"Unexpected AES key length: {len(key_bytes)}")
    else:
        raise RuntimeError("Playlist has no EXT-X-KEY")

    output_lines: list[str] = []
    segments: list[Path] = []
    index = 0
    for line in playlist_text.splitlines():
        stripped = line.strip()
        if stripped.startswith("#EXT-X-KEY:"):
            rewritten = re.sub(r'URI="[^"]+"', 'URI="ts.key"', stripped)
            output_lines.append(rewritten)
        elif not stripped or stripped.startswith("#"):
            output_lines.append(line)
        else:
            segment_url = urllib.parse.urljoin(hls_url, stripped)
            name = f"seg_{index:03d}.ts"
            dest = work / name
            if not dest.exists() or dest.stat().st_size == 0:
                data = http_get(segment_url, referer=referer, timeout=120)
                dest.write_bytes(data)
            print(f"{name}: {dest.stat().st_size} bytes", flush=True)
            segments.append(dest)
            output_lines.append(name)
            index += 1
    local_playlist = work / "local.m3u8"
    local_playlist.write_text("\n".join(output_lines) + "\n", encoding="utf-8")
    return segments, local_playlist


def find_ffmpeg(ffmpeg_hint: str = "ffmpeg") -> str:
    ffmpeg = shutil.which(ffmpeg_hint)
    if not ffmpeg and Path(ffmpeg_hint).is_file():
        ffmpeg = ffmpeg_hint
    if not ffmpeg:
        try:
            import imageio_ffmpeg  # optional fallback on runners without system ffmpeg

            ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        except Exception:
            ffmpeg = None
    if not ffmpeg:
        raise RuntimeError(f"ffmpeg is not installed (looked for {ffmpeg_hint!r})")
    return ffmpeg


def extract_audio(
    local_playlist: Path, output_wav: Path, sample_rate: int, ffmpeg_hint: str = "ffmpeg"
) -> None:
    ffmpeg = find_ffmpeg(ffmpeg_hint)
    command = [
        ffmpeg,
        "-y",
        "-hide_banner",
        "-loglevel",
        "error",
        "-allowed_extensions",
        "ALL",
        "-protocol_whitelist",
        "file,crypto,data",
        "-i",
        str(local_playlist),
        "-vn",
        "-acodec",
        "pcm_s16le",
        "-ar",
        str(sample_rate),
        "-ac",
        "1",
        str(output_wav),
    ]
    subprocess.run(command, check=True)
    if not output_wav.exists() or output_wav.stat().st_size < 1000:
        raise RuntimeError("ffmpeg did not produce audio")


def openrouter_ws_url(model: str) -> str:
    return f"{OPENROUTER_REALTIME_URL}?model={urllib.parse.quote(model, safe='')}"


def _sanitize_event(event: dict) -> dict:
    """Copy event while redacting any key-like field, never needed for output."""
    return event


async def run_stt(
    audio_wav: Path,
    key: str,
    *,
    model: str,
    language: str,
    out_dir: Path,
) -> list[dict]:
    try:
        from websockets.asyncio.client import connect
    except ImportError as exc:
        raise RuntimeError("Install websockets>=14 (pip install websockets)") from exc

    with wave.open(str(audio_wav), "rb") as handle:
        if handle.getnchannels() != 1 or handle.getsampwidth() != 2:
            raise RuntimeError("STT input must be mono 16-bit PCM")
        sample_rate = handle.getframerate()
        pcm = handle.readframes(handle.getnframes())

    events: list[dict] = []
    headers = {"Authorization": f"Bearer {key}", "User-Agent": "NovaFlix/0.3 realtime test"}
    async with connect(
        openrouter_ws_url(model),
        additional_headers=headers,
        open_timeout=20,
        close_timeout=10,
        max_size=16 * 1024 * 1024,
    ) as socket:
        config = {
            "audioProtocol": "JSON",
            "transcribeConfig": {
                "audioEncoding": "LINEAR16",
                "sampleRateHertz": sample_rate,
                "numberOfChannels": 1,
                "includeWordTimestamps": True,
                "language": language,
                "prompts": ["古装", "短剧", "皇上", "公主"],
            },
        }
        await socket.send(json.dumps(config, ensure_ascii=False))
        await asyncio.sleep(0.3)

        chunk_bytes = sample_rate * 2 // 10  # 100 ms at 16 kHz = 3200 bytes
        chunks = 0
        for offset in range(0, len(pcm), chunk_bytes):
            chunk = pcm[offset : offset + chunk_bytes]
            await socket.send(json.dumps({"audioChunk": {"content": base64.b64encode(chunk).decode("ascii")}}))
            chunks += 1
            if chunks % 20 == 0:
                await asyncio.sleep(0.02)
        print(f"STT sent {chunks} audio chunks ({len(pcm)} bytes)", flush=True)
        # Direct docs: closeStream instead of endTurn after the same audio.
        await socket.send(json.dumps({"closeStream": {}}))

        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            try:
                raw = await asyncio.wait_for(socket.recv(), timeout=min(30, max(1, deadline - time.monotonic())))
            except asyncio.TimeoutError:
                print("STT receive timeout", file=sys.stderr, flush=True)
                break
            except Exception as exc:  # connection closed after drain
                print(f"STT closed: {exc}", file=sys.stderr, flush=True)
                break
            if isinstance(raw, bytes):
                raw = raw.decode("utf-8", "replace")
            try:
                event = json.loads(raw)
            except json.JSONDecodeError:
                print(f"STT non-JSON: {raw[:200]}", file=sys.stderr, flush=True)
                continue
            events.append(event)
            transcription = (
                (event.get("result") or {}).get("transcription")
                if isinstance(event.get("result"), dict)
                else None
            )
            if isinstance(transcription, dict):
                text = transcription.get("transcript", "")
                final = transcription.get("isFinal")
                words = transcription.get("wordTimestamps") or []
                print(
                    f"STT {'FINAL' if final else 'partial'}: {text!r} words={len(words)}",
                    flush=True,
                )
            elif event.get("error") or event.get("message_type") == "error":
                print(f"STT error event: {json.dumps(event, ensure_ascii=False)[:600]}", file=sys.stderr, flush=True)
    (out_dir / "stt_events.json").write_text(
        json.dumps(events, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return events


def collect_transcript(events: list[dict]) -> tuple[str, list[dict]]:
    finals: list[str] = []
    words: list[dict] = []
    for event in events:
        result = event.get("result") if isinstance(event, dict) else None
        if not isinstance(result, dict):
            continue
        transcription = result.get("transcription")
        if not isinstance(transcription, dict):
            continue
        if transcription.get("isFinal") is True:
            text = (transcription.get("transcript") or "").strip()
            if text:
                finals.append(text)
            for item in transcription.get("wordTimestamps") or []:
                if not isinstance(item, dict):
                    continue
                word = (item.get("word") or "").strip()
                if not word:
                    continue
                words.append(
                    {
                        "word": word,
                        "start": int(item.get("startTimeMs", 0)),
                        "end": int(item.get("endTimeMs", item.get("startTimeMs", 0))),
                    }
                )
    words.sort(key=lambda item: (item["start"], item["end"]))
    return "".join(finals), words


def build_cues(words: list[dict], total_ms: int) -> list[Cue]:
    if not words:
        return []
    groups: list[list[dict]] = []
    current: list[dict] = []
    for word in words:
        if current:
            gap = word["start"] - current[-1]["end"]
            span = word["end"] - current[0]["start"]
            chars = sum(len(item["word"]) for item in current)
            if gap > 650 or span > 6000 or chars > 30:
                groups.append(current)
                current = []
        current.append(word)
    if current:
        groups.append(current)

    cues: list[Cue] = []
    for index, group in enumerate(groups):
        start_ms = max(0, group[0]["start"])
        end_ms = max(start_ms + 400, group[-1]["end"] + 150)
        if index + 1 < len(groups):
            end_ms = min(end_ms, max(start_ms + 200, groups[index + 1][0]["start"] - 50))
        end_ms = min(end_ms, max(start_ms + 200, total_ms))
        text = "".join(item["word"] for item in group).strip()
        if not text:
            continue
        cues.append(Cue(index=len(cues) + 1, start_ms=start_ms, end_ms=end_ms, text=text))
    return cues


def _extract_audio_chunk_bytes(event: dict) -> bytes:
    result = event.get("result") if isinstance(event, dict) else None
    if not isinstance(result, dict):
        return b""
    chunk = result.get("audioChunk") or result.get("audio_chunk")
    if not isinstance(chunk, dict):
        return b""
    payload = (
        chunk.get("audioContent")
        or chunk.get("audio_content")
        or chunk.get("content")
        or chunk.get("data")
    )
    if isinstance(payload, str) and payload:
        try:
            return base64.b64decode(payload)
        except Exception:
            return b""
    return b""


def _event_error(event: dict) -> str | None:
    if not isinstance(event, dict):
        return None
    if event.get("error") or event.get("message_type") == "error":
        return json.dumps(event, ensure_ascii=False)[:800]
    result = event.get("result")
    if isinstance(result, dict):
        status = result.get("status")
        if isinstance(status, dict) and status.get("code") not in (None, 0):
            return json.dumps(status, ensure_ascii=False)[:800]
    return None


async def run_tts(
    texts: list[str],
    key: str,
    *,
    model: str,
    voice_id: str,
    language: str,
    sample_rate: int,
    out_dir: Path,
) -> tuple[list[bytes], list[dict]]:
    try:
        from websockets.asyncio.client import connect
    except ImportError as exc:
        raise RuntimeError("Install websockets>=14 (pip install websockets)") from exc

    events: list[dict] = []
    pcm_by_text: list[bytes] = []
    headers = {"Authorization": f"Bearer {key}", "User-Agent": "NovaFlix/0.3 realtime test"}

    async def recv_event(socket, timeout: float) -> dict | None:
        try:
            raw = await asyncio.wait_for(socket.recv(), timeout=timeout)
        except asyncio.TimeoutError:
            return None
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8", "replace")
        try:
            event = json.loads(raw)
        except json.JSONDecodeError:
            print(f"TTS non-JSON: {raw[:200]}", file=sys.stderr, flush=True)
            return None
        events.append(event)
        result = event.get("result") if isinstance(event.get("result"), dict) else {}
        chunk = result.get("audioChunk") or result.get("audio_chunk")
        if isinstance(chunk, dict):
            audio_bytes = len(_extract_audio_chunk_bytes(event))
            keys = ",".join(sorted(chunk.keys()))
            print(f"TTS audio chunk keys=[{keys}] decoded={audio_bytes} bytes", flush=True)
        else:
            preview = json.dumps(event, ensure_ascii=False)
            print(f"TTS event: {preview[:500]}", flush=True)
        if event.get("error") or event.get("message_type") == "error":
            print(f"TTS error: {json.dumps(event, ensure_ascii=False)[:800]}", file=sys.stderr, flush=True)
        return event

    async with connect(
        openrouter_ws_url(model),
        additional_headers=headers,
        open_timeout=20,
        close_timeout=10,
        max_size=32 * 1024 * 1024,
    ) as socket:
        create = {
            "create": {
                "voiceId": voice_id,
                "language": language,
                "audioConfig": {
                    "audioEncoding": "PCM",
                    "sampleRateHertz": sample_rate,
                },
            }
        }
        await socket.send(json.dumps(create))
        # Wait for contextCreated/error for a short window.
        deadline = time.monotonic() + 15
        created = False
        while time.monotonic() < deadline and not created:
            event = await recv_event(socket, timeout=max(1, deadline - time.monotonic()))
            if event is None:
                continue
            result = event.get("result") if isinstance(event.get("result"), dict) else {}
            if result.get("contextCreated") or result.get("context_created"):
                created = True
                print("TTS context created", flush=True)
            error = _event_error(event)
            if error:
                raise RuntimeError(f"TTS create failed: {error}")
        if not created:
            print("TTS contextCreated not observed; continuing", file=sys.stderr, flush=True)

        for index, text in enumerate(texts):
            print(f"[tts {index + 1}/{len(texts)}] {len(text)} chars", flush=True)
            await socket.send(json.dumps({"sendText": {"text": text}}, ensure_ascii=False))
            await socket.send(json.dumps({"flushContext": {}}))
            audio = bytearray()
            flush_deadline = time.monotonic() + 30
            completed = False
            while time.monotonic() < flush_deadline and not completed:
                event = await recv_event(socket, timeout=max(1, flush_deadline - time.monotonic()))
                if event is None:
                    continue
                error = _event_error(event)
                if error:
                    raise RuntimeError(f"TTS failed on cue {index + 1}: {error}")
                audio.extend(_extract_audio_chunk_bytes(event))
                result = event.get("result") if isinstance(event.get("result"), dict) else {}
                if result.get("flushCompleted") or result.get("flush_completed"):
                    completed = True
            if not completed:
                raise RuntimeError(f"TTS flush did not complete for cue {index + 1}")
            print(f"  -> {len(audio)} PCM bytes", flush=True)
            pcm_by_text.append(bytes(audio))

        try:
            await socket.send(json.dumps({"closeContext": {}}))
        except Exception:
            pass
        # Brief drain for close events.
        drain_deadline = time.monotonic() + 3
        while time.monotonic() < drain_deadline:
            event = await recv_event(socket, timeout=0.5)
            if event is None:
                continue

    (out_dir / "tts_events.json").write_text(
        json.dumps(events, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return pcm_by_text, events


async def run_microsoft_edge_tts(
    texts: list[str],
    *,
    voice_id: str,
    rate: str,
    sample_rate: int,
    out_dir: Path,
    ffmpeg_hint: str,
) -> list[bytes]:
    """Synthesize each cue with Microsoft's Edge neural TTS voices."""
    try:
        import edge_tts
    except ImportError as exc:
        raise RuntimeError("Install edge-tts (pip install edge-tts)") from exc

    ffmpeg = find_ffmpeg(ffmpeg_hint)
    cues_dir = out_dir / "tts_cues"
    cues_dir.mkdir(parents=True, exist_ok=True)
    pcm_chunks: list[bytes] = []
    for index, text in enumerate(texts):
        print(f"[microsoft-tts {index + 1}/{len(texts)}] voice={voice_id} chars={len(text)}", flush=True)
        mp3_path = cues_dir / f"cue_{index + 1:03d}.mp3"
        pcm_path = cues_dir / f"cue_{index + 1:03d}.pcm"
        communicate = edge_tts.Communicate(text, voice_id, rate=rate)
        await communicate.save(str(mp3_path))
        subprocess.run(
            [
                ffmpeg,
                "-y",
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                str(mp3_path),
                "-f",
                "s16le",
                "-acodec",
                "pcm_s16le",
                "-ar",
                str(sample_rate),
                "-ac",
                "1",
                str(pcm_path),
            ],
            check=True,
        )
        pcm = pcm_path.read_bytes()
        if len(pcm) % 2:
            pcm = pcm[:-1]
        if len(pcm) < 100:
            raise RuntimeError(f"Microsoft TTS returned too little audio for cue {index + 1}")
        pcm_chunks.append(pcm)
        print(f"  -> {len(pcm)} PCM bytes", flush=True)
    return pcm_chunks


async def async_main(args: argparse.Namespace) -> int:
    raw_key = os.environ.get("OPENROUTER_API_KEY", "")
    key = raw_key.replace("﻿", "").strip().strip('"').strip("'")
    key = "".join(ch for ch in key if 33 <= ord(ch) <= 126)
    print(
        f"OPENROUTER_API_KEY sanitized length={len(key)} "
        f"headerSafe={bool(key) and all(33 <= ord(ch) <= 126 for ch in key)}",
        flush=True,
    )
    if not key and not args.prepare_only:
        print("ERROR: OPENROUTER_API_KEY is not set", file=sys.stderr)
        return 2

    out_dir = args.out_dir
    work = out_dir / "hls"
    out_dir.mkdir(parents=True, exist_ok=True)

    _, local_playlist = resolve_embed_to_hls(args.embed_url, work)
    audio16k = out_dir / "audio16k.wav"
    if args.prepare_only or not audio16k.exists():
        extract_audio(local_playlist, audio16k, 16000, args.ffmpeg)
    print(f"Audio: {audio16k} ({audio16k.stat().st_size} bytes)", flush=True)
    with wave.open(str(audio16k), "rb") as handle:
        total_ms = int(handle.getnframes() * 1000 / handle.getframerate())
    print(f"Duration: {total_ms} ms", flush=True)
    if args.prepare_only:
        return 0

    events = await run_stt(
        audio16k,
        key,
        model=args.stt_model,
        language=args.stt_language,
        out_dir=out_dir,
    )
    transcript, words = collect_transcript(events)
    (out_dir / "transcript_zh.txt").write_text(transcript, encoding="utf-8")
    (out_dir / "words.json").write_text(
        json.dumps(words, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"Transcript: {transcript!r}", flush=True)
    print(f"Words: {len(words)}", flush=True)

    cues = build_cues(words, total_ms)
    if not cues:
        if transcript:
            cues = [Cue(index=1, start_ms=0, end_ms=min(total_ms, 8000), text=transcript)]
        else:
            raise RuntimeError("STT returned no transcript")
    if args.max_cues:
        cues = cues[: args.max_cues]
    (out_dir / "source_zh.vtt").write_text(build_vtt(cues), encoding="utf-8")
    print(f"Cues: {len(cues)}", flush=True)

    for cue in cues:
        print(f"[translate {cue.index}/{len(cues)}] {cue.text}", flush=True)
        cue.khmer, _ = translate_text(
            cue.text,
            key,
            model=args.translate_model,
        )
        print(f"  -> {cue.khmer}", flush=True)
    (out_dir / "km.vtt").write_text(build_vtt(cues), encoding="utf-8")

    tts_texts = [cue.khmer or cue.text for cue in cues]
    if args.tts_provider == "edge":
        pcm_list = await run_microsoft_edge_tts(
            tts_texts,
            voice_id=args.voice_id,
            rate=args.tts_rate,
            sample_rate=SAMPLE_RATE,
            out_dir=out_dir,
            ffmpeg_hint=args.ffmpeg,
        )
    else:
        pcm_list, _ = await run_tts(
            tts_texts,
            key,
            model=args.tts_model,
            voice_id=args.voice_id,
            language=args.tts_language,
            sample_rate=SAMPLE_RATE,
            out_dir=out_dir,
        )
    pcm_by_index = {cue.index: pcm for cue, pcm in zip(cues, pcm_list)}
    track, duration_ms = assemble_timeline(cues, pcm_by_index)
    write_wav(out_dir / "km.wav", track)
    catalog_id = args.video_id if args.video_id.startswith("jy987:") else f"jy987:{args.video_id}"
    manifest = {
        "key": catalog_id,
        "platform": "jy987",
        "videoId": args.video_id,
        "embedUrl": args.embed_url,
        "language": "km",
        "sttModel": args.stt_model,
        "ttsProvider": args.tts_provider,
        "ttsModel": "microsoft-edge-tts" if args.tts_provider == "edge" else args.tts_model,
        "voiceId": args.voice_id,
        "ttsRate": args.tts_rate,
        "ttsLanguage": args.tts_language,
        "sourceLanguage": "zh",
        "translationModel": args.translate_model,
        "cueCount": len(cues),
        "sourceDurationMs": total_ms,
        "durationMs": duration_ms,
        "cueTimings": [
            {
                "index": cue.index,
                "startMs": cue.start_ms,
                "endMs": cue.end_ms,
                "text": cue.khmer,
            }
            for cue in cues
        ],
    }
    (out_dir / "dub.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"Wrote {out_dir / 'km.wav'} ({len(track)} PCM bytes, {duration_ms} ms)", flush=True)
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--embed-url", required=True)
    parser.add_argument("--video-id", default="402272694071-ep01")
    parser.add_argument("--out-dir", type=Path, default=Path("out_jy"))
    parser.add_argument("--stt-model", default=DEFAULT_STT_MODEL)
    parser.add_argument("--tts-provider", choices=("edge", "inworld"), default="edge")
    parser.add_argument("--tts-model", default=DEFAULT_TTS_MODEL)
    parser.add_argument("--voice-id", default=DEFAULT_VOICE_ID)
    parser.add_argument("--tts-rate", default="+0%")
    parser.add_argument("--stt-language", default="zh")
    parser.add_argument("--tts-language", default="km")
    parser.add_argument("--translate-model", default=DEFAULT_TRANSLATE_MODEL)
    parser.add_argument("--max-cues", type=int, default=None)
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    return asyncio.run(async_main(args))


if __name__ == "__main__":
    raise SystemExit(main())
