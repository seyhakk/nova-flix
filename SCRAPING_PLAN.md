# AI Film Flix content-ingestion plan

## Permission status

The owner confirmed permission for catalog ingestion on 2026-12-24. This covers automated collection of the public AI Film Flix catalog metadata (titles, descriptions, creator names, genres, artwork, scores, view counts and official provider links) into Nova Flix, and display of that metadata in the app with playback through the official YouTube/Vimeo players. Permission does not cover downloading or rehosting video media.

## Architecture (current implementation)

Android app (`CatalogRepository` + `HtmlCatalogParser`):

- Fetches the public catalog routes `/features`, `/new`, `/shorts` and `/series` directly over HTTPS from the app.
- Polite cadence: 750 ms between routes, at most three attempts per route on failure, one refresh per user tap or first launch.
- Parses each `a.classList="card"` block into a `Film` record: stable `PROVIDER:videoId` bookmark ID, title, creator, genres, description, score, view count, thumbnail, canonical page URL, official source URL and official embed URL.
- Deduplicates by provider + video ID across routes.
- Stores the parsed catalog JSON in app-private storage (`files/catalog_cache.json`), migrated from the earlier SharedPreferences cache. Cache is read off the main thread.
- Playback never proxies or downloads media; the WebView loads the official YouTube/Vimeo embed only.

Server-side ingest (`scraper/scrape.py`):

- Standard-library Python CLI, same routes and parsing rules.
- Writes a full snapshot `scraper/catalog.json` for offline inspection or future hosting.
- Latest snapshot: 20,417 deduplicated films (19,758 YouTube, 659 Vimeo), 0 missing creators, 0 missing thumbnails.

## Sources used

Only public catalog HTML routes linked from the site navigation. No `/api/`, hidden endpoints, login bypass, anti-bot circumvention or provider restriction bypass.

## Catalog record

```json
{
  "id": "YOUTUBE:Y-MMGe3wRhE",
  "title": "Dackalti",
  "creator": "South Ki Cinema",
  "platform": "youtube",
  "videoId": "Y-MMGe3wRhE",
  "genres": ["comedy"],
  "thumbnail": "https://i.ytimg.com/vi/Y-MMGe3wRhE/hqdefault.jpg",
  "sourceUrl": "https://www.youtube.com/watch?v=Y-MMGe3wRhE",
  "embedUrl": "https://www.youtube.com/embed/Y-MMGe3wRhE?playsinline=1&rel=0",
  "canonicalUrl": "https://aifilmflix.com/watch/dackalti",
  "description": "…",
  "score": 9.7,
  "views": 78000000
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
