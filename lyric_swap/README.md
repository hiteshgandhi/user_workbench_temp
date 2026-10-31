# Lyric swap – "Ek Mota Haathi" → "Ek Chhota Baby" (verse 1)

Personal-use project. `pipeline.py` replaces the first verse of
https://youtu.be/i35AUg11hvo with new lyrics, sung in the original singer's
voice over the original music.

## Setup

```bash
pip install yt-dlp demucs librosa soundfile pyrubberband pyworld pyloudnorm \
            openai-whisper transformers indic-transliteration rvc-python
apt-get install -y rubberband-cli ffmpeg
```

Network access required: `youtube.com`, `youtu.be`, `googlevideo.com`, `ytimg.com`,
`dl.fbaipublicfiles.com`, `huggingface.co`, `cdn-lfs.huggingface.co`.

## Run

```bash
python lyric_swap/pipeline.py separate   # -> work/htdemucs_ft/song/{vocals,no_vocals}.wav
python lyric_swap/pipeline.py align      # -> work/verse1_slots.json (check the 5 line timings)
python lyric_swap/pipeline.py sing       # -> work/guide_verse1.wav (new words on the old melody)
# train the singer voice model on the vocal stem, save as work/singer_rvc.pth
python lyric_swap/pipeline.py mix        # -> work/ek_chhota_baby_verse1.{wav,mp3}
```

Spoken vs sung: sung. Each new line is stretched into the original line's time
slot and pitched onto the original vocal melody, then converted to the singer's
timbre. The final "Ruk ja ruk ja ruk jaaaaa" holds over the original sustained note.
