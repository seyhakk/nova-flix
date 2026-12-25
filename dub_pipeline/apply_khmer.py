"""Apply the published Khmer dub index (khmer/index.json) to catalog.json."""
from __future__ import annotations

import argparse
import json
from pathlib import Path


def load(path: Path) -> dict:
    if not path.exists():
        return {}
    try:
        value = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError):
        return {}
    return value if isinstance(value, dict) else {}


def main() -> int:
    parser = argparse.ArgumentParser(description="Attach khmer dub metadata to catalog films.")
    parser.add_argument("catalog", type=Path)
    parser.add_argument("index", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    catalog = load(args.catalog)
    index = load(args.index)
    dubs = index.get("dubs") if isinstance(index.get("dubs"), dict) else index
    matched = 0
    for film in catalog.get("films", []):
        if not isinstance(film, dict):
            continue
        key = f"{film.get('platform')}:{film.get('videoId')}"
        entry = dubs.get(key)
        if isinstance(entry, dict):
            film["khmer"] = entry
            matched += 1
    args.output.write_text(json.dumps(catalog, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Applied {matched} Khmer dubs to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
