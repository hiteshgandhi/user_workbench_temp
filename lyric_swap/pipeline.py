"""Lyric-swap pipeline for "Ek Mota Haathi" (first verse only).

Stages (each writes into ./work and can be re-run independently):
  1. fetch     - download the song audio from YouTube (yt-dlp)
  2. separate  - split vocals / instrumental with Demucs (htdemucs_ft)
  3. align     - find the first verse and its line/word timings (Whisper, word timestamps)
  4. sing      - build a sung guide of the NEW lyrics that follows the original melody:
                 TTS of each new line -> time-stretched into the original line's slot ->
                 pitch-mapped onto the original vocal's f0 contour (WORLD vocoder)
  5. convert   - convert the guide into the original singer's timbre with an RVC/OpenVoice
                 model trained on the separated vocal stem
  6. mix       - lay the converted verse over the instrumental, keep the rest of the
                 song's instrumental untouched, loudness-match, export mp3 + wav

Network needed: youtube.com, youtu.be, googlevideo.com, ytimg.com (stage 1),
dl.fbaipublicfiles.com (Demucs weights), huggingface.co + cdn-lfs.huggingface.co
(Whisper / TTS / voice-conversion weights).
"""
from __future__ import annotations

import argparse
import json
import subprocess
from pathlib import Path

import numpy as np
import soundfile as sf

URL = "https://youtu.be/i35AUg11hvo"
NEW_VERSE = [
    "Ek chhota baby crawl k chala",
    "Takiye ki deewar se jaa k adha",
    "Deewar ko jab pair se giraya",
    "Mummy ne door se darr k bulaaya",
    "Ruk ja ruk ja ruk jaaaaa",
]
WORK = Path(__file__).resolve().parent / "work"
SR = 44100


def run(cmd: list[str]) -> None:
    print("+", " ".join(cmd))
    subprocess.run(cmd, check=True)


# 1 ----------------------------------------------------------------------------
def fetch() -> Path:
    WORK.mkdir(parents=True, exist_ok=True)
    out = WORK / "song.wav"
    if not out.exists():
        run(["yt-dlp", "-x", "--audio-format", "wav", "-o", str(WORK / "song.%(ext)s"), URL])
    return out


# 2 ----------------------------------------------------------------------------
def separate() -> tuple[Path, Path]:
    song = fetch()
    stem_dir = WORK / "htdemucs_ft" / "song"
    if not (stem_dir / "vocals.wav").exists():
        run(["python", "-m", "demucs", "-n", "htdemucs_ft", "--two-stems", "vocals",
             "-o", str(WORK), str(song)])
    return stem_dir / "vocals.wav", stem_dir / "no_vocals.wav"


# 3 ----------------------------------------------------------------------------
def align() -> list[dict]:
    """Return the first verse as 5 line slots: [{start, end, words:[{start,end}]}]."""
    out = WORK / "verse1_slots.json"
    if out.exists():
        return json.loads(out.read_text())
    import whisper

    vocals, _ = separate()
    model = whisper.load_model("large-v3")
    res = model.transcribe(str(vocals), language="hi", word_timestamps=True)
    segs = [s for s in res["segments"] if s["text"].strip()]
    # The verse = the first len(NEW_VERSE) sung phrases. Whisper segments usually
    # match sung lines; split/merge on gaps if they don't.
    lines = split_into_lines(segs, len(NEW_VERSE))
    out.write_text(json.dumps(lines, indent=2))
    return lines


def split_into_lines(segs: list[dict], n: int) -> list[dict]:
    words = [w for s in segs for w in s.get("words", [])]
    if not words:
        raise RuntimeError("Whisper returned no word timings")
    # cut at the n-1 biggest pauses among the first ~n*8 words
    head = words[: n * 8]
    gaps = sorted(range(1, len(head)), key=lambda i: head[i]["start"] - head[i - 1]["end"],
                  reverse=True)[: n - 1]
    cuts = [0, *sorted(gaps), len(head)]
    return [{"start": head[a]["start"], "end": head[b - 1]["end"],
             "words": [{"start": w["start"], "end": w["end"]} for w in head[a:b]]}
            for a, b in zip(cuts, cuts[1:])]


# 4 ----------------------------------------------------------------------------
def tts_line(text: str, path: Path) -> None:
    """Hindi TTS of one romanised line (MMS-TTS Hindi via transformers)."""
    from transformers import VitsModel, AutoTokenizer
    import torch
    from indic_transliteration import sanscript

    deva = sanscript.transliterate(text.lower(), sanscript.ITRANS, sanscript.DEVANAGARI)
    tok = AutoTokenizer.from_pretrained("facebook/mms-tts-hin")
    model = VitsModel.from_pretrained("facebook/mms-tts-hin")
    with torch.no_grad():
        wav = model(**tok(deva, return_tensors="pt")).waveform[0].numpy()
    sf.write(path, wav, model.config.sampling_rate)


