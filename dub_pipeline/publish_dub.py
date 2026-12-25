"""Publish a generated Khmer dub into the catalog site checkout and update index/catalog."""
from __future__ import annotations

import argparse
import json
import re
import shutil
from pathlib import Path

SAFE_RE = re.compile(r"[^A-Za-z0-9._-]+")
PUBLIC_FIELDS = (
    "key",
    "platform",
    "videoId",
    "title",
    "language",
    "generatedAt",
    "cueCount",
    "durationMs",
    "translationModel",
    "ttsModelsUsed",
    "sampleRate",
    "channels",
)


def load(path: Path) -> dict:
    if not path.exists():
        return {}
    try:
        value = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError):
        return {}
    return value if isinstance(value, dict) else {}


def main() -> int:
    parser = argparse.ArgumentParser(description="Publish a Khmer dub to the catalog branch checkout.")
    parser.add_argument("--site", type=Path, required=True, help="Checkout of the catalog branch")
    parser.add_argument("--manifest", type=Path, required=True, help="Generated dub.json manifest")
    parser.add_argument("--platform", required=True)
    parser.add_argument("--video-id", required=True)
    parser.add_argument("--base-url", required=True, help="GitHub Pages base URL")
    parser.add_argument("--allow-missing", action="store_true", help="Allow video id absent from catalog.json")
    args = parser.parse_args()

    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    source_dir = args.manifest.parent
    audio_file = manifest.get("audioFile")
    subtitles_file = manifest.get("subtitlesFile")
    if not audio_file or not subtitles_file:
        raise SystemExit("manifest missing audioFile/subtitlesFile")
    audio_source = source_dir / audio_file
    subtitles_source = source_dir / subtitles_file
    if not audio_source.exists() or not subtitles_source.exists():
        raise SystemExit("generated audio or subtitles missing next to manifest")

    khmer_dir = args.site / "khmer"
    khmer_dir.mkdir(parents=True, exist_ok=True)
    safe = SAFE_RE.sub("-", args.video_id).strip("-") or "video"
    stem = f"{args.platform}-{safe}"
    audio_name = f"{stem}{audio_source.suffix.lower()}"
    subtitles_name = f"{stem}.km.vtt"
    manifest_name = f"{stem}.json"
    shutil.copyfile(audio_source, khmer_dir / audio_name)
    shutil.copyfile(subtitles_source, khmer_dir / subtitles_name)
    shutil.copyfile(args.manifest, khmer_dir / manifest_name)

    base = args.base_url.rstrip("/") + "/khmer/"
    key = f"{args.platform}:{args.video_id}"
    entry = {field: manifest.get(field) for field in PUBLIC_FIELDS if manifest.get(field) is not None}
    entry.update(
        {
            "key": key,
            "platform": args.platform,
            "videoId": args.video_id,
            "language": "km",
            "audioUrl": base + audio_name,
            "subtitlesUrl": base + subtitles_name,
            "manifestUrl": base + manifest_name,
        }
    )

    index_path = khmer_dir / "index.json"
    index = load(index_path)
    dubs = index.get("dubs") if isinstance(index.get("dubs"), dict) else {}
    dubs[key] = entry
    index = {
        "generatedAt": entry.get("generatedAt"),
        "dubs": dubs,
    }
    index_path.write_text(json.dumps(index, ensure_ascii=False, indent=2), encoding="utf-8")

    catalog_path = args.site / "catalog.json"
    catalog = load(catalog_path)
    matched = False
    for film in catalog.get("films", []):
        if isinstance(film, dict) and f"{film.get('platform')}:{film.get('videoId')}" == key:
            film["khmer"] = entry
            matched = True
            break
    if not matched and not args.allow_missing:
        raise SystemExit(f"ERROR: {key} not found in {catalog_path}")
    if catalog:
        catalog_path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Published Khmer dub for {key} (catalog matched={matched})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
