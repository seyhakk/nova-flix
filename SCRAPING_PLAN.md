# AI Film Flix content-ingestion plan

## Permission status

The owner confirmed permission for AI Film Flix catalog ingestion on 2026-12-24. This covers automated collection of the public AI Film Flix catalog metadata (titles, descriptions, creator names, genres, artwork, scores, view counts and official provider links) into Nova Flix, and display of that metadata in the app with playback through the official YouTube/Vimeo players. Permission does not cover downloading or rehosting video media.

CLIFF entries use CLIFF's public catalog and work APIs (`https://watchcliff.com/api/catalog?locale=en`, `/api/works/<slug>?locale=en`) and link to the official CLIFF watch page. Only free, non-adult, non-teaser episodes are listed.

JY987 entries use public jy987.com category pages with `state=completed` and detail pages whose status is `状态：已完结`; ongoing cards (`更新至...集`) are skipped. Playback links to the site's public `/embed` iframe. The scraped catalog only stores metadata and provider embed links.

## Architecture (current implementation)

Centralized ingest (GitHub Actions + `scraper/scrape.py`):

- `.github/workflows/update-catalog.yml` runs `scraper/scrape.py`, `scraper/filter.py`, `scraper/scrape_cliff.py` and `scraper/scrape_jy987.py` every 6 hours at :17 UTC and on manual dispatch.
- Polite cadence: 1.5 s + jitter between AI Film Flix routes. Public HTML routes only.
- `scraper/filter.py` removes Indian-language/regional films and Indian/Pakistani creators, documentaries, music, trailers/tutorials/reviews/news/tool promos and real-world footage, keeping AI movies and videos. It writes the same JSON shape with an updated `count` and prints a drop report.
- `scraper/merge.py` combines sources, dedupes by `platform:videoId` and sets `sources`/`generatedAt`/`count`.
- `scraper/validate.py` rejects missing required fields, invalid platforms (YouTube, Vimeo, CLIFF, JY987), missing HTTPS embed/source URLs, duplicate provider+video IDs, fewer than 500 films, a `count`/films mismatch, or a film-count drop over 40% vs the previous published catalog.
- Successful runs force-push a single-commit `catalog` branch; GitHub Pages serves it at `https://seyhakk.github.io/nova-flix/catalog.json`.
- Latest snapshot: 15,928 AI movies/videos (13,510 YouTube, 630 Vimeo, 28 CLIFF episodes: 5 BL works plus all non-BL CLIFF works, 1,760 completed JY987 episodes from 40 works), 0 missing creators, 0 missing thumbnails, filtered from 20,546 AI Film Flix raw entries plus CLIFF's free catalog and JY987 completed catalog.

Android app (`CatalogRepository`):

- Never scrapes the site. Downloads only the published JSON feed with `If-None-Match` / `If-Modified-Since`.
- Refreshes automatically on launch only if the cache is missing or older than 24 hours; manual refresh in Profile.
- Caches the feed in `files/catalog_cache.json` and reads/parses off the main thread.
- Playback never proxies or downloads media; the WebView loads the official YouTube/Vimeo embed or CLIFF watch page.

## Sources used

Only public catalog HTML routes linked from the site navigation. No hidden endpoints, login bypass, anti-bot circumvention or provider restriction bypass.

- AI Film Flix: `/features`, `/new`, `/shorts`, `/series`.
- CLIFF: public `/api/catalog?locale=en` pagination and `/api/works/<slug>?locale=en`; free, non-adult episodes only.
- JY987: public `/category/<slug>.html?state=completed&sort=popular` pages and `/<category>Detail/<id>.html` detail pages; completed works only. Default top 5 completed works per category (excluding `cabian`), all episodes.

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
- Khmer dub audio/subtitles are generated server-side from a supplied transcript and published under `khmer/` on the `catalog` branch. For CLIFF episodes the workflow can fetch the episode's public English/Korean WebVTT via `dub_pipeline/cliff_subtitle.py`. JY987 exposes no separate subtitle tracks (its vertical video has hardcoded Chinese subtitles); its AES-128 HLS audio can be decrypted to MPEG-TS and transcribed via OpenRouter `POST /api/v1/audio/transcriptions` (free `fish-audio/transcribe-2-pro:free`, 25 MB multipart cap) before translation/TTS. The OpenRouter key exists only as the GitHub Actions secret `OPENROUTER_API_KEY`; it is never placed in the APK, repository files or generated manifests. Do not publish dub audio for a video unless the rights holder permits derivative audio; remove the corresponding `khmer/` files and index entry on a takedown request.
- YouTube and Vimeo entries with `khmer.audioUrl` play through the local `player.html` wrapper; CLIFF entries load the official watch page and inject `cliff_bridge.js` to mute its `<video>`. In both cases the Khmer track is synced natively with an Original audio toggle.

## Known limits

- Embeddability and regional availability are decided by YouTube/Vimeo/CLIFF. CLIFF watch-page player internals are an external contract; if CLIFF changes the `.cliff-player` video markup, update `cliff_bridge.js`.
- HTML class names are an external contract; if the site redesigns cards, update `HtmlCatalogParser` and its test fixture.
