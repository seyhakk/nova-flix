"""Scrape completed jy987.com stories into the shared catalog feed schema.

Only public category/detail pages are read. Works whose status is not
"已完结" (completed) are skipped, including cards labelled "更新至...集".
Each completed work is expanded into one catalog entry per episode.
"""
from __future__ import annotations

import argparse
import html
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import UTC, datetime
from pathlib import Path

BASE_URL = "https://jy987.com"
USER_AGENT = "NovaFlix/0.3 (catalog ingestion)"
CREATOR = "黄果短剧"
COMPLETED = "已完结"
DEFAULT_DELAY = 0.25
DEFAULT_WORKS_PER_CATEGORY = 5
DEFAULT_MAX_EPISODES = 0

# 擦边 ("borderline") is intentionally excluded from the default list.
DEFAULT_CATEGORIES = (
    "guzhuangxianxia",
    "niandaichuanyue",
    "naodongxuanyi",
    "xiandaidushi",
    "nvpinlianai",
    "fanzhuan",
    "aimanju",
    "qita",
)

CATEGORY_LABELS = {
    "guzhuangxianxia": "Costume Fantasy",
    "niandaichuanyue": "Period Time-Travel",
    "naodongxuanyi": "Sci-Fi Mystery",
    "xiandaidushi": "Modern Urban",
    "nvpinlianai": "Romance",
    "fanzhuan": "Twist",
    "aimanju": "AI Anime",
    "qita": "Other",
    "cabian": "Borderline",
}

CATEGORY_NAMES = {
    "guzhuangxianxia": "古装仙侠",
    "niandaichuanyue": "年代穿越",
    "naodongxuanyi": "脑洞悬疑",
    "xiandaidushi": "现代都市",
    "nvpinlianai": "女频恋爱",
    "fanzhuan": "反转",
    "aimanju": "AI漫剧",
    "qita": "其他",
    "cabian": "擦边",
}

CARD_RE = re.compile(r'<article class="cb">(.*?)</article>', re.S)
CARD_LINK_RE = re.compile(r'href="https://jy987\.com/([a-z]+)Detail/(\d+)\.html"')
CARD_TITLE_RE = re.compile(r'<div class="cb-title">.*?<a[^>]*>(.*?)</a>', re.S)
CARD_EP_RE = re.compile(r'<span class="cb-ep"[^>]*>(.*?)</span>', re.S)
CARD_IMAGE_RE = re.compile(r'<img[^>]+src="([^"]+)"', re.S)
RESULT_COUNT_RE = re.compile(r'([\d,]+)\s*部结果')
STATUS_RE = re.compile(r'状态\s*[：:]\s*([^<\r\n]+)')
VIEWS_RE = re.compile(r'([\d,]+)\s*次浏览')
EPISODE_TOTAL_RE = re.compile(r'_(\d+)集已完结')
ONGOING_RE = re.compile(r'更新至|连载|未完结')


def is_completed_label(label: str) -> bool:
    text = clean_text(label)
    if ONGOING_RE.search(text):
        return False
    # The category request already filters state=completed; detail status is
    # verified again after fetching. Label variants include "已完结", "全88集"
    # and "更新全集".
    return True


def clean_text(value: object) -> str:
    if not isinstance(value, str):
        return ""
    return " ".join(html.unescape(value).split())


def fetch_html(url: str, *, retries: int = 4, timeout: int = 45) -> str:
    headers = {"User-Agent": USER_AGENT, "Accept": "text/html,application/json"}
    last: Exception | None = None
    for attempt in range(retries):
        request = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return response.read().decode("utf-8", errors="replace")
        except (urllib.error.URLError, TimeoutError) as exc:
            last = exc
            if attempt + 1 < retries:
                time.sleep(min(1.5 * (attempt + 1), 8.0))
    raise RuntimeError(f"jy987 request failed for {url}: {last}")


def category_url(category: str, page: int = 1) -> str:
    suffix = f"/{page}" if page > 1 else ""
    return f"{BASE_URL}/category/{category}{suffix}.html?state=completed&sort=popular"


def parse_category_cards(markup: str, category: str) -> list[dict]:
    cards: list[dict] = []
    seen: set[str] = set()
    for block in CARD_RE.findall(markup):
        link = CARD_LINK_RE.search(block)
        if not link:
            continue
        link_category, work_id = link.groups()
        if link_category != category or work_id in seen:
            continue
        title = CARD_TITLE_RE.search(block)
        image = CARD_IMAGE_RE.search(block)
        label = CARD_EP_RE.search(block)
        seen.add(work_id)
        cards.append({
            "work_id": work_id,
            "category": category,
            "detail_url": f"{BASE_URL}/{category}Detail/{work_id}.html",
            "title": clean_text(title.group(1)) if title else "",
            "thumbnail": clean_text(image.group(1)) if image else "",
            "label": clean_text(label.group(1)) if label else "",
        })
    return cards


