"""Unit tests for scraper/scrape_cliff.py. Run: python -I scraper/test_scrape_cliff.py"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import scrape_cliff  # noqa: E402

PAYLOAD = {
    "work": {
        "slug": "demo-work",
        "title": "Demo Work",
        "ageLocked": False,
        "genres": ["BL", "Drama"],
        "synopsis": "A demo synopsis.",
        "posterUrl": "/api/assets/poster",
    },
    "creator": {"name": "Demo Channel"},
    "episodes": [
        {
            "id": "ep-1",
            "number": 1,
            "title": "First Encounter",
            "description": "Episode one.",
            "thumbnailUrl": "/api/assets/ep1",
            "access": {"state": "FREE", "reason": None},
            "adult": False,
        },
        {
            "id": "ep-teaser",
            "number": 0,
            "title": "Trailer",
            "access": {"state": "FREE", "reason": None},
        },
        {
            "id": "ep-locked",
            "number": 2,
            "title": "Locked",
            "access": {"state": "LOCKED", "reason": None},
        },
        {
            "id": "ep-adult",
            "number": 3,
            "title": "Adult",
            "access": {"state": "FREE", "reason": None},
            "adult": True,
        },
    ],
    "specials": [
        {
            "id": "sp-1",
            "title": "Holiday Special",
            "access": {"state": "FREE", "reason": None},
        }
    ],
}


def main() -> None:
    films = scrape_cliff.parse_work(PAYLOAD)
    assert [f["videoId"] for f in films] == ["ep-1", "sp-1"]
    first = films[0]
    assert first["platform"] == "cliff"
    assert first["title"] == "Demo Work — EP.01 — First Encounter"
    assert first["creator"] == "Demo Channel"
    assert first["thumbnail"] == "https://watchcliff.com/api/assets/ep1"
    assert first["sourceUrl"] == "https://watchcliff.com/en/watch/ep-1"
    assert first["canonicalUrl"] == "https://watchcliff.com/en/work/demo-work"
    assert films[1]["title"] == "Demo Work — Holiday Special"

    locked = dict(PAYLOAD, work=dict(PAYLOAD["work"], ageLocked=True))
    assert scrape_cliff.parse_work(locked) == []
    assert scrape_cliff.is_bl_film(first)
    assert not scrape_cliff.is_bl_film({"genres": ["Mystery"]})
    assert scrape_cliff.is_bl_film({"genres": ["bl"]})
    print("cliff scraper tests OK")


if __name__ == "__main__":
    main()
