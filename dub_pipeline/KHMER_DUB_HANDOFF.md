# Khmer Dub Pipeline — Handoff Guide

This folder turns a JY987 episode into a Khmer-dubbed preview video that keeps the
original music/SFX bed. It was built and tested against
`jy987:402272694071-ep01` (108 s vertical 720x1280 clip, burned-in Chinese subtitles).

## How the pipeline works

1. **Resolve the embed** — `jy987_realtime_test.py` fetches the JY987 embed page,
   finds the iframe `url` parameter (ABPlayer `smart.m3u8`), downloads the AES-128
   key and TS segments, and writes a local `hls/local.m3u8` the playlist can play
   offline (`ffmpeg -allowed_extensions ALL -protocol_whitelist file,crypto,data`).
2. **Get Chinese dialogue** — two modes selected with `--cues-from`:
   - `ocr` (recommended): `ocr_subtitles.py` reads the burned-in white subtitles.
     A narrow band at the bottom of the frame is sampled at 10 fps for on/off
     intervals, then at 4 fps to split text changes. Each stable run is OCR'd
     (RapidOCR) at 2.0x scale on two frames with a 2-frame majority vote and
     fallback scales on ties. Boxes are ordered top-to-bottom / left-to-right,
     overlapping duplicate boxes are deduped, tiny boxes are dropped, and a hyphen
     between CJK glyphs is normalised to `一`. Runs are then merged into spoken
     cues (`merge_sentences`): fragments are joined on short gaps, prefix lines
     are replaced by the full line (`有种` → `有种你再跑个试试`), a lone connector
     joins the next cue (`如果` + `我们把他给杀了`), and standalone interjections
     (`站住`, `哎呀`, `哼`, `啥`, `罢了`, `大哥`…) stay separate.
   - `stt`: the older OpenRouter Inworld realtime STT path (kept for comparison;
     it drops segments and mis-hears dialogue, which is why OCR is the default).
3. **Translate to Khmer** — `khmer_dub.translate_text()` calls OpenRouter
   chat completions. Default model `deepseek/deepseek-chat-v3.1`; fallbacks
   `qwen/qwen3-235b-a22b-2507`, `meta-llama/llama-3.3-70b-instruct`. The system
   prompt asks for short colloquial spoken Khmer and carries a short-drama
   glossary (穿越, 太子, 太监, 女帝, 县令, 劫匪, 要杀要剐, 滚, 快看, 罢了…).
   Zero-width characters are stripped from model output.
4. **Synthesize Khmer speech** — Microsoft Edge TTS through `edge-tts` (voice
   `km-KH-SreymomNeural` female by default; male voice `km-KH-PisethNeural`).
   Per-cue mp3 is cached by `sha1(voice|rate|text)` in `tts_cache/`, retried up to
   6 times with backoff on transient websocket errors, and re-synthesized at a
   faster rate only when it would overrun the next cue (max +80%).
5. **Build dialogue track** — `assemble_timeline()` lays cue PCM on a 44.1 kHz mono
   timeline at the original subtitle times, trimming spill before the next cue.
6. **Preserve music/SFX** — `separate_backing()` runs Demucs `htdemucs` (two-stem:
   `vocals.wav`, `no_vocals.wav`) on the extracted stereo original. `htdemucs_ft`
   was tested and gave no measurable bleed improvement on this clip (vocals RMS
   identical, bed within ~1 dB), so `htdemucs` is the default.
7. **Mix + mux** — `mix_dubbed_track()` mixes the full-length `no_vocals.wav` bed
   with the padded Khmer track; the bed is sidechain-ducked by the Khmer dialogue
   (`sidechaincompress` threshold 0.025, ratio 8, attack 15 ms, release 280 ms),
   then `amix normalize=0 duration=first` and `alimiter=limit=0.9`. No `compand`
   (an earlier `compand` cut the bed by ~12 dB and was removed).
   `mux_video_with_audio()` copies video and encodes AAC 192k to the mp4.

