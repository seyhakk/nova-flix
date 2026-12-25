# Nova Flix • Android preview 0.3.0

Native Kotlin/Jetpack Compose film discovery app, Android 8.0 (API 26) and later. The Nova Flix name and graphic are temporary. Only the provider player uses a WebView.

## Preview scope

- Bottom navigation: Home, Recommend, Discover, Settings.
- Home: dashboard with an auto-advancing slideshow that uses local, account-free recommendations built from saved titles and recent watch history (falling back to random highly rated/popular picks when there is no history yet), a single latest Continue watching card with a History shortcut, activity widgets (Watch time, Saved, History), More like this based on the last watched title, Top picks, Khmer dubbed shelf, and pull-to-refresh for the catalog.
- Recommend: TikTok-style full-screen vertical feed of random picks with a cinematic title overlay, high-quality poster artwork, and Play/Details actions; no provider/source badge is shown. Series episodes are collapsed so one series appears once.
- Discover: Pinterest-style full-screen feed with a `Discover` header and inline circular search pill on the same row, a single horizontally scrolling genre pill row below it, and a two-column uneven staggered masonry grid of rounded video thumbnails with varied aspect ratios and title/channel below each pin. Swiping left/right changes the active genre with smooth pager animation; chips stay synced. Results are shuffled per refresh instead of appearing A–Z, and each genre page supports pull-to-refresh. A bottom filter bar opens a sheet for source, type (All/Movies/Series), sort (Shuffled/Top rated/Most viewed), minimum score and Khmer-dub-only filtering, with an active-filter summary and reset. No provider/source badge is shown; the Save button sits at the bottom-right of each pin. CLIFF and JY987 episodes are collapsed into one series card with an episode-count badge; the episodes are listed on the detail screen. Genre labels are canonicalized: Chinese labels are translated to English and case/translation duplicates are merged.
- Detail: backdrop hero, provider and Khmer badges, series title/episode metadata for CLIFF/JY987, title/channel/score/views, synopsis, local playback progress, Watch/Save actions, series episode list with watched/progress state and Resume shortcut, and “More like this”.
- Saved: local SharedPreferences bookmarks keyed by provider and video ID, including migration of the old title-based entries, shown inside Settings. No video download or offline playback.
- Settings tab (no account/sign-in): Saved videos, Watch history (including completed titles and a clear action), Ads & purchases placeholders for Remove ads/Restore purchase, Appearance (System default/Light/Dark), App language (English; Khmer UI marked coming soon), Default audio (Khmer dub when available/Original), and app version. Catalog refresh lives as pull-to-refresh on Home and Discover. Preferences, history and bookmarks are stored locally on the device.
- Player: video-only full-screen player with a minimal overlay back button and an optional Khmer/Original audio toggle for YouTube/Vimeo dubs. JY987 and CLIFF episodes resolve their signed HLS stream and play natively with Media3 ExoPlayer (CLIFF always plays the original audio; no site chrome or custom WebView controls); they support resume position, local progress/history tracking, playback speed persisted in SharedPreferences, and an Up next prompt for the next episode in the series. The player keeps the screen on while open. YouTube and Vimeo use the local `player.html` IFrame API wrapper with autoplay, inline playback, and provider fullscreen support. Direct YouTube playback hosts its WebView in a plain FrameLayout attached to the activity decor view instead of a Compose AndroidView, with a centered 16:9 container. Vimeo embeds force hidden title/byline/portrait/badge/logo with `controls=1`. WebView fullscreen callbacks, page-load retry and local resume progress for Khmer-dub playback are retained. The app supplies its Android application ID as the HTTPS Referer for direct embeds. See [YouTube embedded player identification](https://developers.google.com/youtube/terms/required-minimum-functionality).

## Scraped catalog pipeline

The app no longer scrapes the site from the device. A GitHub Action refreshes the catalog centrally and publishes a static feed; the APK only downloads that feed.

- `.github/workflows/update-catalog.yml` is currently **manual-only** (`workflow_dispatch`); the automatic 6-hour schedule is disabled. A run scrapes `/features`, `/new`, `/shorts`, and `/series`, runs `scraper/filter.py` to remove Indian-language/regional films, documentaries, music, trailers/tutorials and other non-AI-film entries, runs `scraper/filter_youtube.py` to drop YouTube videos whose oEmbed check reports age/embed restriction or removal, merges with `scraper/merge.py` (which normalizes genre labels — Chinese to English and duplicate variants merged), validates the result, and force-pushes a single-commit `catalog` branch.
- GitHub Pages serves the feed at `https://seyhakk.github.io/nova-flix/catalog.json`.
- `CatalogRepository.kt` fetches the feed with `If-None-Match` / `If-Modified-Since`, caches the JSON in `files/catalog_cache.json`, and revalidates on every app launch so metadata and image URLs stay in sync with the latest published catalog. Pull-to-refresh on Home/Discover re-downloads the catalog; it does not trigger a scrape. On a 304 it just updates the timestamp.
- Parsed catalog feeds are warmed on the IO dispatcher (genre index, home shelves, series episode map, bookmark lookup, recommendation pool). Discover genre buckets and Detail “More like this” rows are computed on `Dispatchers.Default`, avoiding large main-thread scans during first composition and scrolling.
- YouTube artwork uses `maxresdefault.jpg` first and falls back to the catalog thumbnail (`hqdefault.jpg`) on load failure for sharper posters.
- The seed catalog remains as an offline fallback if a fetch fails with no cache.
- It does **not** download video files or extract protected media. Playback uses the official YouTube and Vimeo embeds and the CLIFF watch page.
- `scraper/scrape_cliff.py` reads CLIFF's public catalog (`https://watchcliff.com/api/catalog?locale=en` and `/api/works/<slug>?locale=en`) and adds free, non-adult, non-teaser episodes. Paid, unreleased and adult-verification episodes are skipped, and BL works are capped at 5 (`--max-bl-works`) because most of CLIFF's free catalog is BL. At playback time the app POSTs `{}` to `https://watchcliff.com/api/episodes/<episodeId>/playback?locale=en` and gives the signed Mux HLS URL to Media3 ExoPlayer.
- `scraper/scrape_jy987.py` reads jy987.com category pages with `state=completed` and verifies the detail-page `状态：已完结` before adding a work. Ongoing cards (`更新至...集`) are skipped. By default it takes the top 5 completed works from each non-borderline category (`--max-works-per-category`) and expands every episode; `cabian` is excluded unless passed explicitly.
- JY987 episode playback uses the site's public `/embed?episode=第-N-集` iframe (single-episode works use `/embed` without the query). The Android player resolves the ABPlayer `url` parameter from that embed page and plays the provider's HLS/MP4 stream natively with Media3 ExoPlayer, avoiding Android WebView's black-video compositing issue.
- `HtmlCatalogParser.kt` remains for parser parity/tests only; the release flow does not hit the site from the APK.

Optional server-side scrapers (standard-library Python) produce a full snapshot for inspection or future hosting:

```powershell
python -I scraper\scrape.py --output scraper\catalog.json
python -I scraper\filter.py scraper\catalog.json --output scraper\filtered.json --report
python -I scraper\filter_youtube.py scraper\filtered.json --output scraper\filtered-youtube.json --report
python -I scraper\merge.py scraper\filtered-youtube.json --output merged.json
```

The latest snapshot contains 15,919 AI movies/videos: 13,501 YouTube, 630 Vimeo, 28 CLIFF episode entries (5 BL works plus all non-BL CLIFF works) and 1,760 completed JY987 episodes from 40 works, filtered from 20,546 raw AI Film Flix entries plus CLIFF's free catalog and JY987's completed catalog (9 YouTube entries dropped as age/embed-restricted or unavailable).

Owner permission for AI Film Flix ingestion was confirmed on 2026-12-24. Operational rules are documented in `SCRAPING_PLAN.md`.

## Automated catalog updates (GitHub Actions)

`.github/workflows/update-catalog.yml` is manual-only for now. A manual dispatch runs the scrapers and filters, validates the result with `scraper/validate.py`, then force-pushes a single-commit `catalog` branch containing `catalog.json`. This keeps the published feed at a stable URL without growing repository history:

```text
https://raw.githubusercontent.com/<owner>/<repo>/catalog/catalog.json
```

The repository must be public for that URL to be fetchable without a token (or use GitHub Pages on a plan that supports private Pages). Validation rejects runs with fewer than 500 films, duplicate provider+video IDs, missing required fields, or a film-count drop over 40% versus the previous published catalog, so a broken scrape never replaces the last good feed. No secrets are required; publishing uses the workflow's built-in `GITHUB_TOKEN`.

To trigger a run manually: GitHub → Actions → "Update catalog" → Run workflow, or:

```powershell
gh workflow run update-catalog.yml --repo seyhakk/nova-flix
```

Metadata availability does not guarantee embeddability or availability in a particular region. Provider restrictions are handled by the provider, not the WebView page-load retry.

## Khmer dubs (server-side pipeline)

Provider playback cannot have its audio captured by the APK, so Khmer dubs are generated outside the APK and only audio/subtitle URLs are attached to the catalog entry.

- `.github/workflows/generate-khmer-dub.yml` is manual dispatch. Supply `platform` (`youtube`, `vimeo` or `cliff`), `video_id`, `subtitle_url` (HTTPS SRT/VTT; leave blank for CLIFF) and optional title/language/translation model.
- For `platform=cliff` with no `subtitle_url`, `dub_pipeline/cliff_subtitle.py` calls the public CLIFF playback endpoint for the episode and downloads its English (or Korean) WebVTT subtitle.
- `dub_pipeline/khmer_dub.py` translates cues to Khmer (when `source_lang` is not `km`), synthesizes each cue with OpenRouter free speech models (`fish-audio/s3-pro:free`, then `fish-audio/s2.1-pro-free:free`; omit `voice`), places speech on a 44.1 kHz mono timeline, and writes `km.wav`, `km.vtt` and `dub.json`.
- `heygen/heygen-voice-1-turbo:free` rejects Khmer (`does not support the detected language (km)`) and is not used.
- `meta-llama/llama-3.3-70b-instruct` is the default translation model because free chat models were rate-limited or returned empty/non-Khmer output during testing; free fallbacks are attempted automatically. A Khmer transcript skips translation entirely (`--source-lang km`).
- `dub_pipeline/publish_dub.py` writes `khmer/<platform>-<videoId>.wav`, `.km.vtt`, `.json`, updates `khmer/index.json`, and attaches a `khmer` object to the matching film in `catalog.json`.
- `update-catalog.yml` re-applies `khmer/index.json` after every merge and preserves the `khmer/` directory when force-pushing the single-commit `catalog` branch.

The OpenRouter key must be stored only as the repository Actions secret `OPENROUTER_API_KEY`:

```powershell
# If GitHub CLI is installed and authenticated:
gh secret set OPENROUTER_API_KEY --repo seyhakk/nova-flix
# otherwise: GitHub -> Settings -> Secrets and variables -> Actions -> New repository secret
```

It is read from `OPENROUTER_API_KEY` at runtime and is never written into the APK, repository files, manifests or logs. Set the secret in GitHub before dispatching the workflow. Local test:

```powershell
$env:OPENROUTER_API_KEY = "<your key>" # current shell only
python -I dub_pipeline\khmer_dub.py --input sample.srt --output-dir out --platform youtube --video-id nwfqf2VP7Eo --source-lang en
python -I dub_pipeline\test_khmer_dub.py
```

WAV output is large; for many episodes move `khmer/` to object storage (or transcode to MP3) instead of keeping every file on the `catalog` branch. Do not publish derivative audio for a title unless its rights holder permits it.

JY987 Khmer-dub research: jy987 pages expose no subtitle/VTT/SRT tracks. The episode embed points at ABPlayer, which loads an AES-128 HLS `smart.m3u8`; the segment key and `.ts` segments are publicly reachable and decrypt to standard MPEG-TS (verified: 16-byte key, IV `0x0`, decrypted segment starts with TS sync byte `0x47`). A viable pipeline is: resolve the embed iframe, parse `#EXT-X-KEY`/segments, decrypt with AES-128-CBC and the playlist IV, extract mono audio with ffmpeg, transcribe Chinese via OpenRouter's dedicated `POST /api/v1/audio/transcriptions` endpoint (free multilingual `fish-audio/transcribe-2-pro:free`; multipart cap 25 MB, so chunk segments), then feed the SRT into the existing translation/TTS pipeline. The ABPlayer embed was verified to play the HLS in a desktop browser; the video is vertical 9:16 and already has hardcoded Chinese subtitles, but no separate caption tracks, so ASR is still needed for timing. This is not automated yet; each episode requires an ASR pass before `khmer_dub.py` can run.

## Khmer dub playback (YouTube, Vimeo and CLIFF)

For catalog films that have a `khmer.audioUrl`, the app:

- loads `app/src/main/assets/player.html` through `WebViewAssetLoader` for YouTube/Vimeo, so the provider iframe is controlled by the YouTube IFrame API or Vimeo Player API;
- loads CLIFF's official watch page in the WebView, injects `app/src/main/assets/cliff_clean.js` to hide site navigation/consent, sign-in and page sections while keeping the player and its controls, then injects `app/src/main/assets/cliff_bridge.js` to mute the page `<video>`, expose `setKhmerMode`, and report play/time/duration;
- plays the Khmer track with native `MediaPlayer`, seeking to the provider time on play, pause and drift over 500 ms;
- defaults to **Khmer dub** and offers a **Original audio** switch, with automatic fallback to the original if the Khmer audio fails to load.

Ads, provider-side domain restrictions, paywalls and severe buffering can still interrupt sync; verify on-device with a real YouTube, Vimeo and CLIFF title before release.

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
4. Open a film without a network connection, reconnect and retry. Test external playback and sharing separately. Check a permitted Vimeo sample, a free CLIFF episode and a completed JY987 episode, including the Khmer audio toggle when a dub exists.
