"""Extract burned-in subtitle cues from a video using white-text detection + OCR.

Most JY987 episodes ship with hard-burned Chinese subtitles. Those subtitles are
exact, timed to the spoken line, and immune to the ASR errors and dropped
segments of streaming STT, so they make a better dub source than speech-to-text.

How it works:
1. Sample a narrow subtitle band at 10 fps in grayscale. Subtitles are pure white
   with a dark outline, so a simple threshold + pixel count gives precise on/off
   times.
2. For each on-interval, sample at 4 fps and compare the white-pixel mask between
   frames. A mask change means the subtitle text changed (new line, typewriter
   reveal, or a two-line subtitle). Each stable run is OCR'd once.
3. OCR boxes are ordered by (text line, x) so multi-line / fragmented lines read
   in the right order. Each run is OCR'd at several upscales and the highest
   scoring CJK result wins.
4. Runs without CJK characters (background objects that leak into the band) are
   dropped, then fragments are merged into spoken sentences and written to
   ``ocr_cues.json`` as ``{startMs, endMs, text}``.

Run with ``python -I``. Requires numpy, opencv-python, rapidocr-onnxruntime and
imageio-ffmpeg.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

import numpy as np

# Subtitle band geometry as fractions of the frame. Tuned for 720x1280 vertical
# short-drama frames: the Chinese subtitle text sits at y=924..965 (0.722..0.754)
# and x=150..571 (0.21..0.79). A slightly padded box keeps the outline and
# avoids the white background objects that sit above/below the text.
BAND_TOP = 0.705
BAND_HEIGHT = 0.07
BAND_LEFT = 0.11
BAND_WIDTH = 0.78

CJK_RE = re.compile(r"[㐀-䶿一-鿿]")
# OCR junk that looks like CJK but is really a background object or punctuation.
NOISE_TEXT = {"酒", "婷", "心", "人"}


def _log(msg: str) -> None:
    sys.stdout.buffer.write((msg + "\n").encode("utf-8"))
    sys.stdout.buffer.flush()


def _probe_size(ffmpeg: str, source: str) -> tuple[int, int]:
    command = [ffmpeg, "-hide_banner"]
    if source.lower().endswith(".m3u8"):
        command += ["-allowed_extensions", "ALL", "-protocol_whitelist", "file,crypto,data"]
    command += ["-i", source]
    result = subprocess.run(command, capture_output=True, text=True, errors="replace")
    for line in result.stderr.splitlines():
        if "Video:" in line:
            for token in line.replace(",", " ").split():
                if "x" in token and token.replace("x", "").isdigit():
                    w, h = token.split("x")
                    return int(w), int(h)
    raise RuntimeError("could not determine video size")


def _crop_box(size: tuple[int, int]) -> tuple[int, int, int, int]:
    """Return (crop_w, crop_h, x0, y0) in pixels for the subtitle band."""
    width, height = size
    top = int(round(height * BAND_TOP))
    band_h = max(1, int(round(height * BAND_HEIGHT)))
    x0 = int(round(width * BAND_LEFT))
    band_w = max(1, int(round(width * BAND_WIDTH)))
    return band_w, band_h, x0, top


def _read_band(ffmpeg: str, source: str, size: tuple[int, int], fps: float) -> np.ndarray:
    """Return a (frames, band_h, band_w) uint8 grayscale array of the subtitle band."""
    band_w, band_h, x0, top = _crop_box(size)
    command = [ffmpeg, "-v", "error"]
    if source.lower().endswith(".m3u8"):
        # HLS with AES-128 segments needs the crypto protocol allowed.
        command += ["-allowed_extensions", "ALL", "-protocol_whitelist", "file,crypto,data"]
    command += [
        "-i",
        source,
        "-vf",
        f"fps={fps},crop={band_w}:{band_h}:{x0}:{top},format=gray",
        "-f",
        "rawvideo",
        "-",
    ]
    raw = subprocess.run(command, capture_output=True, check=True)
    data = np.frombuffer(raw.stdout, dtype=np.uint8)
    count = len(data) // (band_h * band_w)
    return data[: count * band_h * band_w].reshape(count, band_h, band_w)


def _white_mask(band: np.ndarray) -> np.ndarray:
    """Binary mask of subtitle-white pixels (bright, low saturation is implied by gray)."""
    return band >= 225


def _on_intervals(counts: np.ndarray, fps: float, min_pixels: int = 250) -> list[tuple[float, float]]:
    """Find subtitle display intervals from per-frame white pixel counts."""
    on = counts >= min_pixels
    n = len(on)
    intervals: list[tuple[float, float]] = []
    i = 0
    while i < n:
        if not on[i]:
            i += 1
            continue
        last_on = i
        j = i
        # Bridge gaps of up to 2 frames (0.2 s) so a flicker does not split a cue.
        while j + 1 < n and (on[j + 1] or (j + 2 < n and on[j + 2])):
            j += 1
            if on[j]:
                last_on = j
        intervals.append((i / fps, (last_on + 1) / fps))
        i = last_on + 1
    return intervals


def _stable_runs(
    masks: np.ndarray, start_frame: int, end_frame: int, fps: float
) -> list[tuple[int, int]]:
    """Split [start_frame, end_frame] into runs whose white-pixel mask is unchanged."""
    runs: list[tuple[int, int]] = []
    run_start = start_frame
    ref = masks[start_frame]
    for idx in range(start_frame + 1, end_frame + 1):
        cur = masks[idx]
        inter = np.logical_and(ref, cur).sum()
        union = np.logical_or(ref, cur).sum()
        iou = inter / union if union else 1.0
        if iou < 0.78:
            runs.append((run_start, idx - 1))
            run_start = idx
            ref = cur
    runs.append((run_start, end_frame))
    return runs


def _strip_overlap(prev_text: str, text: str) -> str:
    """Drop the repeated leading chars when two overlapping boxes share text."""
    limit = min(len(prev_text), len(text))
    for size in range(limit, 0, -1):
        if prev_text.endswith(text[:size]):
            return text[size:]
    return text


def _order_boxes(result: list, min_conf: float) -> list[tuple[float, float, str]]:
    """Return OCR boxes as (center_y, center_x, text), reading order."""
    raw: list[dict] = []
    for box, text, conf in result:
        if float(conf) < min_conf:
            continue
        cleaned = text.strip()
        if not cleaned:
            continue
        xs = [point[0] for point in box]
        ys = [point[1] for point in box]
        raw.append(
            {
                "cy": float(np.mean(ys)),
                "cx": float(np.mean(xs)),
                "x0": float(min(xs)),
                "x1": float(max(xs)),
                "h": float(max(ys) - min(ys)),
                "text": cleaned,
            }
        )
    if not raw:
        return []
    # Drop tiny boxes (stray glyphs / background specks): real subtitle glyphs
    # all share the same font height.
    max_h = max(item["h"] for item in raw)
    raw = [item for item in raw if item["h"] >= max_h * 0.55]
    raw.sort(key=lambda item: (item["cy"], item["x0"]))
    # Group boxes whose vertical centers are within half a text height (same line),
    # then order each line left-to-right.
    lines: list[list[dict]] = []
    for item in raw:
        if lines and abs(item["cy"] - lines[-1][0]["cy"]) <= max(8.0, item["h"] * 0.6):
            lines[-1].append(item)
        else:
            lines.append([item])
    ordered: list[tuple[float, float, str]] = []
    for line in lines:
        prev = None
        for item in sorted(line, key=lambda entry: entry["x0"]):
            text = item["text"]
            # OCR often returns overlapping boxes for one subtitle line; drop the
            # duplicated characters at the seam ("你被一" + "一群" -> "你被一群").
            if prev is not None and item["x0"] < prev["x1"] - 2:
                text = _strip_overlap(prev["text"], text)
            prev = item
            if not text:
                continue
            ordered.append((item["cy"], item["cx"], text))
    return ordered


def _cjk_count(text: str) -> int:
    return len(CJK_RE.findall(text))


def _clean_text(text: str) -> str:
    text = text.strip()
    text = re.sub(r"[-—–_~|]+$", "", text)
    return text.strip()


def extract_ocr_cues(
    source: str,
    ffmpeg: str,
    *,
    presence_fps: float = 10.0,
    ocr_fps: float = 4.0,
    ocr_scales: tuple[float, ...] = (1.5, 2.0, 2.5),
    min_conf: float = 0.55,
    min_cjk: int = 1,
    min_pixels: int = 250,
) -> list[dict]:
    import cv2
    from rapidocr_onnxruntime import RapidOCR

    size = _probe_size(ffmpeg, source)
    _log(f"video size {size[0]}x{size[1]}")
    presence = _read_band(ffmpeg, source, size, presence_fps)
    counts = _white_mask(presence).sum(axis=(1, 2))
    intervals = _on_intervals(counts, presence_fps, min_pixels=min_pixels)
    _log(f"presence frames={len(presence)} intervals={len(intervals)}")

    band = _read_band(ffmpeg, source, size, ocr_fps)
    masks = _white_mask(band)
    ocr = RapidOCR()

    def ocr_at_scale(idx: int, scale: float) -> tuple[str, float]:
        # Blank/fade frames make the recognizer hallucinate glyphs; skip them.
        if int(masks[idx].sum()) < min_pixels:
            return "", 0.0
        frame = band[idx]
        if scale != 1.0:
            frame = cv2.resize(frame, None, fx=scale, fy=scale, interpolation=cv2.INTER_CUBIC)
        rgb = cv2.cvtColor(frame, cv2.COLOR_GRAY2BGR)
        result, _ = ocr(rgb)
        if not result:
            return "", 0.0
        ordered = _order_boxes(result, min_conf)
        if not ordered:
            return "", 0.0
        text = "".join(item[2] for item in ordered)
        # A hyphen between CJK glyphs is a misread "一".
        text = re.sub(r"(?<=[㐀-䶿一-鿿])[-—–_](?=[㐀-䶿一-鿿])", "一", text)
        text = _clean_text(text)
        cjk = _cjk_count(text)
        if cjk == 0:
            return "", 0.0
        # Score: CJK count dominates; confidence breaks ties between scales.
        conf = sum(float(item[2]) for item in result) / max(1, len(result))
        return text, cjk * 100.0 + conf

    primary_scale = 2.0 if 2.0 in ocr_scales else ocr_scales[0]
    fallback_scales = [scale for scale in ocr_scales if scale != primary_scale]

    def ocr_run(r0: int, r1: int) -> str:
        valid = [i for i in range(r0, r1 + 1) if int(masks[i].sum()) >= min_pixels]
        if not valid:
            return ""
        mid = valid[len(valid) // 2]
        # Two frames at the primary scale; a 2-0 vote settles clean frames and a
        # 1-1 tie falls through to the fallback scales on the middle frame.
        picks = [mid]
        other = valid[0] if valid[0] != mid else valid[-1]
        if other != mid:
            picks.append(other)
        votes: dict[str, list] = {}
        for idx, scale in [(i, primary_scale) for i in picks] + [
            (mid, scale) for scale in fallback_scales
        ]:
            text, score = ocr_at_scale(idx, scale)
            if not text:
                continue
            entry = votes.setdefault(text, [0, 0.0])
            entry[0] += 1
            entry[1] = max(entry[1], score)
            if entry[0] >= 2 and scale == primary_scale:
                break
        if not votes:
            return ""
        best = max(votes.items(), key=lambda kv: (kv[1][0], kv[1][1]))
        return best[0]

    runs: list[dict] = []
    for a, b in intervals:
        f0 = max(0, int(np.floor(a * ocr_fps)))
        f1 = min(len(band) - 1, int(np.ceil(b * ocr_fps)))
        if f1 < f0:
            continue
        for r0, r1 in _stable_runs(masks, f0, f1, ocr_fps):
            text = ocr_run(r0, r1)
            if not text:
                continue
            if _cjk_count(text) < min_cjk or text in NOISE_TEXT:
                continue
            start = round(r0 / ocr_fps, 3)
            end = round((r1 + 1) / ocr_fps, 3)
            runs.append({"start": start, "end": end, "text": text})

    merged: list[dict] = []
    for run in runs:
        if (
            merged
            and merged[-1]["text"] == run["text"]
            and run["start"] - merged[-1]["end"] <= 0.5
        ):
            merged[-1]["end"] = run["end"]
            continue
        merged.append(run)
    _log(f"stable runs={len(runs)} merged={len(merged)}")
    for run in merged:
        _log(f"  {run['start']:6.2f} -> {run['end']:6.2f}  {run['text']}")
    return merged


# Fragments that should stay as their own short cue instead of being glued to
# the next sentence.
STANDALONE = {
    "站住",
    "哎呀",
    "哼",
    "啥",
    "罢了",
    "废话",
    "快看",
    "说啥",
    "再找找",
    "大哥",
    "小子",
    "我问你",
    "既然如此",
    "难怪",
}
# Words that open a new clause: if a fragment ends with one of these, it starts
# the following cue instead of finishing the previous one.
CONNECTORS = ("如果", "但是", "可是", "所以", "因为", "不过", "然后", "那", "就", "但")
PUNCT_END = ("。", "！", "？", "!", "?", "…")


def _merge_text(left: str, right: str) -> str:
    """Join two fragments, removing a repeated prefix/suffix overlap."""
    if not left:
        return right
    if not right:
        return left
    if right.startswith(left):
        return right
    if left.endswith(right):
        return left
    # Largest overlap where left's tail equals right's head.
    for size in range(min(len(left), len(right)), 1, -1):
        if left.endswith(right[:size]):
            return left + right[size:]
    return left + "，" + right


def merge_sentences(
    runs: list[dict],
    *,
    max_gap: float = 0.35,
    max_chars: int = 24,
    max_span: float = 7.5,
    max_cue_ms: int = 7500,
) -> list[dict]:
    """Join subtitle fragments into spoken sentences.

    Burned-in subtitles split one sentence across consecutive display runs. Join
    fragments separated by short gaps while the combined line stays within a
    readable/TTS-friendly size; keep short interjections as their own cue; and
    move a trailing connector (如果/那/就...) to the start of the next cue.
    """
    # 1. Drop non-CJK noise and repeated identical consecutive runs.
    cleaned: list[dict] = []
    for run in runs:
        text = run["text"].strip()
        if not text or _cjk_count(text) == 0:
            continue
        if cleaned and cleaned[-1]["text"] == text and run["start"] - cleaned[-1]["end"] <= 0.6:
            cleaned[-1]["end"] = max(cleaned[-1]["end"], run["end"])
            continue
        cleaned.append({"start": run["start"], "end": run["end"], "text": text})

    # 2. Group fragments.
    groups: list[dict] = []
    for run in cleaned:
        text = run["text"]
        if groups:
            prev = groups[-1]
            gap = run["start"] - prev["end"]
            prev_text = prev["text"]
            span = run["end"] - prev["start"]
            # A shorter prefix shown first, then the full line ("有种" ->
            # "有种你再跑个试试"): replace with the complete line.
            if (
                gap <= 1.2
                and len(text) > len(prev_text)
                and text.startswith(prev_text)
                and prev_text not in STANDALONE
                and len(text) <= max_chars
                and span <= max_span
            ):
                prev["text"] = text
                prev["end"] = run["end"]
                continue
            combined = _merge_text(prev_text, text)
            # The new run restates the tail of the previous cue ("...有种" then
            # "有种你再跑个试试"): extend the previous cue instead of splitting.
            if (
                gap <= 1.2
                and combined != prev_text + "，" + text
                and prev_text not in STANDALONE
                and text not in STANDALONE
                and len(combined) <= max_chars
                and span <= max_span
            ):
                prev["text"] = combined
                prev["end"] = run["end"]
                continue
            same_sentence = (
                (
                    gap <= max_gap
                    or (gap <= 0.55 and min(len(prev_text), len(text)) <= 4)
                )
                and prev_text not in STANDALONE
                and text not in STANDALONE
                and not prev_text.endswith(PUNCT_END)
                and len(combined) <= max_chars
                and span <= max_span
            )
            if same_sentence:
                prev["text"] = combined
                prev["end"] = run["end"]
                continue
        groups.append({"start": run["start"], "end": run["end"], "text": text})

    # 3. A connector shown on its own ("如果" then "我们把他给杀了") joins the
    #    following cue: "如果我们把他给杀了".
    idx = 0
    while idx < len(groups) - 1:
        cur = groups[idx]
        nxt = groups[idx + 1]
        gap = nxt["start"] - cur["end"]
        if (
            cur["text"] in CONNECTORS
            and gap <= 1.5
            and nxt["text"] not in STANDALONE
            and len(cur["text"]) + len(nxt["text"]) <= max_chars
        ):
            nxt["text"] = cur["text"] + nxt["text"]
            nxt["start"] = cur["start"]
            del groups[idx]
            continue
        idx += 1

    # 4. Final cleanup: remove empty groups, clamp overlaps.
    cues: list[dict] = []
    for group in groups:
        if not group["text"].strip():
            continue
        cues.append(
            {
                "startMs": int(round(group["start"] * 1000)),
                "endMs": int(round(group["end"] * 1000)),
                "text": group["text"].strip(),
            }
        )
    for idx in range(len(cues) - 1):
        if cues[idx]["endMs"] > cues[idx + 1]["startMs"]:
            cues[idx]["endMs"] = max(cues[idx]["startMs"] + 100, cues[idx + 1]["startMs"])
    return cues


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True, help="Video file or HLS playlist")
    parser.add_argument("--out-dir", type=Path, required=True)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ocr-fps", type=float, default=4.0)
    parser.add_argument("--min-conf", type=float, default=0.55)
    args = parser.parse_args()

    ffmpeg = args.ffmpeg
    if not Path(ffmpeg).is_file():
        try:
            import imageio_ffmpeg

            ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
        except Exception:
            pass

    args.out_dir.mkdir(parents=True, exist_ok=True)
    runs = extract_ocr_cues(
        args.source,
        ffmpeg,
        ocr_fps=args.ocr_fps,
        min_conf=args.min_conf,
    )
    (args.out_dir / "ocr_runs.json").write_text(
        json.dumps(runs, ensure_ascii=False, indent=1), encoding="utf-8"
    )
    cues = merge_sentences(runs)
    for index, cue in enumerate(cues, 1):
        _log(f"{index:2d}  {cue['startMs'] / 1000:6.2f} -> {cue['endMs'] / 1000:6.2f}  {cue['text']}")
    (args.out_dir / "ocr_cues.json").write_text(
        json.dumps(cues, ensure_ascii=False, indent=1), encoding="utf-8"
    )
    _log(f"wrote {len(cues)} cues to {args.out_dir / 'ocr_cues.json'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
