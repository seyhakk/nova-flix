"""Parser tests for scraper/scrape_juxiaoman.py. Run: python -I scraper/test_juxiaoman.py"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import scrape_juxiaoman as jxm  # noqa: E402


DETAIL = """
<script type="application/ld+json">
{"@context":"https://schema.org","@type":"VideoObject","name":"登天御兽",
"description":"重生回到契约御兽的那天。","uploadDate":"2026-12-04T00:00:00+08:00",
"thumbnailUrl":"https://juxiaoman.com/static/covers/dengtianyushou.jpg",
"numberOfEpisodes":19,"duration":"PT4H8M41S",
"contentUrl":"https://www.bilibili.com/video/BV1jxdUY1Eh5",
"embedUrl":"https://player.bilibili.com/player.html?isOutside=true&aid=114318725088945&bvid=BV1jxdUY1Eh5&cid=29354623782&p=1"}
</script>
<p>题材：<a href="https://juxiaoman.com/fenlei/chongsheng/">重生漫剧</a></p>
<p>19集 9131.3万播放</p>
<ul><li><a href="https://juxiaoman.com/ju/dengtianyushou/ep1/">第1集</a></li>
<li><a href="https://juxiaoman.com/ju/dengtianyushou/ep2/">第2集</a></li></ul>
"""

EPISODE = """
<script type="application/ld+json">
{"@context":"https://schema.org","@type":"VideoObject","name":"登天御兽第1集",
"description":"登天御兽第1集在线观看。","thumbnailUrl":"https://juxiaoman.com/static/covers/dengtianyushou.jpg",
"contentUrl":"https://www.bilibili.com/video/BV1jxdUY1Eh5",
"embedUrl":"https://player.bilibili.com/player.html?isOutside=true&aid=114318725088945&bvid=BV1jxdUY1Eh5&cid=29354623782&p=1"}
</script>
<p>题材：<a href="https://juxiaoman.com/fenlei/chongsheng/">重生漫剧</a> 9131.3万播放 作者大一动漫</p>
"""

MULTIPART_EPISODE = """
<script type="application/ld+json">
{"@context":"https://schema.org","@type":"VideoObject","name":"冰封第2集",
"contentUrl":"https://www.bilibili.com/video/BV1Wo4y1A74V?p=2",
"embedUrl":"https://player.bilibili.com/player.html?isOutside=true&aid=400783534&bvid=BV1Wo4y1A74V&cid=1118444513&p=2&high_quality=1}}</script>
<p>题材：<a href="https://juxiaoman.com/fenlei/moshi/">末世漫剧</a> 202万播放 作者末光动画</p>
"""


def main() -> None:
    assert jxm.parse_views("19集 9131.3万播放") == 91_313_000
    assert jxm.parse_views("1234播放") == 1234
    assert jxm.parse_author(EPISODE) == "大一动漫"

    drama = jxm.parse_drama("dengtianyushou", DETAIL, {"dengtianyushou": ["重生 · Rebirth"]})
    assert drama is not None
    assert drama["title"] == "登天御兽"
    assert drama["episodes"] == [1, 2]
    assert drama["views"] == 91_313_000
    assert drama["genres"] == ["重生 · Rebirth"]
    assert drama["thumbnail"] == "https://juxiaoman.com/static/covers/dengtianyushou.jpg"

    episode = jxm.parse_episode(EPISODE, "dengtianyushou", 1)
    assert episode is not None
    assert episode["slug"] == "dengtianyushou"
    assert episode["videoId"] == "BV1jxdUY1Eh5"
    assert episode["sourceUrl"] == "https://www.bilibili.com/video/BV1jxdUY1Eh5"
    assert "bvid=BV1jxdUY1Eh5" in episode["embedUrl"]
    assert episode["author"] == "大一动漫"

    multipart = jxm.parse_episode(MULTIPART_EPISODE, "quan-qiu-jin-ru-bing-feng", 2)
    assert multipart is not None
    assert multipart["videoId"] == "BV1Wo4y1A74V_p2"
    assert multipart["sourceUrl"] == "https://www.bilibili.com/video/BV1Wo4y1A74V?p=2"
    assert "p=2" in multipart["embedUrl"]
    print("juxiaoman parser tests OK")


if __name__ == "__main__":
    main()
