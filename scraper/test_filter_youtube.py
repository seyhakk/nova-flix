"""Unit tests for scraper/filter_youtube.py. Run: python -I scraper/test_filter_youtube.py"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import filter_youtube  # noqa: E402


def film(video_id: str, platform: str = "youtube") -> dict:
    return {"platform": platform, "videoId": video_id, "title": video_id}


def main() -> None:
    assert filter_youtube.classify_status(200) is None
    assert filter_youtube.classify_status(401) == "age_restricted"
    assert filter_youtube.classify_status(403) == "age_restricted"
    assert filter_youtube.classify_status(404) == "unavailable"
    assert filter_youtube.classify_status(None) is None

    statuses = {"ok1": 200, "ok2": 200, "age": 401, "gone": 404, "flaky": None}
    films = [
        film("ok1"),
        film("age"),
        film("111"),
        film("gone"),
        {"platform": "cliff", "videoId": "age", "title": "cliff"},
        film("flaky"),
    ]
    kept, drops = filter_youtube.apply_check(
        films, workers=3, checker=lambda video_id: statuses.get(video_id, 200)
    )
    assert [item["videoId"] for item in kept] == ["ok1", "111", "age", "flaky"]
    assert kept[2]["platform"] == "cliff"
    assert drops == {"age_restricted": 1, "unavailable": 1}
    print("filter_youtube tests OK")


if __name__ == "__main__":
    main()
