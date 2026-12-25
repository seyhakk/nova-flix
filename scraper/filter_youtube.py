"""Drop YouTube videos that require age verification or are otherwise unplayable.

YouTube's public oEmbed endpoint answers 401/403 for videos that require
sign-in (age-restricted) or disallow embedding, and 404 for removed/private
videos. Checking oEmbed is one small request per video, unlike fetching the
full watch page, so the catalog can be rechecked on every scheduled run.
Transient errors (429, 5xx, timeouts) are retried and never drop a film.
"""
from __future__ import annotations

import argparse
import collections
import concurrent.futures
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

OEMBED_URL = "https://www.youtube.com/oembed"
USER_AGENT = "NovaFlix/0.3 (catalog availability check)"


def oembed_status(video_id: str, *, timeout: float = 15.0, retries: int = 3) -> int | None:
    """Return the oEmbed HTTP status, or None when it cannot be determined."""
    query = urllib.parse.urlencode({
        "url": f"https://www.youtube.com/watch?v={video_id}",
        "format": "json",
    })
    url = f"{OEMBED_URL}?{query}"
    for attempt in range(retries):
        request = urllib.request.Request(
            url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"}
        )
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return response.status
        except urllib.error.HTTPError as exc:
            if exc.code == 429 or exc.code >= 500:
                if attempt + 1 < retries:
                    time.sleep(min(1.5 * (attempt + 1), 6.0))
                    continue
                return None
            return exc.code
        except (urllib.error.URLError, TimeoutError, OSError):
            if attempt + 1 < retries:
                time.sleep(min(1.0 * (attempt + 1), 4.0))
                continue
    return None


def classify_status(status: int | None) -> str | None:
    """Return a drop reason for an oEmbed status, or None to keep the film."""
    if status is None:
        return None
    if 200 <= status < 300:
        return None
    if status in (401, 403):
        return "age_restricted"
    if status == 404:
        return "unavailable"
    return "unavailable"


def apply_check(films: list[dict], *, workers: int = 16, checker=oembed_status) -> tuple[list[dict], dict[str, int]]:
    """Check YouTube entries and return (kept, drop_counts)."""
    results: dict[int, int | None] = {}
    indexes = [
        index for index, film in enumerate(films)
        if isinstance(film, dict) and film.get("platform") == "youtube" and film.get("videoId")
    ]
    if indexes:
        with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, workers)) as pool:
            futures = {
                pool.submit(checker, str(films[index]["videoId"])): index
                for index in indexes
            }
            for future in concurrent.futures.as_completed(futures):
                index = futures[future]
                try:
                    results[index] = future.result()
                except Exception:
                    results[index] = None

    kept: list[dict] = []
    drops: collections.Counter[str] = collections.Counter()
    for index, film in enumerate(films):
        reason = classify_status(results.get(index)) if index in results else None
        if reason:
            drops[reason] += 1
        else:
            kept.append(film)
    return kept, dict(drops)


def main() -> int:
    parser = argparse.ArgumentParser(description="Drop age-restricted or unavailable YouTube videos.")
    parser.add_argument("catalog", type=Path, help="Input catalog.json")
    parser.add_argument("--output", type=Path, help="Write filtered catalog here")
    parser.add_argument("--report", action="store_true", help="Print drop summary")
    parser.add_argument("--workers", type=int, default=16, help="Concurrent oEmbed checks")
    args = parser.parse_args()

    with args.catalog.open(encoding="utf-8") as handle:
        payload = json.load(handle)
    films = payload.get("films") or []
    kept, drops = apply_check(films, workers=args.workers)

    if args.report or not args.output:
        print(f"Input: {len(films)}")
        print(f"Kept:  {len(kept)}")
        for reason, count in sorted(drops.items(), key=lambda item: -item[1]):
            print(f"  dropped {reason}: {count}")
    if args.output:
        out = dict(payload)
        out["count"] = len(kept)
        out["films"] = kept
        with args.output.open("w", encoding="utf-8") as handle:
            json.dump(out, handle, ensure_ascii=False, indent=2)
        print(f"Wrote {len(kept)} films to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
