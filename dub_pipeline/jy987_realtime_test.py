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
import hashlib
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
from array import array
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from ocr_subtitles import extract_ocr_cues, merge_sentences  # noqa: E402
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
    local_playlist: Path,
    output_wav: Path,
    sample_rate: int,
    ffmpeg_hint: str = "ffmpeg",
    channels: int = 1,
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
        str(channels),
        str(output_wav),
    ]
    subprocess.run(command, check=True)
    if not output_wav.exists() or output_wav.stat().st_size < 1000:
        raise RuntimeError("ffmpeg did not produce audio")


def _print(msg: str, *, flush: bool = True) -> None:
    """Print while tolerating non-ASCII on cp1252 Windows consoles."""
    try:
        sys.stdout.buffer.write(msg.encode("utf-8") + b"\n")
        if flush:
            sys.stdout.buffer.flush()
    except AttributeError:
        print(msg, flush=flush)


def separate_backing(
    original_wav: Path, out_dir: Path, *, model: str = "htdemucs"
) -> tuple[Path, Path]:
    """Separate a stereo mix into vocals and no_vocals (music/SFX) with Demucs."""
    separated_root = out_dir / "separated"
    result_dir = separated_root / model / original_wav.stem
    vocals_path = result_dir / "vocals.wav"
    backing_path = result_dir / "no_vocals.wav"
    if not vocals_path.exists() or not backing_path.exists():
        print(f"[demucs] separating {original_wav.name} with {model} on CPU", flush=True)
        subprocess.run(
            [
                sys.executable,
                "-m",
                "demucs",
                "--two-stems=vocals",
                "-n",
                model,
                "-d",
                "cpu",
                "-o",
                str(separated_root),
                str(original_wav),
            ],
            check=True,
        )
    if not backing_path.exists():
        raise RuntimeError(f"Demucs did not create {backing_path}")
    return vocals_path, backing_path


