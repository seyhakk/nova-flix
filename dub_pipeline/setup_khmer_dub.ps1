# Sets up a local Python 3.12 environment for the Khmer dub pipeline.
# Run from the repo root:  powershell -ExecutionPolicy Bypass -File dub_pipeline\setup_khmer_dub.ps1
# The OpenRouter key is read from $env:OPENROUTER_API_KEY at run time and is never written to disk.

$ErrorActionPreference = "Stop"
$Venv = ".tmp_jy_test\venv312"
$Python = Join-Path $Venv "Scripts\python.exe"

if (-not (Test-Path $Python)) {
    New-Item -ItemType Directory -Force (Split-Path $Venv) | Out-Null
    py -3.12 -m venv $Venv
}

& $Python -m pip install --upgrade pip
& $Python -m pip install numpy opencv-python-headless rapidocr-onnxruntime edge-tts imageio-ffmpeg websockets
& $Python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
& $Python -m pip install demucs

& $Python -I -c "import imageio_ffmpeg, subprocess; ff=imageio_ffmpeg.get_ffmpeg_exe(); print('ffmpeg:', ff); subprocess.run([ff,'-version'], check=True, stdout=subprocess.DEVNULL)"

if (-not $env:OPENROUTER_API_KEY) {
    Write-Host "Set your key in this shell before running:  `$env:OPENROUTER_API_KEY = '<key>'"
}
Write-Host "Setup complete: $Python"