def melody_transfer(speech: np.ndarray, sr: int, ref: np.ndarray) -> np.ndarray:
    """Re-pitch `speech` (already the same length as `ref`) onto ref's f0 contour."""
    import pyworld as pw

    x = speech.astype(np.float64)
    f0, t = pw.harvest(x, sr)
    sp = pw.cheaptrick(x, f0, t, sr)
    ap = pw.d4c(x, f0, t, sr)
    rf0, _ = pw.harvest(ref.astype(np.float64), sr, frame_period=5.0)
    rf0 = np.interp(np.linspace(0, 1, len(f0)), np.linspace(0, 1, len(rf0)), rf0)
    voiced = (f0 > 0) & (rf0 > 0)
    new_f0 = np.where(voiced, rf0, 0.0)
    return pw.synthesize(new_f0, sp, ap, sr).astype(np.float32)


def sing() -> Path:
    import librosa
    import pyrubberband as prb

    vocals, _ = separate()
    ref, _ = librosa.load(vocals, sr=SR, mono=True)
    slots = align()
    guide = np.zeros_like(ref)
    for i, (text, slot) in enumerate(zip(NEW_VERSE, slots)):
        p = WORK / f"tts_{i}.wav"
        tts_line(text, p)
        y, _ = librosa.load(p, sr=SR, mono=True)
        y, _ = librosa.effects.trim(y, top_db=35)
        a, b = int(slot["start"] * SR), int(slot["end"] * SR)
        # last line: stretch the held "jaaaaa" to fill the original sustained note
        y = prb.time_stretch(y, SR, len(y) / (b - a))[: b - a]
        y = np.pad(y, (0, (b - a) - len(y)))
        guide[a:b] = melody_transfer(y, SR, ref[a:b])[: b - a]
    out = WORK / "guide_verse1.wav"
    sf.write(out, guide, SR)
    return out


# 5 ----------------------------------------------------------------------------
def convert() -> Path:
    """Timbre-convert the guide into the original singer's voice.

    Uses RVC (rvc-python) with a model trained on the separated vocal stem
    (minus verse 1 so the model never learns the old words). Training ~10 min on CPU
    for a small epoch count; quality improves with a GPU and more epochs.
    """
    out = WORK / "converted_verse1.wav"
    guide = sing()
    model_path = WORK / "singer_rvc.pth"
    if not model_path.exists():
        raise SystemExit(
            f"Train an RVC model on {WORK/'htdemucs_ft/song/vocals.wav'} and save it to "
            f"{model_path} (see README.md), then re-run `convert`.")
    run(["python", "-m", "rvc_python", "cli", "-i", str(guide), "-o", str(out),
         "-mp", str(model_path), "-pi", "0", "-me", "rmvpe"])
    return out


# 6 ----------------------------------------------------------------------------
def mix() -> Path:
    import librosa
    import pyloudnorm as pyln

    vocals, inst = separate()
    conv = convert()
    inst_y, _ = librosa.load(inst, sr=SR, mono=False)
    v, _ = librosa.load(conv, sr=SR, mono=True)
    orig_v, _ = librosa.load(vocals, sr=SR, mono=True)
    slots = align()
    a, b = int(slots[0]["start"] * SR), int(slots[-1]["end"] * SR)
    meter = pyln.Meter(SR)
    v[a:b] = pyln.normalize.loudness(v[a:b], meter.integrated_loudness(v[a:b]),
                                     meter.integrated_loudness(orig_v[a:b]))
    end = min(inst_y.shape[-1], b + int(3 * SR))  # verse + 3 s tail of music
    mixdown = inst_y[..., :end] + v[None, :end]
    mixdown /= max(1.0, np.abs(mixdown).max() / 0.98)
    out = WORK / "ek_chhota_baby_verse1.wav"
    sf.write(out, mixdown.T, SR)
    run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(out), "-b:a", "256k",
         str(out.with_suffix(".mp3"))])
    return out


if __name__ == "__main__":
    stages = {"fetch": fetch, "separate": separate, "align": align, "sing": sing,
              "convert": convert, "mix": mix}
    ap = argparse.ArgumentParser()
    ap.add_argument("stage", choices=stages, nargs="?", default="mix")
    print(stages[ap.parse_args().stage]())
