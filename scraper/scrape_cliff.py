"""Scrape the public CLIFF catalog API into the shared catalog feed schema.

Only public catalog/work routes are read. Episodes that are paid, unreleased or
adult-verification-locked are skipped so every catalog entry is playable by the
official watch page without signing in.
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import UTC, datetime
from pathlib import Path
from urllib.parse import urljoin

BASE_URL = "https://watchcliff.com"
CATALOG_PATH = "/api/catalog?locale=en"
WORK_PATH = "/api/works/{slug}?locale=en"
USER_AGENT = "NovaFlix/0.3 (catalog ingestion)"
BL_GENRE = "bl"
BL_WORK_LIMIT = 5


def is_bl_film(film: dict) -> bool:
    return BL_GENRE in {str(genre).strip().casefold() for genre in film.get("genres", [])}


def fetch_json(url: str, *, retries: int = 4, timeout: int = 45) -> dict:
    headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    last: Exception | None = None
    for attempt in range(retries):
        request = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
            last = exc
            if attempt + 1 < retries:
                time.sleep(min(1.5 * (attempt + 1), 8.0))
    raise RuntimeError(f"CLIFF request failed for {url}: {last}")


def absolute_url(value: object) -> str | None:
    if not isinstance(value, str) or not value.strip():
        return None
    url = urljoin(BASE_URL + "/", value.strip())
    return url if url.startswith("https://") else None


def clean_text(value: object) -> str:
    if not isinstance(value, str):
        return ""
    return " ".join(value.split())


def episode_title(work: dict, episode: dict) -> str:
    work_title = clean_text(work.get("title")) or "CLIFF drama"
    title = clean_text(episode.get("title"))
    number = episode.get("number")
    parts = [work_title]
    if isinstance(number, int) and number > 0:
        parts.append(f"EP.{number:02d}")
    if title and title != work_title:
        parts.append(title)
    return " — ".join(parts)


def parse_work(payload: dict) -> list[dict]:
    work = payload.get("work") if isinstance(payload.get("work"), dict) else {}
    if not work or work.get("ageLocked"):
        return []
    creator = payload.get("creator") if isinstance(payload.get("creator"), dict) else {}
    creator_name = clean_text(creator.get("name")) or "CLIFF creator"
    slug = clean_text(work.get("slug"))
    genres = [clean_text(g) for g in work.get("genres", []) if clean_text(g)]
    description_fallback = clean_text(work.get("synopsis"))
    poster = absolute_url(work.get("posterUrl")) or absolute_url(work.get("heroUrl"))

    items: list[tuple[dict, bool]] = []
    for episode in payload.get("episodes") or []:
        if isinstance(episode, dict):
            items.append((episode, False))
    for special in payload.get("specials") or []:
        if isinstance(special, dict):
            items.append((special, True))

    films: list[dict] = []
    for episode, is_special in items:
        if episode.get("adult"):
            continue
        number = episode.get("number")
        if not is_special and number == 0:
            continue  # teaser/trailer, not an episode
        access = episode.get("access") if isinstance(episode.get("access"), dict) else {}
        if access.get("state") != "FREE" or access.get("reason"):
            continue
        episode_id = clean_text(episode.get("id"))
        if not episode_id:
            continue
        title = episode_title(work, episode)
        if is_special:
            special_title = clean_text(episode.get("title"))
            title = f"{clean_text(work.get('title')) or 'CLIFF drama'} — {special_title}" if special_title else title
        thumbnail = absolute_url(episode.get("thumbnailUrl")) or poster
        description = clean_text(episode.get("description")) or description_fallback
        source_url = f"{BASE_URL}/en/watch/{urllib.parse.quote(episode_id, safe='')}"
        canonical_url = f"{BASE_URL}/en/work/{urllib.parse.quote(slug, safe='')}" if slug else None
        films.append({
            "id": f"cliff:{episode_id}",
            "title": title,
            "creator": creator_name,
            "platform": "cliff",
            "videoId": episode_id,
            "genres": genres,
            "thumbnail": thumbnail,
            "sourceUrl": source_url,
            "embedUrl": source_url,
            "canonicalUrl": canonical_url,
            "description": description,
            "score": None,
            "views": None,
        })
    return films


def scrape(*, delay: float = 0.15, output: Path, max_bl_works: int = BL_WORK_LIMIT) -> dict:
    works: list[dict] = []
    offset = 0
    seen_offsets: set[int] = set()
    while offset not in seen_offsets:
        seen_offsets.add(offset)
        payload = fetch_json(f"{BASE_URL}{CATALOG_PATH}&offset={offset}")
        data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
        works.extend(w for w in data.get("works") or [] if isinstance(w, dict))
        next_offset = data.get("nextOffset")
        if not isinstance(next_offset, int) or next_offset <= offset:
            break
        offset = next_offset

    films: list[dict] = []
    seen_ids: set[str] = set()
    bl_works_kept = 0
    for index, work in enumerate(works, start=1):
        slug = clean_text(work.get("slug"))
        if not slug:
            continue
        payload = fetch_json(BASE_URL + WORK_PATH.format(slug=urllib.parse.quote(slug, safe="")))
        data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
        work_films = parse_work(data)
        is_bl = any(is_bl_film(film) for film in work_films)
        if is_bl and bl_works_kept >= max_bl_works:
            print(f"[cliff {index}/{len(works)}] {slug}: skipped BL (limit {max_bl_works} works)", file=sys.stderr)
            continue
        kept = 0
        for film in work_films:
            key = f"{film['platform']}:{film['videoId']}"
            if key in seen_ids:
                continue
            seen_ids.add(key)
            films.append(film)
            kept += 1
        if kept and is_bl:
            bl_works_kept += 1
        print(f"[cliff {index}/{len(works)}] {slug}: +{kept}, {len(films)} free films", file=sys.stderr)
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
        f"Scraped {len(works)} CLIFF works, {len(films)} free non-adult films "
        f"(BL works kept: {bl_works_kept}/{max_bl_works}) into {output}"
    )
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description="Scrape CLIFF's public catalog into catalog.json.")
    parser.add_argument("--output", type=Path, default=Path("cliff.json"))
    parser.add_argument("--delay", type=float, default=0.15, help="Delay between work requests")
    parser.add_argument(
        "--max-bl-works",
        type=int,
        default=BL_WORK_LIMIT,
        help=f"Maximum BL works to include (default {BL_WORK_LIMIT})",
    )
    args = parser.parse_args()
    scrape(
        delay=max(0.0, args.delay),
        output=args.output,
        max_bl_works=max(0, args.max_bl_works),
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