def result_count(markup: str) -> int | None:
    match = RESULT_COUNT_RE.search(markup)
    if not match:
        return None
    try:
        return int(match.group(1).replace(",", ""))
    except ValueError:
        return None


def json_ld_series(markup: str) -> dict:
    scripts = re.findall(
        r'<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>',
        markup,
        re.S | re.I,
    )
    for raw in scripts:
        try:
            payload = json.loads(raw.strip())
        except json.JSONDecodeError:
            continue
        nodes = payload.get("@graph") if isinstance(payload, dict) else None
        items = nodes if isinstance(nodes, list) else [payload]
        for node in items:
            if not isinstance(node, dict):
                continue
            kind = node.get("@type")
            kinds = kind if isinstance(kind, list) else [kind]
            if "TVSeries" in kinds:
                return node
    return {}


def meta_content(markup: str, name: str) -> str:
    match = re.search(
        rf'<meta[^>]+(?:property|name)="{re.escape(name)}"[^>]+content="([^"]*)"',
        markup,
        re.I,
    )
    if not match:
        match = re.search(
            rf'<meta[^>]+content="([^"]*)"[^>]+(?:property|name)="{re.escape(name)}"',
            markup,
            re.I,
        )
    return clean_text(match.group(1)) if match else ""


def https_url(value: object) -> str | None:
    if not isinstance(value, str) or not value.strip():
        return None
    url = html.unescape(value.strip())
    return url if url.startswith("https://") else None


def episode_embed_url(category: str, work_id: str, number: int, episode_total: int) -> str:
    base = f"{BASE_URL}/{category}/{work_id}.html/embed"
    if episode_total == 1:
        return base
    name = f"第 {number} 集".replace(" ", "-")
    return f"{base}?episode={urllib.parse.quote(name, safe='-')}"


def parse_detail(markup: str, detail_url: str, category: str) -> dict | None:
    status = STATUS_RE.search(markup)
    if not status or clean_text(status.group(1)) != COMPLETED:
        return None

    title_match = re.search(r"/[a-z]+Detail/(\d+)\.html", detail_url)
    if not title_match:
        return None
    work_id = title_match.group(1)

    series = json_ld_series(markup)
    title = clean_text(series.get("name"))
    if not title:
        heading = re.search(r"<h1[^>]*>(.*?)</h1>", markup, re.S)
        title = clean_text(heading.group(1)) if heading else ""
    if not title:
        page_title = re.search(r"<title[^>]*>(.*?)</title>", markup, re.S)
        title = clean_text(page_title.group(1)) if page_title else work_id

    episode_total: int | None = None
    raw_episodes = series.get("numberOfEpisodes")
    if isinstance(raw_episodes, int) and raw_episodes > 0:
        episode_total = raw_episodes
    else:
        page_title = re.search(r"<title[^>]*>(.*?)</title>", markup, re.S)
        fallback = EPISODE_TOTAL_RE.search(page_title.group(1)) if page_title else None
        if fallback:
            episode_total = int(fallback.group(1))
    if not episode_total:
        listed = series.get("episode")
        if isinstance(listed, list):
            episode_total = len(listed)
    if not episode_total or episode_total <= 0:
        return None

    poster = https_url(series.get("image")) or https_url(meta_content(markup, "og:image"))
    if not poster:
        image = re.search(r'<img[^>]+class="film-detail-poster"[^>]+src="([^"]+)"', markup)
        poster = https_url(image.group(1)) if image else None
    if not poster:
        return None

    description = clean_text(series.get("description")) or meta_content(markup, "description")

    raw_genres = series.get("genre")
    detail_genres = raw_genres if isinstance(raw_genres, list) else [raw_genres]
    genres: list[str] = []
    for value in [
        CATEGORY_LABELS.get(category, category),
        CATEGORY_NAMES.get(category, category),
        *detail_genres,
    ]:
        genre = clean_text(value)
        if genre and genre not in genres:
            genres.append(genre)

    views_match = VIEWS_RE.search(markup)
    views: int | None = None
    if views_match:
        try:
            views = int(views_match.group(1).replace(",", ""))
        except ValueError:
            views = None

    return {
        "work_id": work_id,
        "category": category,
        "title": title,
        "episode_total": episode_total,
        "poster": poster,
        "description": description,
        "genres": genres,
        "views": views,
        "detail_url": detail_url,
    }


