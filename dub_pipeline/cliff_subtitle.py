"""Fetch a CLIFF episode's public WebVTT subtitle for the Khmer dub pipeline.

Uses the same public playback endpoint as the official watch page. No login or
API key is required for free episodes.
"""
from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

BASE_URL = "https://watchcliff.com"
USER_AGENT = "NovaFlix/0.3 (Khmer dub pipeline)"
DEFAULT_LANGUAGES = ("en", "ko")


def fetch_playback(video_id: str, *, locale: str = "en", timeout: int = 45) -> dict:
    url = f"{BASE_URL}/api/episodes/{video_id}/playback?locale={locale}"
    headers = {
        "User-Agent": USER_AGENT,
        "Accept": "application/json",
        "Content-Type": "application/json",
        "Origin": BASE_URL,
        "Referer": f"{BASE_URL}/{locale}/watch/{video_id}",
    }
    request = urllib.request.Request(url, data=b"{}", headers=headers, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.loads(response.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        raise RuntimeError(f"CLIFF playback request failed for {video_id}: {exc}") from exc
    data = payload.get("data") if isinstance(payload, dict) else None
    if not isinstance(data, dict):
        raise RuntimeError(f"CLIFF playback response had no data for {video_id}")
    return data


def select_subtitle(subtitles: object, languages: tuple[str, ...] = DEFAULT_LANGUAGES) -> dict | None:
    if not isinstance(subtitles, list):
        return None
    by_language = {
        item.get("language"): item
        for item in subtitles
        if isinstance(item, dict) and isinstance(item.get("language"), str)
    }
    for language in languages:
        item = by_language.get(language)
        if item and (item.get("url") or item.get("signedUrl")):
            return item
    return None


def fetch_subtitle(video_id: str, output: Path, *, language: str | None = None) -> str:
    data = fetch_playback(video_id)
    access = data.get("access") if isinstance(data.get("access"), dict) else {}
    if access.get("state") != "FREE" or access.get("reason"):
        raise RuntimeError(f"CLIFF episode {video_id} is not free ({access})")
    languages = (language,) if language else DEFAULT_LANGUAGES
    selected = select_subtitle(data.get("subtitles"), languages)
    if not selected:
        raise RuntimeError(f"No subtitle found for {video_id} (wanted {', '.join(languages)})")
    path = selected.get("url") or selected.get("signedUrl")
    if not isinstance(path, str):
        raise RuntimeError(f"Subtitle entry for {video_id} has no URL")
    url = path if path.startswith("https://") else BASE_URL + path
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "*/*"})
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            body = response.read().decode("utf-8-sig")
    except (urllib.error.URLError, TimeoutError) as exc:
        raise RuntimeError(f"Could not download subtitle for {video_id}: {exc}") from exc
    if not body.strip().startswith("WEBVTT"):
        raise RuntimeError(f"CLIFF subtitle for {video_id} is not WebVTT")
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(body, encoding="utf-8")
    print(f"Saved {selected.get('language')} subtitle for {video_id} to {output}")
    return selected.get("language") or ""


def main() -> int:
    parser = argparse.ArgumentParser(description="Download a CLIFF episode WebVTT subtitle.")
    parser.add_argument("--video-id", required=True, help="CLIFF episode UUID")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--language", default=None, help="Preferred subtitle language code")
    args = parser.parse_args()
    try:
        fetch_subtitle(args.video_id, args.output, language=args.language)
    except Exception as exc:  # noqa: BLE001
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
