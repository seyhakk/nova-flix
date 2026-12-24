"""Unit tests for scraper/filter.py. Run: python -I scraper/test_filter.py"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import filter as catalog_filter  # noqa: E402


def film(title: str, creator: str = "", description: str = "", genres: list[str] | None = None) -> dict:
    return {
        "title": title,
        "creator": creator,
        "description": description,
        "genres": genres or [],
    }


def main() -> None:
    keep = film("NOMADS", "D4 - Studios", "A quiet sci-fi journey.", ["sci-fi"])
    assert catalog_filter.classify_film(keep) is None

    assert catalog_filter.classify_film(
        film("Dackalti", "South Ki Cinema", "Hindi action film")
    ) == "indian"
    assert catalog_filter.classify_film(
        film("कालखंड", "Time Fragment", "AI short film")
    ) == "indian"
    assert catalog_filter.classify_film(
        film("Hunar Ki Qadar", "Mirey", "ہمارے معاشرے میں")
    ) == "indian"
    assert catalog_filter.classify_film(
        film("History of Rome", "History Verse", "A documentary series.")
    ) == "documentary"
    assert catalog_filter.classify_film(
        film("How To Make AI Videos", "Tutorial Channel", "Step by step.")
    ) == "nonmovie"
    assert catalog_filter.classify_film(
        film("Latest Movie Trailer", "Studio", "Official trailer")
    ) == "nonmovie"
    assert catalog_filter.classify_film(
        film("New Song", "Artist", "Listen now")
    ) == "music"
    assert catalog_filter.classify_film(
        film("Airport Plane Spotting", "Spotter", "")
    ) == "real"
    assert catalog_filter.classify_film(
        film("Real Life", "Creator", "This is not AI footage")
    ) == "not_ai_flag"

    kept, drops = catalog_filter.apply_filter(
        [keep, film("Dackalti", "South Ki Cinema"), film("History of Rome", "X", "documentary")]
    )
    assert kept == [keep]
    assert drops == {"indian": 1, "documentary": 1}
    print("filter tests OK")


if __name__ == "__main__":
    main()
