"""Scrape the public Juxiaoman catalog (AI short/comic dramas on Bilibili embeds).

Uses only public HTML routes: sitemap, category pages, drama pages and episode
pages. Does not touch /api/ or /pages/ (disallowed by robots.txt). When a
previous catalog is supplied, unchanged episodes are reused and only new
episode pages are fetched.
"""
from __future__ import annotations

import argparse
import concurrent.futures
import html
import json
import random
import re
import sys
import threading
import time
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

BASE = "https://juxiaoman.com"
USER_AGENT = "NovaFlix/0.3 (public catalog metadata)"
MAX_WORKERS = 3
REQUEST_DELAY = 0.35

CATEGORIES = {
    "chongsheng": "重生 · Rebirth",
    "chuanyue": "穿越 · Time Travel",
    "nixi": "逆袭 · Comeback",
    "dushi": "都市 · Urban",
    "haomen": "豪门 · Rich Family",
    "gufeng": "古风 · Ancient Fantasy",
    "xuanhuan": "玄幻 · Xuanhuan",
    "moshi": "末世 · Apocalypse",
    "xitong": "系统 · System",
    "tianchong": "甜宠 · Sweet Romance",
    "xuanyi": "悬疑 · Suspense",
    "gaoxiao": "搞笑 · Comedy",
}
CATEGORY_ORDER = list(CATEGORIES)

LD_RE = re.compile(r'<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>', re.S)
VIEWS_RE = re.compile(r"([\d.]+)\s*(万|亿)?\s*播放")
AUTHOR_RE = re.compile(r"作者\s*([^<\s，,。]+)")
BVID_RE = re.compile(r"(BV[0-9A-Za-z]{10})")

_delay_lock = threading.Lock()
_last_request = 0.0


@dataclass
class Film:
    id: str
    title: str
    creator: str
    platform: str
    videoId: str
    genres: list[str]
    thumbnail: str | None
    sourceUrl: str
    embedUrl: str
    canonicalUrl: str
    description: str | None = None
    score: float | None = None
    views: int | None = None


def _throttle() -> None:
    global _last_request
    with _delay_lock:
        wait = REQUEST_DELAY - (time.monotonic() - _last_request)
        if wait > 0:
            time.sleep(wait + random.random() * 0.1)
        _last_request = time.monotonic()


def fetch(url: str, retries: int = 3, delay: float = 2.0) -> str:
    last: Exception | None = None
    for attempt in range(retries):
        _throttle()
        try:
            request = Request(url, headers={"User-Agent": USER_AGENT, "Accept": "text/html"})
            with urlopen(request, timeout=30) as response:
                return response.read().decode("utf-8-sig", "replace")
        except HTTPError as exc:
            last = exc
            if exc.code == 429 and attempt + 1 < retries:
                wait = exc.headers.get("Retry-After", "")
                try:
                    seconds = min(max(int(wait), 1), 60)
                except ValueError:
                    seconds = min(delay * (attempt + 1), 60)
                print(f"Rate limited on {url}; waiting {seconds}s", file=sys.stderr)
                time.sleep(seconds)
                continue
            if exc.code in (401, 403, 404):
                raise RuntimeError(f"HTTP {exc.code} for {url}") from exc
            if attempt + 1 < retries:
                time.sleep(delay * (attempt + 1))
        except (URLError, TimeoutError) as exc:
            last = exc
            if attempt + 1 < retries:
                time.sleep(delay * (attempt + 1))
    raise RuntimeError(f"Failed to fetch {url}: {last}")


def clean_text(value: object) -> str:
    return " ".join(html.unescape(str(value or "")).split())


def parse_json_ld(page: str) -> list[dict]:
    items: list[dict] = []
    for raw in LD_RE.findall(page):
        try:
            value = json.loads(raw)
        except json.JSONDecodeError:
            continue
        if isinstance(value, list):
            items.extend(v for v in value if isinstance(v, dict))
        elif isinstance(value, dict):
            items.append(value)
    return items


def video_object(page: str) -> dict:
    for item in parse_json_ld(page):
        if item.get("@type") == "VideoObject":
            return item
    return {}


def parse_views(text: str) -> int | None:
    match = VIEWS_RE.search(text)
    if not match:
        return None
    amount = float(match.group(1))
    multiplier = {"万": 10_000, "亿": 100_000_000, None: 1}[match.group(2)]
    return int(amount * multiplier)


def parse_author(page: str) -> str | None:
    match = AUTHOR_RE.search(page)
    return clean_text(match.group(1)) or None if match else None


def parse_episode_numbers(page: str, slug: str) -> list[int]:
    escaped = re.escape(slug)
    found = re.findall(rf"/ju/{escaped}/ep(\d+)/", page)
    return sorted({int(value) for value in found})


