"""Unit tests for dub_pipeline/cliff_subtitle.py. Run: python -I dub_pipeline/test_cliff_subtitle.py"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import cliff_subtitle  # noqa: E402


def main() -> None:
    subtitles = [
        {"language": "ko", "url": "/ko"},
        {"language": "en", "url": "/en"},
        {"language": "ja", "url": "/ja"},
    ]
    assert cliff_subtitle.select_subtitle(subtitles)["language"] == "en"
    assert cliff_subtitle.select_subtitle(subtitles, ("ko", "en"))["language"] == "ko"
    assert cliff_subtitle.select_subtitle([{"language": "fr", "url": "/fr"}]) is None
    assert cliff_subtitle.select_subtitle(None) is None
    print("cliff subtitle tests OK")


if __name__ == "__main__":
    main()
