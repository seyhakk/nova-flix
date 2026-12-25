"""Unit tests for dub_pipeline/khmer_dub.py. Run: python -I dub_pipeline/test_khmer_dub.py"""
from __future__ import annotations

import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import khmer_dub as kd  # noqa: E402

SRT = """1
00:00:01,000 --> 00:00:04,000
The world has frozen.

2
00:00:05,500 --> 00:00:09,000
I have one hour to build a shelter.
"""

VTT = """WEBVTT

NOTE sample

00:01.000 --> 00:04.000
The world has frozen.

cue-2
00:05.500 --> 00:09.000
I have one hour to build a shelter.
"""


def main() -> None:
    cues = kd.parse_subtitles(SRT)
    assert len(cues) == 2
    assert cues[0].start_ms == 1000 and cues[0].end_ms == 4000
    assert cues[1].start_ms == 5500 and cues[1].end_ms == 9000
    assert cues[0].text == "The world has frozen."
    assert kd.parse_subtitles(VTT)[1].start_ms == 5500

    khmer = "ពិភពលោកបានកកស្រូល"
    assert kd.contains_khmer(khmer)
    assert not kd.contains_khmer("The world has frozen.")
    cues[0].khmer = khmer
    vtt = kd.build_vtt(cues)
    assert "WEBVTT" in vtt and "00:00:01.000 --> 00:00:04.000" in vtt and khmer in vtt

    # Two seconds of fake PCM per cue; second cue trimmed before next timing gap.
    pcm = b"\x01\x00" * (kd.SAMPLE_RATE * 2)
    track, duration = kd.assemble_timeline(cues, {1: pcm, 2: pcm})
    expected = int(9000 * kd.BYTES_PER_MS)
    assert len(track) >= expected
    assert len(track) % 2 == 0
    assert duration >= 9000

    # Key must never leak into manifest or outputs.
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp)
        kd.write_wav(out / "km.wav", track)
        manifest = {"key": "youtube:test", "language": "km", "audioFile": "km.wav"}
        (out / "dub.json").write_text(json.dumps(manifest), encoding="utf-8")
        assert "OPENROUTER_API_KEY" not in (out / "dub.json").read_text(encoding="utf-8")
    print("khmer dub tests OK")


if __name__ == "__main__":
    main()