def expand_episodes(detail: dict, max_episodes: int = DEFAULT_MAX_EPISODES) -> list[dict]:
    category = detail["category"]
    work_id = detail["work_id"]
    total = detail["episode_total"]
    if max_episodes > 0:
        total = min(total, max_episodes)
    films: list[dict] = []
    for number in range(1, total + 1):
        video_id = f"{work_id}-ep{number:02d}"
        source_url = f"{BASE_URL}/{category}/{work_id}/episode{number:02d}.html"
        films.append({
            "id": f"jy987:{video_id}",
            "title": f"{detail['title']} — EP.{number:02d}",
            "creator": CREATOR,
            "platform": "jy987",
            "videoId": video_id,
            "genres": detail["genres"],
            "thumbnail": detail["poster"],
            "sourceUrl": source_url,
            "embedUrl": episode_embed_url(category, work_id, number, detail["episode_total"]),
            "canonicalUrl": detail["detail_url"],
            "description": detail["description"],
            "score": None,
            "views": detail["views"] if number == 1 else None,
        })
    return films


def scrape(
    *,
    delay: float = DEFAULT_DELAY,
    output: Path,
    categories: list[str] | tuple[str, ...] = DEFAULT_CATEGORIES,
    max_works_per_category: int = DEFAULT_WORKS_PER_CATEGORY,
    max_episodes_per_series: int = DEFAULT_MAX_EPISODES,
) -> dict:
    films: list[dict] = []
    seen_ids: set[str] = set()
    total_works = 0

    for category in categories:
        accepted = 0
        page = 1
        total_pages: int | None = None
        print(f"[jy987:{category}] scanning completed works", file=sys.stderr)

        while accepted < max_works_per_category and (total_pages is None or page <= total_pages):
            markup = fetch_html(category_url(category, page))
            if total_pages is None:
                count = result_count(markup)
                total_pages = max(1, (count + 11) // 12) if count is not None else None
            cards = parse_category_cards(markup, category)
            if not cards:
                break
            for card in cards:
                if accepted >= max_works_per_category:
                    break
                if not is_completed_label(card["label"]):
                    print(
                        f"[jy987:{category}] {card['work_id']}: skipped ({card['label'] or 'unknown status'})",
                        file=sys.stderr,
                    )
                    continue
                detail_markup = fetch_html(card["detail_url"])
                detail = parse_detail(detail_markup, card["detail_url"], category)
                if delay:
                    time.sleep(delay)
                if detail is None:
                    print(
                        f"[jy987:{category}] {card['work_id']}: skipped (detail is not completed)",
                        file=sys.stderr,
                    )
                    continue
                episode_films = expand_episodes(detail, max_episodes_per_series)
                kept = 0
                for film in episode_films:
                    key = f"{film['platform']}:{film['videoId']}"
                    if key in seen_ids:
                        continue
                    seen_ids.add(key)
                    films.append(film)
                    kept += 1
                accepted += 1
                total_works += 1
                print(
                    f"[jy987:{category}] {detail['work_id']}: +{kept} episodes, "
                    f"{accepted}/{max_works_per_category} completed works, {len(films)} films",
                    file=sys.stderr,
                )
            page += 1
            if total_pages is not None and page > total_pages:
                break
            if page <= max(1, (total_pages or 999999)):
                if delay:
                    time.sleep(delay)

    result = {
        "source": BASE_URL + "/",
        "sources": [BASE_URL + "/"],
        "generatedAt": datetime.now(UTC).isoformat(),
        "count": len(films),
        "films": films,
    }
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(
        f"Scraped {total_works} completed jy987 works, {len(films)} episode films into {output}"
    )
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description="Scrape completed jy987 stories into catalog.json.")
    parser.add_argument("--output", type=Path, default=Path("jy987.json"))
    parser.add_argument("--delay", type=float, default=DEFAULT_DELAY, help="Delay between requests")
    parser.add_argument(
        "--categories",
        default=",".join(DEFAULT_CATEGORIES),
        help="Comma-separated category slugs",
    )
    parser.add_argument(
        "--max-works-per-category",
        type=int,
        default=DEFAULT_WORKS_PER_CATEGORY,
        help=f"Completed works to include per category (default {DEFAULT_WORKS_PER_CATEGORY})",
    )
    parser.add_argument(
        "--max-episodes-per-series",
        type=int,
        default=DEFAULT_MAX_EPISODES,
        help="Cap episodes per series; 0 means all (default)",
    )
    args = parser.parse_args()
    categories = [value.strip() for value in args.categories.split(",") if value.strip()]
    scrape(
        delay=max(0.0, args.delay),
        output=args.output,
        categories=categories,
        max_works_per_category=max(0, args.max_works_per_category),
        max_episodes_per_series=max(0, args.max_episodes_per_series),
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
