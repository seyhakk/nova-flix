# AI Film Flix content-ingestion plan

## Permission status

The owner confirmed permission for catalog ingestion on 2026-12-24. This covers automated collection of the public AI Film Flix catalog metadata (titles, descriptions, creator names, genres, artwork, scores, view counts and official provider links) into Nova Flix, and display of that metadata in the app with playback through the official YouTube/Vimeo players. Permission does not cover downloading or rehosting video media.

## Architecture (current implementation)

Centralized ingest (GitHub Actions + `scraper/scrape.py`):

- `.github/workflows/update-catalog.yml` runs `scraper/scrape.py` and `scraper/filter.py` every 6 hours at :17 UTC and on manual dispatch.
- Polite cadence: 1.5 s + jitter between routes, 2 s backoff, 429 `Retry-After` handling, stop on 401/403/404.
- `scraper/filter.py` removes Indian-language/regional films and Indian/Pakistani creators, documentaries, music, trailers/tutorials/reviews/news/tool promos and real-world footage, keeping AI movies and videos. It writes the same JSON shape with an updated `count` and prints a drop report.
- `scraper/validate.py` rejects missing required fields, invalid platforms, duplicate provider+video IDs, fewer than 500 films, a `count`/films mismatch, or a film-count drop over 40% vs the previous published catalog.
- Successful runs force-push a single-commit `catalog` branch; GitHub Pages serves it at `https://seyhakk.github.io/nova-flix/catalog.json`.
- Latest filtered snapshot: 14,140 AI movies/videos (13,510 YouTube, 630 Vimeo), 0 missing creators, 0 missing thumbnails, filtered from 20,546 raw entries.

Android app (`CatalogRepository`):

- Never scrapes the site. Downloads only the published JSON feed with `If-None-Match` / `If-Modified-Since`.
- Refreshes automatically on launch only if the cache is missing or older than 24 hours; manual refresh in Profile.
- Caches the feed in `files/catalog_cache.json` and reads/parses off the main thread.
- Playback never proxies or downloads media; the WebView loads the official YouTube/Vimeo embed only.

## Sources used

Only public catalog HTML routes linked from the site navigation. No `/api/`, hidden endpoints, login bypass, anti-bot circumvention or provider restriction bypass.

## Catalog record

```json
{
  "id": "aifilmflix:nomads",
  "title": "NOMADS",
  "creator": "D4 - Studios",
  "platform": "youtube",
  "videoId": "nwfqf2VP7Eo",
  "genres": ["sci-fi"],
  "thumbnail": "https://i.ytimg.com/vi/nwfqf2VP7Eo/hqdefault.jpg",
  "sourceUrl": "https://www.youtube.com/watch?v=nwfqf2VP7Eo",
  "embedUrl": "https://www.youtube.com/embed/nwfqf2VP7Eo?playsinline=1&rel=0",
  "canonicalUrl": "https://aifilmflix.com/watch/nomads",
  "description": "A quiet, slow-burn sci-fi journey about two wanderers and the world between destinations.",
  "score": null,
  "views": 3100
}
```

## Operational rules

- Keep refresh manual or at most once per app launch unless the owner approves a higher cadence.
- Do not download video files; bookmarks are local IDs only.
- Attribute the catalog source in Profile ("Visit AI Film Flix").
- If the owner supplies an API or JSON export later, switch `CatalogRepository` to that source; the parser can remain as fallback.
- Respect takedown/correction requests: update the site source and ship a refreshed catalog or parser change.
- Watch the size of the direct scrape (20k+ films); monitor cache parse time and memory on low-end devices.

## Known limits

- Embeddability and regional availability are decided by YouTube/Vimeo.
- HTML class names are an external contract; if the site redesigns cards, update `HtmlCatalogParser` and its test fixture.