## Current status (2026-12-26)

Local run completed successfully in `.tmp_jy_test/final2/` (untracked):
- `jy987_402272694071-ep01_khmer_mix.mp4` — 108.0 s, 720x1280, stereo 44.1 kHz AAC 192k
- `final_mix.wav`, `km.wav`, `original.wav`, `separated/htdemucs/original/{vocals,no_vocals}.wav`
- 36 OCR-derived Khmer cues covering 6.75 s – 105.75 s (Chinese lines transcribed
  from burned-in subtitles, translated, TTS at 6.75 s onward)
- mix peak ~0.9, dialogue ~-19 dBFS, bed ~-20 dBFS intro / full length 108.07 s

Known remaining weak points:
- DeepSeek Khmer translations are understandable but some lines are loose/awkward
  (e.g. `到我这可好`, `这样的越`, `罢了`). Glossary improved `滚`, `快看`, `大哥`,
  `恐怕`; more per-line review or a stronger Khmer translator would help.
- Demucs `no_vocals.wav` still carries some residual Chinese vocal bleed where the
  original mix is dense; sidechain ducking masks most of it but not all.
- OCR geometry constants (`BAND_TOP/HEIGHT/LEFT/WIDTH`) are tuned for 720x1280
  vertical frames; other aspect ratios need re-tuning.
- OCR takes ~5–10 min for a 108 s clip on 4 CPU cores (RapidOCR ONNX, 2 frames per
  stable run). GitHub Actions `ubuntu-latest` with 4 cores should fit in the
  60-minute job timeout, but this has not yet been run in Actions after the OCR rewrite.

## Setup on a new PC (Windows, PowerShell)

Prerequisites: Python 3.12, Git, (optional) ffmpeg — if absent, `imageio-ffmpeg`
provides a bundled binary automatically.

```powershell
git clone https://github.com/seyhakk/nova-flix.git
cd nova-flix
py -3.12 -m venv .tmp_jy_test\venv312
.tmp_jy_test\venv312\Scripts\python.exe -m pip install --upgrade pip
.tmp_jy_test\venv312\Scripts\python.exe -m pip install numpy opencv-python-headless rapidocr-onnxruntime edge-tts imageio-ffmpeg websockets
.tmp_jy_test\venv312\Scripts\python.exe -m pip install torch --index-url https://download.pytorch.org/whl/cpu
.tmp_jy_test\venv312\Scripts\python.exe -m pip install demucs
```

Secrets — **never** write keys into repo files, APK, workflows or logs:

```powershell
# current PowerShell session only
$env:OPENROUTER_API_KEY = "<your-key>"   # or set a persistent user env var
```

On GitHub: repository → Settings → Secrets and variables → Actions → new secret
`OPENROUTER_API_KEY`. The workflow reads it via `secrets.OPENROUTER_API_KEY`.

## Run locally

Full pipeline (OCR subtitles → translate → Edge TTS → Demucs → mix → mux):

```powershell
$env:OPENROUTER_API_KEY = "<your-key>"
$env:PYTHONUTF8 = "1"
.tmp_jy_test\venv312\Scripts\python.exe -I dub_pipeline\jy987_realtime_test.py `
  --embed-url "https://jy987.com/guzhuangxianxia/402272694071.html/embed?episode=%E7%AC%AC-1-%E9%9B%86" `
  --video-id 402272694071-ep01 `
  --out-dir .tmp_jy_test\final2 `
  --cues-from ocr `
  --tts-provider edge `
  --voice-id km-KH-SreymomNeural `
  --separate `
  --demucs-model htdemucs
```

Notes:
- `--ocr-cues-file .tmp_jy_test\ocr7\ocr_cues.json` reuses previously generated
  cues and skips the OCR step.
- `--max-cues N` limits translation/TTS for quick tests (`0` = all via workflow).
- `--prepare-only` stops after downloading HLS and extracting `audio16k.wav`.
- `python -I` ignores `PYTHONUTF8` on Windows; `check_*` helper scripts call
  `sys.stdout.reconfigure(encoding="utf-8")` so Khmer/Chinese print safely.