def parse_drama(slug: str, page: str, categories_by_slug: dict[str, list[str]]) -> dict | None:
    video = video_object(page)
    title = clean_text(video.get("name"))
    if not title:
        match = re.search(r"<title>(.*?)</title>", page, re.S)
        if match:
            title = clean_text(match.group(1)).split("|")[-1].removesuffix("全集在线看").strip()
    if not title:
        return None
    description = clean_text(video.get("description"))
    if not description:
        match = re.search(r'<meta[^>]+name="description"[^>]+content="([^"]*)"', page)
        description = clean_text(match.group(1)) if match else ""
    thumbnail = clean_text(video.get("thumbnailUrl"))
    if not thumbnail:
        match = re.search(r'<meta[^>]+property="og:image"[^>]+content="([^"]*)"', page)
        thumbnail = clean_text(match.group(1)) if match else ""
    episodes = parse_episode_numbers(page, slug)
    if not episodes:
        episodes = [1]
    genres = categories_by_slug.get(slug)
    if not genres:
        detail_cats = [c for c in CATEGORY_ORDER if f"/fenlei/{c}/" in page]
        genres = [CATEGORIES[c] for c in detail_cats]
    return {
        "slug": slug,
        "title": title,
        "description": description or None,
        "thumbnail": thumbnail or None,
        "views": parse_views(page),
        "episodes": episodes,
        "genres": genres or ["AI Short"],
    }


def parse_episode(page: str, slug: str, number: int) -> dict | None:
    video = video_object(page)
    embed = clean_text(video.get("embedUrl"))
    source = clean_text(video.get("contentUrl"))
    if not embed:
        match = re.search(r"https://player\.bilibili\.com/player\.html\?[^\"'<> ]+", page)
        embed = html.unescape(match.group(0)) if match else ""
    if not embed.startswith("https://"):
        return None
    bvid_match = BVID_RE.search(embed) or BVID_RE.search(source)
    if not bvid_match:
        return None
    bvid = bvid_match.group(1)
    part_match = re.search(r"[?&]p=(\d+)", embed) or re.search(r"[?&]p=(\d+)", source)
    part = int(part_match.group(1)) if part_match else 1
    video_id = bvid if part == 1 else f"{bvid}_p{part}"
    if not source:
        source = f"https://www.bilibili.com/video/{bvid}"
        if part > 1:
            source += f"?p={part}"
    elif part > 1 and "p=" not in source:
        source += ("&" if "?" in source else "?") + f"p={part}"
    return {
        "slug": slug,
        "videoId": video_id,
        "sourceUrl": source,
        "embedUrl": embed,
        "author": parse_author(page),
        "title": clean_text(video.get("name")),
        "number": number,
    }


def load_categories() -> dict[str, list[str]]:
    by_slug: dict[str, list[str]] = {}
    urls = [(slug, f"{BASE}/fenlei/{slug}/") for slug in CATEGORY_ORDER]
    with concurrent.futures.ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
        results = list(pool.map(lambda item: (item[0], fetch(item[1])), urls))
    for slug, page in results:
        for drama_slug in re.findall(r"https://juxiaoman\.com/ju/([^/\"?#]+)/?", page):
            if drama_slug.startswith("ep") and drama_slug[2:].isdigit():
                continue
            by_slug.setdefault(drama_slug, [])
            if CATEGORIES[slug] not in by_slug[drama_slug]:
                by_slug[drama_slug].append(CATEGORIES[slug])
    return by_slug


def sitemap_dramas() -> list[str]:
    xml = fetch(f"{BASE}/sitemap-dramas.xml")
    urls = re.findall(r"<loc>(.*?)</loc>", xml)
    seen: list[str] = []
    for url in urls:
        url = html.unescape(url.strip())
        if "/ju/" not in url:
            continue
        if not url.endswith("/"):
            url += "/"
        if url not in seen:
            seen.append(url)
    return seen


def load_previous(path: Path | None) -> dict[str, dict]:
    if not path or not path.exists():
        return {}
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        print(f"WARN: could not read previous catalog: {exc}", file=sys.stderr)
        return {}
    reused: dict[str, dict] = {}
    for film in payload.get("films", []):
        if (
            isinstance(film, dict)
            and film.get("platform") == "bilibili"
            and film.get("canonicalUrl")
            and film.get("embedUrl")
            and film.get("videoId")
        ):
            reused[film["canonicalUrl"]] = film
    return reused


