from __future__ import annotations

import argparse
import html
import json
import random
import re
import sys
import time
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from html.parser import HTMLParser
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin
from urllib.request import Request, urlopen

BASE = "https://aifilmflix.com"
USER_AGENT = "NovaFlix/0.3 (authorized catalog integration)"
ROUTES = {
    "features": "/features",
    "new": "/new",
    "shorts": "/shorts",
    "series": "/series",
}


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


class CardParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.cards: list[dict[str, str]] = []
        self._card: dict[str, str] | None = None
        self._capture: str | None = None
        self._buffer: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        data = {k: v or "" for k, v in attrs}
        if tag == "a" and "card" in data.get("class", "").split():
            self._card = dict(data)
            self._card.update({"_title": "", "_meta": "", "_desc": "", "_views": "", "_score": ""})
        elif self._card is not None:
            classes = data.get("class", "").split()
            if tag == "img" and not self._card.get("_image"):
                self._card["_image"] = data.get("src", "")
            if "card-title" in classes:
                self._capture, self._buffer = "title", []
            elif "card-meta" in classes:
                self._capture, self._buffer = "meta", []
            elif "card-log" in classes:
                self._capture, self._buffer = "desc", []
            elif "card-views" in classes:
                self._capture, self._buffer = "views", []
            elif "score" in classes:
                self._card["_score"] = data.get("title", "")

    def handle_endtag(self, tag: str) -> None:
        if self._card is not None and self._capture:
            if (self._capture == "title" and tag == "h3") or (
                self._capture in {"meta", "desc", "views"} and tag == "p"
            ):
                key = {"title": "_title", "meta": "_meta", "desc": "_desc", "views": "_views"}[self._capture]
                self._card[key] = " ".join("".join(self._buffer).split())
                self._capture = None
        if tag == "a" and self._card is not None:
            self.cards.append(self._card)
            self._card = None

    def handle_data(self, data: str) -> None:
        if self._capture:
            self._buffer.append(data)


def fetch(url: str, retries: int = 3, delay: float = 2.0) -> str:
    last: Exception | None = None
    for attempt in range(retries):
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
                raise RuntimeError(f"HTTP {exc.code} for {url}; stopping without retry") from exc
            if attempt + 1 < retries:
                time.sleep(delay * (attempt + 1))
        except (URLError, TimeoutError) as exc:
            last = exc
            if attempt + 1 < retries:
                time.sleep(delay * (attempt + 1))
    raise RuntimeError(f"Failed to fetch {url}: {last}")


def parse_views(value: str) -> int | None:
    match = re.search(r"([\d.]+)\s*([KMB])?", value.replace(",", ""))
    if not match:
        return None
    amount = float(match.group(1))
    suffix = (match.group(2) or "").upper()
    return int(amount * {"": 1, "K": 1_000, "M": 1_000_000, "B": 1_000_000_000}[suffix])


def parse_score(raw: str) -> float | None:
    try:
        return float(raw)
    except ValueError:
        return None


def parse_video(raw: dict[str, str]) -> tuple[str, str, str] | None:
    platform = raw.get("data-platform", "").lower()
    embed = html.unescape(raw.get("data-embed", ""))
    if platform == "youtube":
        match = re.search(r"(?:embed/|watch\?v=|youtu\.be/)([A-Za-z0-9_-]{11})", embed)
        if not match:
            return None
        video_id = match.group(1)
        return "youtube", video_id, f"https://www.youtube.com/watch?v={video_id}"
    if platform == "vimeo":
        match = re.search(r"vimeo\.com/(?:video/)?(\d+)", embed)
        if not match:
            return None
        video_id = match.group(1)
        return "vimeo", video_id, f"https://vimeo.com/{video_id}"
    return None


def to_film(raw: dict[str, str]) -> Film | None:
    href = raw.get("href", "")
    if not href.startswith("/watch/"):
        return None
    parsed = parse_video(raw)
    if not parsed:
        return None
    platform, video_id, source_url = parsed
    title = html.unescape(raw.get("data-title") or raw.get("_title") or "").strip()
    creator = html.unescape(raw.get("data-creator") or "").strip()
    if not creator and raw.get("_meta"):
        creator = raw["_meta"].split(" Â· ")[0].strip()
    if not title:
        return None
    genres = [genre.strip() for genre in raw.get("data-genres", "").split(",") if genre.strip()]
    embed_url = (
        f"https://www.youtube.com/embed/{video_id}?playsinline=1&rel=0"
        if platform == "youtube"
        else (
            f"https://player.vimeo.com/video/{video_id}"
            "?playsinline=1&title=0&byline=0&portrait=0&badge=0&vimeo_logo=0&dnt=1&pip=0&controls=1"
        )
    )
    slug = raw.get("data-slug") or href.rsplit("/", 1)[-1]
    return Film(
        id=f"aifilmflix:{slug}",
        title=title,
        creator=creator,
        platform=platform,
        videoId=video_id,
        genres=genres,
        thumbnail=html.unescape(raw.get("_image", "")) or None,
        sourceUrl=source_url,
        embedUrl=embed_url,
        canonicalUrl=urljoin(BASE + "/", href.lstrip("/")),
        description=html.unescape(raw.get("_desc") or "").strip() or None,
        score=parse_score(raw.get("_score", "")),
        views=parse_views(raw.get("_views", "")),
    )


def scrape_route(route: str) -> list[Film]:
    page = fetch(urljoin(BASE + "/", route.lstrip("/")))
    parser = CardParser()
    parser.feed(page)
    return [film for raw in parser.cards if (film := to_film(raw))]


def scrape_catalog(routes: dict[str, str] | None = None) -> list[Film]:
    routes = routes or ROUTES
    by_id: dict[str, Film] = {}
    for index, (name, route) in enumerate(routes.items()):
        if index:
            time.sleep(1.5 + random.random())
        print(f"Scraping {name}: {route}", file=sys.stderr)
        for film in scrape_route(route):
            by_id.setdefault(film.id, film)
    return list(by_id.values())


def main() -> int:
    parser = argparse.ArgumentParser(description="Scrape the authorized AI Film Flix public catalog metadata.")
    parser.add_argument("--output", default="catalog.json")
    parser.add_argument("--route", action="append", help="Only scrape a route, e.g. --route /features")
    args = parser.parse_args()
    routes = ROUTES
    if args.route:
        routes = {route.strip("/") or "root": route for route in args.route}
    films = scrape_catalog(routes)
    payload = {
        "source": BASE,
        "generatedAt": datetime.now(UTC).isoformat(),
        "count": len(films),
        "films": [asdict(film) for film in films],
    }
    with open(args.output, "w", encoding="utf-8") as out:
        json.dump(payload, out, ensure_ascii=False, indent=2)
    print(f"Wrote {len(films)} films to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

