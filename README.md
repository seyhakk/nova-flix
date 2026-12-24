# Nova Flix • Android preview 0.3.0

Native Kotlin/Jetpack Compose film discovery app, Android 8.0 (API 26) and later. The Nova Flix name and graphic are temporary. Only the provider player uses a WebView. The AI Film Flix link opens externally from Profile.

## Preview scope

- Home: featured film, landscape film cards, genre shortcuts and a rotating pick based on the local calendar day.
- Discover: search by title, channel or genre and combine with a genre filter. Saved and Discover use adaptive grids.
- Saved: local SharedPreferences bookmarks keyed by provider and video ID, including migration of the old title-based entries. No video download or offline playback.
- Player: provider controls, WebView fullscreen callbacks, page-load retry, share and external provider link. The app supplies its Android application ID as the HTTPS Referer for direct embeds. See [YouTube embedded player identification](https://developers.google.com/youtube/terms/required-minimum-functionality).

## Scraped catalog pipeline

The app scrapes the public AI Film Flix catalog directly from the four catalog routes `/features`, `/new`, `/shorts`, and `/series`.

- `HtmlCatalogParser.kt` parses each `card` block into native `Film` records: provider video ID, title, creator, genres, description, score, view count, thumbnail, canonical page URL, official source URL and official embed URL.
- `CatalogRepository.kt` fetches the routes over HTTPS (750 ms between routes, up to three attempts per route), deduplicates by provider + video ID, and caches the result as JSON in `files/catalog_cache.json`. A first launch with no cache triggers an automatic refresh; the Profile tab has a "Refresh catalog" button.
- The seed catalog remains as an offline fallback if a scrape fails with no cache.
- It does **not** download video files or extract protected media. Playback uses the official YouTube/Vimeo embeds.

An optional server-side scraper at `scraper/scrape.py` (standard-library Python) produces a full snapshot for inspection or future hosting:

```powershell
python -I scraper\scrape.py --output scraper\catalog.json
```

The latest snapshot contains 20,417 deduplicated films: 19,758 YouTube and 659 Vimeo entries.

Owner permission for this ingestion was confirmed on 2026-12-24. Operational rules are documented in `SCRAPING_PLAN.md`.

## Automated catalog updates (GitHub Actions)

`.github/workflows/update-catalog.yml` runs `scraper/scrape.py` every 6 hours at :17 UTC (and on manual dispatch), validates the result with `scraper/validate.py`, then force-pushes a single-commit `catalog` branch containing `catalog.json`. This keeps the published feed at a stable URL without growing repository history:

```text
https://raw.githubusercontent.com/<owner>/<repo>/catalog/catalog.json
```

The repository must be public for that URL to be fetchable without a token (or use GitHub Pages on a plan that supports private Pages). Validation rejects runs with fewer than 500 films, duplicate provider+video IDs, missing required fields, or a film-count drop over 40% versus the previous published catalog, so a broken scrape never replaces the last good feed. No secrets are required; publishing uses the workflow's built-in `GITHUB_TOKEN`.

To trigger a run manually: GitHub → Actions → "Update catalog" → Run workflow.

Metadata availability does not guarantee embeddability or availability in a particular region. Provider restrictions are handled by the provider, not the WebView page-load retry.

## Build and unit tests

Use JDK 17, Android SDK 36 and the included Gradle wrapper. Review any required SDK terms through Android Studio's SDK Manager. Set `JAVA_HOME` to your JDK 17 installation and configure the SDK in `local.properties` or `ANDROID_HOME`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

Debug APK: `app\build\outputs\apk\debug\app-debug.apk` (application ID `com.aifilmflix.app`, version code 3). The unit tests cover catalog search, filters, bookmark migration and toggling, daily pick rotation, scraped JSON parsing, and HTML card parsing. They do not play videos.

## Device checks before handoff

1. Update over the previous debug build using the same signing key without uninstalling. Check existing bookmarks, add/remove the featured title in different tabs, then relaunch.
2. Select a genre on Home, search, open a result and press Back. Confirm the results and filter are retained.
3. Start playback, use provider fullscreen, rotate, press Back to exit fullscreen, then Back again to leave the player. Confirm audio stops. Test background/foreground transitions.
4. Open a film without a network connection, reconnect and retry. Test external playback and sharing separately. Check a permitted Vimeo sample once available.