- Output folder contains `dub.json` (cue timings + Khmer text + TTS rates),
  `km.vtt`, `source_zh.vtt`, `ocr_cues.json`, `ocr_runs.json`, `km.wav`,
  `final_mix.wav`, `<catalog_id>_khmer_mix.mp4`.

OCR only:

```powershell
.tmp_jy_test\venv312\Scripts\python.exe -I dub_pipeline\ocr_subtitles.py `
  --source .tmp_jy_test\final2\jy987_402272694071-ep01_khmer_mix.mp4 `
  --out-dir .tmp_jy_test\ocr7
```

## GitHub Actions

`.github/workflows/test-jy987-dub.yml` is `workflow_dispatch` with inputs
`embed_url`, `video_id`, `max_cues`, `voice_id`, `separate`, `cues_from`
(`ocr` default, `stt` alternative). It installs `rapidocr-onnxruntime` +
`opencv-python-headless` (+ apt `libgl1 libglib2.0-0`), torch CPU, demucs,
edge-tts, and uploads folder `out_jy` as artifact `jy987-dub-test`.

## File map

| File | Role |
|---|---|
| `jy987_realtime_test.py` | main CLI: HLS resolve, audio extract, OCR/STT cues, translate, Edge TTS, Demucs, mix, mux, `dub.json` |
| `ocr_subtitles.py` | burned-in subtitle OCR: band detection, stable runs, box ordering/dedupe, merge_sentences |
| `khmer_dub.py` | `translate_text` (OpenRouter, glossary), Edge-TTS-independent helpers, timeline assembly, WAV/VTT writers |
| `apply_khmer.py`, `publish_dub.py` | apply translated cues / publish a dubbed episode into catalog (existing utilities) |
| `test_khmer_dub.py`, `test_cliff_subtitle.py` | unit tests (`python -I dub_pipeline/test_khmer_dub.py`, etc.) |
| `setup_khmer_dub.ps1` | creates `.tmp_jy_test\venv312` and installs all Python deps on Windows |
| `run_khmer_dub.ps1` | one-command wrapper around `jy987_realtime_test.py` (reads `$env:OPENROUTER_API_KEY`) |
| `KHMER_DUB_HANDOFF.md` | this guide |
| `samples/jy987_402272694071-ep01/` | reference output of the final local run: `dub.json`, `km.vtt`, `source_zh.vtt`, `ocr_cues.json`, `ocr_runs.json` |
| `.github/workflows/test-jy987-dub.yml` | manual GitHub Actions run + artifact upload |

## Local scratch artifacts to copy if needed

Local-only, not in git (`.tmp_jy_test/`, add to `.gitignore`):
- `.tmp_jy_test\ocr7\ocr_runs.json`, `ocr_cues.json`, `ocr7_log.txt` — final OCR output
- `.tmp_jy_test\final2\` — final working mix + video + stems + VTT + `dub.json`
- `.tmp_jy_test\venv312\` — Python venv with all packages (recreate on new PC)
- `.tmp_jy_test\sep_ft\` — htdemucs_ft comparison stems (not used)
- `.tmp_jy_test\test_translate*.py` — translation model comparison scripts
- `.tmp_jy_test\check_final2.py`, `dump_cues.py`, `merge_recheck.py` — verification helpers

## Next steps

1. Re-run the Actions workflow with `cues_from=ocr` and confirm artifact quality.
2. Review/curate Khmer translations per cue (could add a `--khmer-overrides` JSON
   or run a second-pass "polish" prompt with the Chinese + first Khmer draft).
3. Consider deeper vocal bleed removal (e.g. stronger ducking or a vocal-removal
   model) for dense music scenes.
4. For other JY987 clips: check subtitle geometry first, then run with
   `--cues-from ocr --separate`.
