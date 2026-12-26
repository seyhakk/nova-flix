# Runs the full Khmer dub pipeline for one JY987 episode.
# Requires $env:OPENROUTER_API_KEY (never hard-code the key here or in any repo file).
# Example:
#   $env:OPENROUTER_API_KEY = "<key>"
#   powershell -ExecutionPolicy Bypass -File dub_pipeline\run_khmer_dub.ps1 `
#     -OutDir ".tmp_jy_test\final2" -VideoId "402272694071-ep01" -VoiceId "km-KH-SreymomNeural"
param(
    [string]$EmbedUrl = "https://jy987.com/guzhuangxianxia/402272694071.html/embed?episode=%E7%AC%AC-1-%E9%9B%86",
    [string]$VideoId = "402272694071-ep01",
    [string]$OutDir = ".tmp_jy_test\final2",
    [string]$VoiceId = "km-KH-SreymomNeural",
    [ValidateSet("ocr", "stt")][string]$CuesFrom = "ocr",
    [string]$OcrCuesFile = "",
    [int]$MaxCues = 0,
    [string]$DemucsModel = "htdemucs",
    [switch]$NoSeparate
)

$ErrorActionPreference = "Stop"
if (-not $env:OPENROUTER_API_KEY) { throw "OPENROUTER_API_KEY is not set in this shell" }

$Python = ".tmp_jy_test\venv312\Scripts\python.exe"
if (-not (Test-Path $Python)) { throw "Run dub_pipeline\setup_khmer_dub.ps1 first" }

$argsList = @(
    "-I", "dub_pipeline\jy987_realtime_test.py",
    "--embed-url", $EmbedUrl,
    "--video-id", $VideoId,
    "--out-dir", $OutDir,
    "--tts-provider", "edge",
    "--voice-id", $VoiceId,
    "--cues-from", $CuesFrom,
    "--demucs-model", $DemucsModel
)
if ($OcrCuesFile) { $argsList += @("--ocr-cues-file", $OcrCuesFile) }
if ($MaxCues -gt 0) { $argsList += @("--max-cues", "$MaxCues") }
if (-not $NoSeparate) { $argsList += "--separate" }

& $Python @argsList
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "Done: $OutDir"
