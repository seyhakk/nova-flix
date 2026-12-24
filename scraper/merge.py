"""Merge the filtered AI Film Flix catalog with Juxiaoman episodes."""
from __future__ import annotations

import argparse
import json
from datetime import UTC, datetime
from pathlib import Path


def load(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description="Merge catalog sources into one feed.")
    parser.add_argument("inputs", nargs="+", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    films: list[dict] = []
    seen: set[str] = set()
    sources: list[str] = []
    for path in args.inputs:
        payload = load(path)
        source = str(payload.get("source") or "").strip()
        if source and source not in sources:
            sources.append(source)
        for film in payload.get("films", []):
            if not isinstance(film, dict):
                continue
            key = f"{film.get('platform')}:{film.get('videoId')}"
            if key in seen:
                continue
            seen.add(key)
            films.append(film)

    payload = {
        "source": " + ".join(sources),
        "sources": sources,
        "generatedAt": datetime.now(UTC).isoformat(),
        "count": len(films),
        "films": films,
    }
    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Merged {len(films)} films from {len(sources)} sources into {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