def trim_silence_pcm(pcm: bytes, sample_rate: int, threshold: int = 300, pad_ms: int = 30) -> bytes:
    """Trim quiet leading/trailing padding from 16-bit mono PCM."""
    if len(pcm) < 4:
        return pcm
    samples = array("h")
    samples.frombytes(pcm[: len(pcm) // 2 * 2])
    if not samples:
        return b""
    first = None
    last = None
    for index, value in enumerate(samples):
        if abs(value) > threshold:
            first = index
            break
    if first is None:
        return b""
    for index in range(len(samples) - 1, -1, -1):
        if abs(samples[index]) > threshold:
            last = index
            break
    if last is None or last < first:
        return b""
    pad = sample_rate * pad_ms // 1000
    start = max(0, first - pad)
    end = min(len(samples), last + pad + 1)
    return samples[start:end].tobytes()


def pcm_duration_ms(pcm: bytes, sample_rate: int) -> int:
    return int(len(pcm) / (sample_rate * 2) * 1000)


def mix_dubbed_track(
    backing_wav: Path,
    dialogue_wav: Path,
    output_wav: Path,
    *,
    sample_rate: int,
    ffmpeg_hint: str = "ffmpeg",
) -> None:
    """Mix the preserved music/SFX bed with centered Khmer dialogue."""
    ffmpeg = find_ffmpeg(ffmpeg_hint)
    filter_graph = (
        "[0:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=1.0[bg];"
        "[1:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=mono,"
        "pan=stereo|c0=c0|c1=c0,volume=1.0,apad,asplit=2[dub][sc];"
        "[bg][sc]sidechaincompress=threshold=0.025:ratio=8:attack=15:release=280[ducked];"
        "[ducked][dub]amix=inputs=2:duration=first:dropout_transition=0:normalize=0,"
        "alimiter=limit=0.9[out]"
    )
    subprocess.run(
        [
            ffmpeg,
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-i",
            str(backing_wav),
            "-i",
            str(dialogue_wav),
            "-filter_complex",
            filter_graph,
            "-map",
            "[out]",
            "-ar",
            str(sample_rate),
            "-ac",
            "2",
            str(output_wav),
        ],
        check=True,
    )
    if not output_wav.exists() or output_wav.stat().st_size < 1000:
        raise RuntimeError("ffmpeg did not produce the mixed track")


def mux_video_with_audio(
    local_playlist: Path,
    audio_wav: Path,
    output_mp4: Path,
    *,
    ffmpeg_hint: str = "ffmpeg",
) -> None:
    ffmpeg = find_ffmpeg(ffmpeg_hint)
    subprocess.run(
        [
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
            "-i",
            str(audio_wav),
            "-map",
            "0:v:0",
            "-map",
            "1:a:0",
            "-c:v",
            "copy",
            "-c:a",
            "aac",
            "-b:a",
            "192k",
            "-af",
            "apad",
            "-shortest",
            str(output_mp4),
        ],
        check=True,
    )
    if not output_mp4.exists() or output_mp4.stat().st_size < 1000:
        raise RuntimeError("ffmpeg did not produce the preview video")


def openrouter_ws_url(model: str) -> str:
    return f"{OPENROUTER_REALTIME_URL}?model={urllib.parse.quote(model, safe='')}"


def _sanitize_event(event: dict) -> dict:
    """Copy event while redacting any key-like field, never needed for output."""
    return event


def _rms_level(pcm: bytes, offset: int, frame_bytes: int) -> float:
    """Coarse mean absolute level of a PCM frame (sampled every 32nd sample)."""
    total = 0
    count = 0
    pos = offset
    end = offset + frame_bytes
    while pos + 2 <= end:
        total += abs(int.from_bytes(pcm[pos : pos + 2], "little", signed=True))
        count += 1
        pos += 64
    return total / max(1, count)


def plan_segments(
    pcm: bytes, sample_rate: int, *, segment_ms: int = 30000, search_ms: int = 2500
) -> list[tuple[int, int]]:
    """Split PCM at quiet points near nominal boundaries.

    The realtime STT endpoint drops audio beyond roughly 45s per connection and
    kills slow streams with a keepalive timeout, so each connection gets a
    short segment cut in a pause to avoid slicing words.
    """
    bytes_per_ms = sample_rate * 2 / 1000.0
    total = len(pcm)
    total_ms = total / bytes_per_ms
    if total_ms <= segment_ms + search_ms + 1000:
        return [(0, total)]
    min_gap = int(bytes_per_ms * 5000)
    points = [0]
    last_ms = 0.0
    while total_ms - last_ms > segment_ms * 1.5:
        lo = max(points[-1] + min_gap, int((last_ms + segment_ms - search_ms) * bytes_per_ms))
        hi = min(total - int(bytes_per_ms * 1000), int((last_ms + segment_ms + search_ms) * bytes_per_ms))
        if hi <= lo:
            break
        frame = int(bytes_per_ms * 100)
        best_offset, best_level = lo, None
        pos = lo
        while pos + frame <= hi:
            level = _rms_level(pcm, pos, frame)
            if best_level is None or level < best_level:
                best_offset, best_level = pos, level
            pos += frame
        points.append(best_offset)
        last_ms = best_offset / bytes_per_ms
    points.append(total)
    segments: list[tuple[int, int]] = []
    for index in range(len(points) - 1):
        start, end = points[index], points[index + 1]
        if end - start >= int(bytes_per_ms * 2000):
            segments.append((start, end))
    if not segments:
        segments = [(0, total)]
    return segments


def _offset_event(event: dict, offset_ms: int) -> dict:
    """Shift word timestamps of a segment event by the segment start time."""
    event["segmentOffsetMs"] = offset_ms
    result = event.get("result") if isinstance(event.get("result"), dict) else None
    if result is None:
        return event
    transcription = result.get("transcription")
    if not isinstance(transcription, dict):
        return event
    for item in transcription.get("wordTimestamps") or []:
        if not isinstance(item, dict):
            continue
        for start_key, end_key in (("startTimeMs", "endTimeMs"), ("start_time_ms", "end_time_ms")):
            if start_key not in item:
                continue
            try:
                start_val = int(item[start_key])
                end_val = int(item[end_key]) if end_key in item else start_val
            except (TypeError, ValueError):
                continue
            item[start_key] = start_val + offset_ms
            item[end_key] = end_val + offset_ms
    return event


async def _run_stt_segment(
    seg_pcm: bytes,
    sample_rate: int,
    key: str,
    *,
    model: str,
    language: str,
    index: int,
    count: int,
) -> list[dict]:
    from websockets.asyncio.client import connect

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

        chunk_ms = 100
        chunk_bytes = sample_rate * 2 * chunk_ms // 1000
        chunks = 0
        for offset in range(0, len(seg_pcm), chunk_bytes):
            chunk = seg_pcm[offset : offset + chunk_bytes]
            await socket.send(json.dumps({"audioChunk": {"content": base64.b64encode(chunk).decode("ascii")}}))
            chunks += 1
            if chunks % 25 == 0:
                await asyncio.sleep(0.02)
        print(f"STT[{index}/{count}] sent {chunks} chunks ({len(seg_pcm)} bytes)", flush=True)
        # Direct docs: closeStream instead of endTurn after the same audio.
        await socket.send(json.dumps({"closeStream": {}}))

        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            try:
                raw = await asyncio.wait_for(
                    socket.recv(), timeout=min(20, max(1, deadline - time.monotonic()))
                )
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
                _print(
                    f"STT[{index}/{count}] {'FINAL' if final else 'partial'}: {text!r} words={len(words)}"
                )
            elif event.get("error") or event.get("message_type") == "error":
                print(f"STT error event: {json.dumps(event, ensure_ascii=False)[:600]}", file=sys.stderr, flush=True)
    return events


async def run_stt(
    audio_wav: Path,
    key: str,
    *,
    model: str,
    language: str,
    out_dir: Path,
    segment_ms: int = 30000,
) -> list[dict]:
    try:
        from websockets.asyncio.client import connect  # noqa: F401  (used per segment)
    except ImportError as exc:
        raise RuntimeError("Install websockets>=14 (pip install websockets)") from exc

    with wave.open(str(audio_wav), "rb") as handle:
        if handle.getnchannels() != 1 or handle.getsampwidth() != 2:
            raise RuntimeError("STT input must be mono 16-bit PCM")
        sample_rate = handle.getframerate()
        pcm = handle.readframes(handle.getnframes())

    segments = plan_segments(pcm, sample_rate, segment_ms=segment_ms)
    print(f"STT splitting {len(pcm)} bytes into {len(segments)} segments", flush=True)
    merged: list[dict] = []
    for index, (start, end) in enumerate(segments):
        offset_ms = int(start / (sample_rate * 2) * 1000)
        print(f"STT segment {index + 1}/{len(segments)}: {offset_ms}ms +{end - start} bytes", flush=True)
        events = await _run_stt_segment(
            pcm[start:end],
            sample_rate,
            key,
            model=model,
            language=language,
            index=index + 1,
            count=len(segments),
        )
        merged.extend(_offset_event(event, offset_ms) for event in events)
    (out_dir / "stt_events.json").write_text(
        json.dumps(merged, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return merged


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
    # Ignore trailing watermark/tag words that start at or past the video end.
    words = [word for word in words if word["start"] < total_ms - 150]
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
    cues: list[Cue],
    *,
    voice_id: str,
    rate: str,
    sample_rate: int,
    out_dir: Path,
    ffmpeg_hint: str,
) -> tuple[list[bytes], list[str]]:
    """Synthesize Khmer cues and speed them up only when they overrun the next cue."""
    try:
        import edge_tts
    except ImportError as exc:
        raise RuntimeError("Install edge-tts (pip install edge-tts)") from exc

    ffmpeg = find_ffmpeg(ffmpeg_hint)
    cues_dir = out_dir / "tts_cues"
    cues_dir.mkdir(parents=True, exist_ok=True)
    cache_dir = out_dir / "tts_cache"
    cache_dir.mkdir(parents=True, exist_ok=True)
    pcm_chunks: list[bytes] = []
    used_rates: list[str] = []

    def cache_key(text: str, cue_rate: str) -> str:
        digest = hashlib.sha1(f"{voice_id}|{cue_rate}|{text}".encode("utf-8")).hexdigest()[:16]
        return digest

    async def synth(text: str, cue_rate: str, index: int) -> bytes:
        digest = cache_key(text, cue_rate)
        pcm_path = cache_dir / f"{digest}.pcm"
        mp3_path = cues_dir / f"cue_{index + 1:03d}.mp3"
        if pcm_path.exists() and pcm_path.stat().st_size > 1000:
            pcm = pcm_path.read_bytes()
            if len(pcm) % 2:
                pcm = pcm[:-1]
            return trim_silence_pcm(pcm, sample_rate)
        last_error: Exception | None = None
        for attempt in range(6):
            tmp_mp3 = cache_dir / f"{digest}.part.mp3"
            communicate = edge_tts.Communicate(text, voice_id, rate=cue_rate)
            try:
                await communicate.save(str(tmp_mp3))
                if not tmp_mp3.exists() or tmp_mp3.stat().st_size < 500:
                    raise RuntimeError("Edge TTS returned empty audio")
                break
            except Exception as exc:  # noqa: BLE001 - transient Edge websocket errors
                last_error = exc
                if attempt < 5:
                    await asyncio.sleep(min(2.0 * (attempt + 1), 12.0))
                    continue
                raise RuntimeError(f"Edge TTS failed after retries: {exc}") from exc
        else:  # pragma: no cover - loop always breaks or raises
            raise RuntimeError(f"Edge TTS failed: {last_error}")
        tmp_mp3.replace(mp3_path)
        tmp_pcm = cache_dir / f"{digest}.part.pcm"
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
                str(tmp_pcm),
            ],
            check=True,
        )
        pcm = tmp_pcm.read_bytes()
        if len(pcm) % 2:
            pcm = pcm[:-1]
        pcm_path.write_bytes(pcm)
        try:
            tmp_pcm.unlink()
        except OSError:
            pass
        return trim_silence_pcm(pcm, sample_rate)

    for index, cue in enumerate(cues):
        text = cue.khmer or cue.text
        next_start = cues[index + 1].start_ms if index + 1 < len(cues) else cue.end_ms + 1200
        allowed_ms = max(250, next_start - cue.start_ms - 40)
        _print(
            f"[microsoft-tts {index + 1}/{len(cues)}] voice={voice_id} "
            f"chars={len(text)} allowed={allowed_ms}ms"
        )
        best_pcm = await synth(text, rate, index)
        best_rate = rate
        duration = pcm_duration_ms(best_pcm, sample_rate)
        if duration > allowed_ms * 1.03 and allowed_ms >= 250:
            needed_pct = int(((duration / allowed_ms) - 1) * 100 + 0.999)
            for pct in sorted({max(5, min(80, needed_pct)), 80}):
                candidate_rate = f"+{pct}%"
                if candidate_rate == best_rate:
                    continue
                try:
                    candidate = await synth(text, candidate_rate, index)
                except Exception as exc:  # noqa: BLE001 - keep the audio we already have
                    print(f"  speed-up to {candidate_rate} failed: {exc}", flush=True)
                    continue
                candidate_duration = pcm_duration_ms(candidate, sample_rate)
                if candidate_duration < duration:
                    best_pcm, best_rate, duration = candidate, candidate_rate, candidate_duration
                if duration <= allowed_ms * 1.03:
                    break
        if not best_pcm:
            raise RuntimeError(f"Microsoft TTS returned no audio for cue {index + 1}")
        pcm_chunks.append(best_pcm)
        used_rates.append(best_rate)
        print(f"  -> {len(best_pcm)} PCM bytes, {duration}ms at {best_rate}", flush=True)
    return pcm_chunks, used_rates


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

    if args.cues_from == "ocr":
        if args.ocr_cues_file:
            print(f"[ocr] reusing cues from {args.ocr_cues_file}", flush=True)
            ocr_cues = json.loads(Path(args.ocr_cues_file).read_text(encoding="utf-8"))
        else:
            print("[ocr] reading burned-in Chinese subtitles", flush=True)
            runs = extract_ocr_cues(
                str(local_playlist),
                find_ffmpeg(args.ffmpeg),
                ocr_fps=args.ocr_fps,
            )
            (out_dir / "ocr_runs.json").write_text(
                json.dumps(runs, ensure_ascii=False, indent=1), encoding="utf-8"
            )
            ocr_cues = merge_sentences(runs)
        (out_dir / "ocr_cues.json").write_text(
            json.dumps(ocr_cues, ensure_ascii=False, indent=1), encoding="utf-8"
        )
        transcript = "\n".join(cue["text"] for cue in ocr_cues)
        (out_dir / "transcript_zh.txt").write_text(transcript, encoding="utf-8")
        cues = [
            Cue(index=i, start_ms=item["startMs"], end_ms=item["endMs"], text=item["text"])
            for i, item in enumerate(ocr_cues, 1)
        ]
    else:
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
        _print(f"Transcript: {transcript!r}")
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
        _print(f"[translate {cue.index}/{len(cues)}] {cue.text}")
        cue.khmer, _ = translate_text(
            cue.text,
            key,
            model=args.translate_model,
        )
        _print(f"  -> {cue.khmer}")
    (out_dir / "km.vtt").write_text(build_vtt(cues), encoding="utf-8")

    if args.tts_provider == "edge":
        pcm_list, tts_rates = await run_microsoft_edge_tts(
            cues,
            voice_id=args.voice_id,
            rate=args.tts_rate,
            sample_rate=SAMPLE_RATE,
            out_dir=out_dir,
            ffmpeg_hint=args.ffmpeg,
        )
    else:
        tts_texts = [cue.khmer or cue.text for cue in cues]
        pcm_list, _ = await run_tts(
            tts_texts,
            key,
            model=args.tts_model,
            voice_id=args.voice_id,
            language=args.tts_language,
            sample_rate=SAMPLE_RATE,
            out_dir=out_dir,
        )
        tts_rates = [args.tts_rate] * len(cues)
    pcm_by_index = {cue.index: pcm for cue, pcm in zip(cues, pcm_list)}
    track, duration_ms = assemble_timeline(cues, pcm_by_index)
    dialogue_wav = out_dir / "km.wav"
    write_wav(dialogue_wav, track)
    catalog_id = args.video_id if args.video_id.startswith("jy987:") else f"jy987:{args.video_id}"

    mixed_audio: Path | None = None
    preview_video: Path | None = None
    backing_file: Path | None = None
    if args.separate:
        original_wav = out_dir / "original.wav"
        if not original_wav.exists():
            print("[extract] stereo original audio", flush=True)
            extract_audio(
                local_playlist, original_wav, SAMPLE_RATE, args.ffmpeg, channels=2
            )
        _, backing_file = separate_backing(original_wav, out_dir, model=args.demucs_model)
        mixed_audio = out_dir / "final_mix.wav"
        print(f"[mix] {backing_file} + {dialogue_wav} -> {mixed_audio}", flush=True)
        mix_dubbed_track(
            backing_file,
            dialogue_wav,
            mixed_audio,
            sample_rate=SAMPLE_RATE,
            ffmpeg_hint=args.ffmpeg,
        )
        preview_video = out_dir / f"{catalog_id.replace(':', '_')}_khmer_mix.mp4"
        print(f"[mux] {preview_video}", flush=True)
        mux_video_with_audio(
            local_playlist, mixed_audio, preview_video, ffmpeg_hint=args.ffmpeg
        )
    manifest = {
        "key": catalog_id,
        "platform": "jy987",
        "videoId": args.video_id,
        "embedUrl": args.embed_url,
        "language": "km",
        "cueSource": args.cues_from,
        "sttModel": args.stt_model if args.cues_from == "stt" else "ocr-subtitles",
        "ttsProvider": args.tts_provider,
        "ttsModel": "microsoft-edge-tts" if args.tts_provider == "edge" else args.tts_model,
        "voiceId": args.voice_id,
        "ttsRate": args.tts_rate,
        "ttsRatesUsed": tts_rates,
        "ttsLanguage": args.tts_language,
        "sourceLanguage": "zh",
        "translationModel": args.translate_model,
        "cueCount": len(cues),
        "sourceDurationMs": total_ms,
        "durationMs": duration_ms,
        "backingPreserved": bool(args.separate),
        "demucsModel": args.demucs_model if args.separate else None,
        "dialogueFile": dialogue_wav.name,
        "backingFile": str(backing_file.relative_to(out_dir)) if backing_file else None,
        "mixedAudioFile": mixed_audio.name if mixed_audio else None,
        "previewVideoFile": preview_video.name if preview_video else None,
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
    print(f"Wrote {dialogue_wav} ({len(track)} PCM bytes, {duration_ms} ms)", flush=True)
    if mixed_audio:
        print(f"Final mix: {mixed_audio} ({mixed_audio.stat().st_size} bytes)", flush=True)
    if preview_video:
        print(f"Preview video: {preview_video} ({preview_video.stat().st_size} bytes)", flush=True)
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--embed-url", required=True)
    parser.add_argument("--video-id", default="402272694071-ep01")
    parser.add_argument("--out-dir", type=Path, default=Path("out_jy"))
    parser.add_argument(
        "--cues-from",
        choices=("stt", "ocr"),
        default="stt",
        help="Use speech-to-text or burned-in subtitle OCR for Chinese dialogue",
    )
    parser.add_argument("--ocr-fps", type=float, default=4.0)
    parser.add_argument(
        "--ocr-cues-file",
        default=None,
        help="Reuse a previously generated ocr_cues.json instead of running OCR",
    )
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
    parser.add_argument(
        "--separate",
        action="store_true",
        help="Keep original music/SFX via Demucs separation and mix with Khmer dialogue",
    )
    parser.add_argument("--demucs-model", default="htdemucs")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    args = parser.parse_args()
    return asyncio.run(async_main(args))


if __name__ == "__main__":
    raise SystemExit(main())