def scrape(full: bool, previous_path: Path | None) -> list[Film]:
    categories_by_slug = load_categories()
    drama_urls = sitemap_dramas()
    for slug in categories_by_slug:
        url = f"{BASE}/ju/{slug}/"
        if url not in drama_urls:
            drama_urls.append(url)
    print(f"Juxiaoman: {len(drama_urls)} dramas, {len(categories_by_slug)} categorized", file=sys.stderr)

    previous = {} if full else load_previous(previous_path)
    print(f"Juxiaoman: {len(previous)} reusable episodes from previous catalog", file=sys.stderr)

    def fetch_detail(url: str) -> tuple[str, str | None]:
        slug = url.rstrip("/").rsplit("/", 1)[-1]
        try:
            return slug, fetch(url)
        except Exception as exc:
            print(f"WARN: drama {url} failed: {exc}", file=sys.stderr)
            return slug, None

    with concurrent.futures.ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
        detail_pages = list(pool.map(fetch_detail, drama_urls))

    dramas: list[dict] = []
    for slug, page in detail_pages:
        if not page:
            continue
        drama = parse_drama(slug, page, categories_by_slug)
        if drama:
            dramas.append(drama)

    episode_jobs: list[tuple[dict, int, str]] = []
    to_fetch: list[tuple[str, int, str]] = []
    for drama in dramas:
        for number in drama["episodes"]:
            canonical = f"{BASE}/ju/{drama['slug']}/ep{number}/"
            prev = previous.get(canonical)
            needs_fetch = full or not prev or prev.get("creator") in (None, "", "剧小满")
            if needs_fetch:
                to_fetch.append((drama["slug"], number, canonical))
            else:
                episode_jobs.append((drama, number, canonical))

    print(f"Juxiaoman: fetching {len(to_fetch)} new episode pages", file=sys.stderr)
    fetched_episodes: dict[str, dict] = {}

    def fetch_episode(job: tuple[str, int, str]) -> tuple[str, dict | None]:
        slug, number, url = job
        try:
            page = fetch(url)
        except Exception as exc:
            print(f"WARN: episode {url} failed: {exc}", file=sys.stderr)
            return url, None
        return url, parse_episode(page, slug, number)

    if to_fetch:
        with concurrent.futures.ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
            for url, parsed in pool.map(fetch_episode, to_fetch):
                if parsed:
                    fetched_episodes[url] = parsed

    authors_by_slug: dict[str, str] = {}
    for _, parsed in fetched_episodes.items():
        if parsed["author"]:
            authors_by_slug.setdefault(parsed["slug"], parsed["author"])

    films: list[Film] = []
    seen_bvid: set[str] = set()
    skipped = 0
    for drama in dramas:
        total = len(drama["episodes"])
        author = authors_by_slug.get(drama["slug"])
        if not author:
            # first cached entry may know the creator
            for number in drama["episodes"]:
                prev = previous.get(f"{BASE}/ju/{drama['slug']}/ep{number}/")
                if prev and prev.get("creator") not in (None, "", "剧小满"):
                    author = prev["creator"]
                    break
        creator = author or "剧小满"
        for number in drama["episodes"]:
            canonical = f"{BASE}/ju/{drama['slug']}/ep{number}/"
            prev = previous.get(canonical)
            fresh = fetched_episodes.get(canonical)
            if fresh:
                video_id = fresh["videoId"]
                source_url = fresh["sourceUrl"]
                embed_url = fresh["embedUrl"]
                if fresh["author"]:
                    creator = fresh["author"]
            elif prev:
                video_id = str(prev["videoId"])
                source_url = str(prev["sourceUrl"])
                embed_url = str(prev["embedUrl"])
            else:
                skipped += 1
                continue
            if video_id in seen_bvid:
                skipped += 1
                continue
            seen_bvid.add(video_id)
            title = drama["title"] if total == 1 else f"{drama['title']} · 第{number}集"
            films.append(Film(
                id=f"juxiaoman:{drama['slug']}:ep{number}",
                title=title,
                creator=creator,
                platform="bilibili",
                videoId=video_id,
                genres=drama["genres"],
                thumbnail=drama["thumbnail"],
                sourceUrl=source_url,
                embedUrl=embed_url,
                canonicalUrl=canonical,
                description=drama["description"],
                score=None,
                views=drama["views"],
            ))
    if skipped:
        print(f"WARN: skipped {skipped} episodes (missing embed or duplicate video)", file=sys.stderr)
    print(f"Juxiaoman: {len(films)} episodes from {len(dramas)} dramas", file=sys.stderr)
    return films


def main() -> int:
    parser = argparse.ArgumentParser(description="Scrape the public Juxiaoman catalog metadata.")
    parser.add_argument("--output", type=Path, default=Path("juxiaoman.json"))
    parser.add_argument("--previous", type=Path, help="Previous published catalog for incremental reuse")
    parser.add_argument("--full", action="store_true", help="Refetch every episode page")
    args = parser.parse_args()

    films = scrape(args.full, args.previous)
    payload = {
        "source": BASE + "/",
        "generatedAt": datetime.now(UTC).isoformat(),
        "count": len(films),
        "films": [asdict(film) for film in films],
    }
    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Wrote {len(films)} Juxiaoman episodes to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
