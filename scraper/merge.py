"""Merge catalog sources into one deduplicated feed."""
from __future__ import annotations

import argparse
import json
import re
from datetime import UTC, datetime
from pathlib import Path

GENRE_ALIASES = {
    "脑洞悬疑": "Sci-Fi Mystery",
    "反转": "Twist",
    "年代穿越": "Period Time-Travel",
    "女频恋爱": "Romance",
    "古装仙侠": "Costume Fantasy",
    "剧情": "Drama",
    "其他": "Other",
    "现代都市": "Modern Urban",
    "ai漫剧": "AI Anime",
    "爱情": "Romance",
    "sci-fi mystery": "Sci-Fi Mystery",
    "twist": "Twist",
    "period time-travel": "Period Time-Travel",
    "romance": "Romance",
    "costume fantasy": "Costume Fantasy",
    "science fiction": "Sci-Fi",
    "sci-fi": "Sci-Fi",
    "sci fi": "Sci-Fi",
    "drama": "Drama",
    "other": "Other",
    "modern urban": "Modern Urban",
    "ai anime": "AI Anime",
    "true-crime": "Crime",
    "true crime": "Crime",
    "crime": "Crime",
    "historical": "History",
    "history": "History",
    "bl": "BL",
    "mystery": "Mystery",
    "comedy": "Comedy",
    "horror": "Horror",
    "fantasy": "Fantasy",
    "action": "Action",
    "thriller": "Thriller",
    "pets": "Pets",
    "western": "Western",
    "family": "Family",
}


def normalize_genre(raw: str) -> str | None:
    cleaned = re.sub(r"\s+", " ", str(raw).strip()).rstrip(".")
    if not cleaned:
        return None
    mapped = GENRE_ALIASES.get(cleaned.lower())
    if mapped:
        return mapped
    if re.search(r"[一-鿿]", cleaned):
        return "Other"
    return " ".join("-".join(part[:1].upper() + part[1:] for part in word.split("-"))
                    for word in cleaned.split(" "))


def normalize_genres(genres) -> list[str]:
    if isinstance(genres, str):
        values = genres.split(",")
    elif isinstance(genres, list):
        values = genres
    else:
        values = []
    result: list[str] = []
    for value in values:
        genre = normalize_genre(value)
        if genre and genre not in result:
            result.append(genre)
    return result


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
            film = dict(film)
            film["genres"] = normalize_genres(film.get("genres"))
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
