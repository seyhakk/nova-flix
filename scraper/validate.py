from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path


def load(path: Path) -> dict:
    with path.open(encoding="utf-8") as handle:
        return json.load(handle)


def main() -> int:
    parser = argparse.ArgumentParser(description="Validate a scraped catalog.json before publishing.")
    parser.add_argument("catalog", type=Path)
    parser.add_argument("--previous", type=Path, help="Previous published catalog for drop detection")
    parser.add_argument("--min-count", type=int, default=500)
    parser.add_argument("--max-drop", type=float, default=0.40)
    args = parser.parse_args()

    try:
        payload = load(args.catalog)
    except Exception as exc:
        print(f"FAIL: cannot read catalog: {exc}", file=sys.stderr)
        return 1

    films = payload.get("films")
    if not isinstance(films, list):
        print("FAIL: catalog has no films list", file=sys.stderr)
        return 1

    count = len(films)
    problems: list[str] = []
    if payload.get("count") != count:
        problems.append(f"count field {payload.get('count')!r} does not match {count} films")
    seen: set[str] = set()
    platforms = {"youtube": 0, "vimeo": 0, "cliff": 0, "jy987": 0}
    missing_creator = missing_thumb = 0

    for index, film in enumerate(films):
        if not isinstance(film, dict):
            problems.append(f"film #{index} is not an object")
            continue
        title = film.get("title")
        video_id = film.get("videoId")
        platform = film.get("platform")
        if not isinstance(title, str) or not title.strip():
            problems.append(f"film #{index} missing title")
        if not isinstance(video_id, str) or not video_id.strip():
            problems.append(f"film #{index} missing videoId")
        if platform not in platforms:
            problems.append(f"film #{index} invalid platform: {platform!r}")
        else:
            platforms[platform] += 1
        if not film.get("embedUrl") or not str(film.get("embedUrl", "")).startswith("https://"):
            problems.append(f"film #{index} missing https embedUrl")
        if not film.get("sourceUrl") or not str(film.get("sourceUrl", "")).startswith("https://"):
            problems.append(f"film #{index} missing https sourceUrl")
        key = f"{platform}:{video_id}"
        if key in seen:
            problems.append(f"duplicate film {key}")
        seen.add(key)
        if not film.get("creator"):
            missing_creator += 1
        if not film.get("thumbnail"):
            missing_thumb += 1
        if len(problems) >= 20:
            break

    if count < args.min_count:
        problems.append(f"count {count} is below minimum {args.min_count}")

    if args.previous and args.previous.exists():
        try:
            previous = load(args.previous)
            prev_count = len(previous.get("films", []))
            if prev_count > 0 and count < prev_count * (1 - args.max_drop):
                problems.append(
                    f"count dropped from {prev_count} to {count} (>{int(args.max_drop * 100)}%)"
                )
            print(f"Previous count: {prev_count}")
        except Exception as exc:
            print(f"WARN: could not read previous catalog: {exc}", file=sys.stderr)

    print(
        f"COUNT={count} PLATFORMS=youtube:{platforms['youtube']},vimeo:{platforms['vimeo']},cliff:{platforms['cliff']},jy987:{platforms['jy987']} "
        f"MISSING_CREATOR={missing_creator} MISSING_THUMB={missing_thumb}"
    )
    if problems:
        for problem in problems[:20]:
            print(f"FAIL: {problem}", file=sys.stderr)
        return 1
    print("OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
