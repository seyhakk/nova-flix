"""Unit tests for scraper/scrape_jy987.py. Run: python -I scraper/test_scrape_jy987.py"""
from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import scrape_jy987  # noqa: E402

CATEGORY_HTML = """
<div class="video-grid">
  <article class="cb">
    <a class="cb-pic" href="https://jy987.com/aimanjuDetail/111.html">
      <img src="https://img.example/poster.jpg" alt="Completed Story">
      <span class="cb-ep">已完结</span>
    </a>
    <div class="cb-title"><a href="https://jy987.com/aimanjuDetail/111.html">Completed Story</a></div>
  </article>
  <article class="cb">
    <a class="cb-pic" href="https://jy987.com/aimanjuDetail/222.html">
      <img src="https://img.example/other.jpg" alt="Ongoing Story">
      <span class="cb-ep">更新至 12 集</span>
    </a>
    <div class="cb-title"><a href="https://jy987.com/aimanjuDetail/222.html">Ongoing Story</a></div>
  </article>
  <article class="cb">
    <a class="cb-pic" href="https://jy987.com/guzhuangxianxiaDetail/333.html">
      <img src="https://img.example/full.jpg" alt="Full Story">
      <span class="cb-ep">全 88 集</span>
    </a>
    <div class="cb-title"><a href="https://jy987.com/guzhuangxianxiaDetail/333.html">Full Story</a></div>
  </article>
</div>
"""


def detail_html(status: str, episodes: int = 3) -> str:
    ld = {
        "@context": "https://schema.org",
        "@graph": [{
            "@type": "TVSeries",
            "name": "Completed Story",
            "numberOfEpisodes": episodes,
            "image": "https://img.example/poster.jpg",
            "description": "A completed story.",
            "genre": ["古装仙侠"],
        }],
    }
    return f"""
<html><head>
<meta name="description" content="A completed story.">
<meta property="og:image" content="https://img.example/poster.jpg">
<script type="application/ld+json">{json.dumps(ld, ensure_ascii=False)}</script>
</head><body>
<span>12,345 次浏览</span>
<p class="detail-copy">状态：{status}</p>
</body></html>
"""


def main() -> None:
    cards = scrape_jy987.parse_category_cards(CATEGORY_HTML, "aimanju")
    assert len(cards) == 2
    assert cards[0]["work_id"] == "111"
    assert cards[0]["label"] == "已完结"
    assert cards[1]["label"] == "更新至 12 集"
    assert scrape_jy987.is_completed_label("已完结")
    assert scrape_jy987.is_completed_label("全88集")
    assert scrape_jy987.is_completed_label("全 88 集")
    assert scrape_jy987.is_completed_label("更新全集")
    assert not scrape_jy987.is_completed_label("更新至 12 集")
    assert not scrape_jy987.is_completed_label("更新至80集")

    detail = scrape_jy987.parse_detail(
        detail_html("已完结"), "https://jy987.com/aimanjuDetail/111.html", "aimanju"
    )
    assert detail is not None
    assert detail["title"] == "Completed Story"
    assert detail["episode_total"] == 3
    assert detail["views"] == 12345
    assert "AI Anime" in detail["genres"]
    assert "AI漫剧" in detail["genres"]

    assert scrape_jy987.parse_detail(
        detail_html("更新至 3 集"), "https://jy987.com/aimanjuDetail/111.html", "aimanju"
    ) is None

    films = scrape_jy987.expand_episodes(detail)
    assert len(films) == 3
    first = films[0]
    assert first["platform"] == "jy987"
    assert first["videoId"] == "111-ep01"
    assert first["title"] == "Completed Story — EP.01"
    assert first["sourceUrl"] == "https://jy987.com/aimanju/111/episode01.html"
    assert first["embedUrl"] == (
        "https://jy987.com/aimanju/111.html/embed"
        "?episode=%E7%AC%AC-1-%E9%9B%86"
    )
    assert first["views"] == 12345
    assert films[1]["views"] is None
    assert len(scrape_jy987.expand_episodes(detail, max_episodes=2)) == 2

    single = dict(detail, episode_total=1)
    single_films = scrape_jy987.expand_episodes(single)
    assert len(single_films) == 1
    assert single_films[0]["embedUrl"] == "https://jy987.com/aimanju/111.html/embed"
    print("jy987 scraper tests OK")


if __name__ == "__main__":
    main()
