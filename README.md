<div align="center">

<img src="assets/logo.svg" alt="Repi" width="420">

### Loop English aloud, sentence by sentence — until it clicks.

A local-first listening trainer. Paste any English text, and Repi reads it back with a neural TTS model, on repeat, with a word-by-word karaoke view, an offline dictionary and instant translation.

[![Go](https://img.shields.io/badge/Go-1.27-00ADD8?style=flat-square&logo=go&logoColor=white)](https://go.dev)
[![Platform](https://img.shields.io/badge/platform-Linux%20%7C%20macOS%20%7C%20Windows-FCC624?style=flat-square)](#installation)
[![TTS](https://img.shields.io/badge/TTS-Kokoro--82M-4a9a68?style=flat-square)](https://huggingface.co/hexgrad/Kokoro-82M)
[![Offline](https://img.shields.io/badge/works-offline-success?style=flat-square)](#why-repi)
[![Built with MyGo](https://img.shields.io/badge/built%20with-MyGo-8A2BE2?style=flat-square)](https://github.com/egoist/mygo)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen?style=flat-square)](https://github.com/with5/repi/pulls)
[![Stars](https://img.shields.io/github/stars/with5/repi?style=flat-square&logo=github)](https://github.com/with5/repi/stargazers)

**English** · [简体中文](README.zh-CN.md)

</div>

---

## Why Repi

Listening skill comes from hearing the same material many times, not from hearing a lot of different material once. Repi turns any text into a tireless, patient reader that you can leave running in the background.

- 🔁 **Loop modes** — whole-article loop, or repeat each sentence *N* times before moving on.
- 🗣️ **Natural voices** — 27 Kokoro-82M voices (US/UK, male/female), generated locally on GPU or CPU. [piper-tts](https://github.com/rhasspy/piper) is supported as a lightweight fallback.
- 🀄 **Chinese too** — paste Chinese text and Repi reads it with Kokoro's 8 Mandarin voices; the big screen highlights it character by character. English and Chinese materials each remember their own voice.
- 🎙️ **Your own voice** — record about 10 seconds (or import a clip) and Repi reads in that voice, cloned locally with [Chatterbox](https://github.com/resemble-ai/chatterbox).
- 🎤 **Karaoke big screen** — large type, the word being spoken is highlighted, unread words are dimmed.
- 📖 **Click any word to look it up** — playback pauses, a card shows IPA, Chinese definitions, exam tags (CET-4, IELTS…) and word forms. Inflections like `went` / `running` resolve to their lemma. Powered by an offline [ECDICT](https://github.com/skywind3000/ECDICT) index.
- ⭐ **Word book** — save a looked-up word with the sentence you met it in, then review it with spaced repetition (SM-2): Repi reads that sentence aloud and you grade how well you remembered.
- 🌐 **Inline translation** — toggle a Chinese line under the current sentence; each sentence is translated once and cached.
- 🙈 **Hide text** — listen only, no peeking.
- ⚡ **Fast and light** — a single native binary written in Go, no Electron, no webview. The model is loaded once and kept resident.
- 🎨 **Follows your theme** — live-syncs with the current [Omarchy](https://omarchy.org) theme; falls back to a dark default elsewhere.
- 🔒 **Local-first** — audio, materials and progress all stay on your machine.

## Installation

### Requirements

- Linux (primary), macOS and Windows (experimental: cross-compiled, not yet tested on real hardware). Prebuilt binaries are attached to each [release](https://github.com/with5/repi/releases); on Windows the Kokoro venv lives under `%LOCALAPPDATA%\repi\kokoro`, on macOS under `~/Library/Application Support/repi/kokoro`.
- [Go](https://go.dev/dl/) 1.27+
- At least one TTS backend (see below)

### 1. Set up a TTS backend

**Kokoro-82M** (default; great quality, fast on GPU and CPU). Start Repi and click **一键安装** (Install) on the *Install Kokoro* card — it is on the main screen when no voice is installed, and at the top of the **Voices** panel. Repi downloads uv, Python 3.12, PyTorch, kokoro and the model (about 700 MB, about 3.5 GB with the optional NVIDIA GPU build) into its own data folder; nothing system-wide is touched. Tick **使用国内镜像** to use mirrors in China (Tsinghua PyPI, Aliyun PyTorch, NJU Python, ModelScope). Intel Macs are not supported, as PyTorch no longer ships for them.

<details><summary>Manual install</summary>

```sh
mkdir -p ~/.local/share/repi/kokoro && cd ~/.local/share/repi/kokoro
uv venv --python 3.12 venv
VIRTUAL_ENV=$PWD/venv uv pip install -U kokoro "misaki[zh]" soundfile pip
venv/bin/python -m spacy download en_core_web_sm
```

</details>

**Chinese** comes with a new Kokoro install. A Kokoro installed by an older Repi shows an **安装中文朗读** (Install Chinese reading) card in the **Voices** panel, and on any Chinese material: it adds misaki's Chinese G2P (jieba, pypinyin) and the 8 Mandarin voices to the existing environment, about 30 MB, without touching English. A material is Chinese when it has at least as many Chinese characters as English words; it then splits at 。！？, is read by the Chinese voice you chose, and English words inside it are phonemized as English (Kokoro's Mandarin voices still give them an accent). Dictionary lookup works on the English words only, and the translation switch is hidden.

**Voice cloning** (optional, needs Kokoro first). In the **Voices** panel, click **安装声音克隆** (Install voice cloning) on the card below Kokoro's. It installs [Chatterbox](https://github.com/resemble-ai/chatterbox) (MIT) next to Kokoro and reuses Kokoro's uv, Python and PyTorch build, so it downloads about 3.5 GB (mostly the model) and takes up to about 9 GB of disk. Then record 8–15 seconds of English in a quiet room, or import an audio file (WAV, FLAC, MP3, OGG). The new voice is starred and auditioned at once. An NVIDIA GPU is strongly recommended: Chatterbox needs about 4 GB of VRAM, and on CPU a sentence can take ten seconds or more. Recording uses PortAudio, which the Windows and macOS wheels bundle; on Linux install it from your distribution (`portaudio`). Generated audio carries Chatterbox's inaudible watermark. Only clone your own voice, or one you have permission to use.

**piper-tts** (optional, CPU-friendly): install `piper-tts` and put English voices in `/usr/share/piper-voices`.

### 2. Build and install Repi

```sh
git clone https://github.com/with5/repi.git
cd repi
./bin/install          # installs to ~/.local, no sudo needed
```

This builds a stripped release binary to `~/.local/bin/repi` and adds a launcher entry and icon. Set `PREFIX=/some/path` to install elsewhere.

Just want to try Repi?

```sh
go build -o repi . && ./repi
```

## Usage

1. **新增** (Add) opens a menu: **导入** (Import) reads a `.txt` / `.md`; **URL** fetches an article from a link and fills in its title and body for you to review; **粘贴** (Paste) opens the editor, pre-filled from your clipboard. Pages that need JavaScript or a login cannot be fetched, so paste those instead.
2. **Save & open** — reading starts immediately. Click any sentence to start from there.
3. Press **F** for the big screen, then click a word to look it up.

| Key | Action |
| --- | --- |
| `Space` | Play / pause |
| `←` `→` | Previous / next sentence |
| `F` | Big-screen (karaoke) mode |
| `T` | Toggle translation (big screen) |
| `Esc` | Close the dictionary card |
| `?` | Show all shortcuts |
| `Q` | Quit |

The **Voices** panel lets you audition every voice (with your own sample sentence) and star favorites; the voice dropdown in the reader shows only starred voices.

### Offline dictionary

On first lookup, click **Download dictionary** on the card (66 MB download, 28 MB indexed). After that, no network is needed.

### Word book

Click **加入生词本** (Add to word book) on a word card. An inflection is saved by its base form (`went` → `go`), together with the sentence you clicked it in. The **生词** (Words) button in the sidebar shows how many words are due today. In a review, Repi reads the sentence aloud in your English voice; press `Space` to see the meaning, then `1`–`4` (forgot / hard / good / easy) to decide when it comes back; `R` plays the sentence again. A forgotten word comes back later in the same session. Words are stored in `materials.json`.

### Listening on the phone

Open a material and click **导出到手机** (Export to phone). Repi synthesizes any sentences it has not yet, and saves a `.repi` file: the audio of every sentence (Opus when `ffmpeg` is installed, about a tenth the size of WAV), the word timings of the big screen and any translations already fetched (all of them when translation is on). Send the file to your phone however you like and open it with the Repi Android app in [`android/`](android). It plays in the background and from the lock screen, with headset buttons, whole-text loop, per-sentence repeat, a sentence-range loop and the word-by-word highlight, and needs no network.

Tap an English word in the sentence being read to look it up (in a Chinese text, only the English words). The dictionary is the same ECDICT index as the desktop: while the phone is connected it downloads the index the computer already built (about 28MB) from `repi serve`; otherwise it downloads the word list and builds the index itself. After that one download, lookup works offline. A word can be saved to the word book. **生词** (Words) on the library shows how many are due today. Review uses the same four grades as the desktop (forgot, hard, good, easy), counted in whole days, and a forgotten word returns at the end of that session. When the sentence is in a pack on the phone, review plays that recording; otherwise the card is text only.

A sleep timer of 15, 30 or 60 minutes pauses at the end of the sentence that is on when the time runs out, including on the lock screen. The sentence-range loop is not saved: opening another material, or seeking outside the range, clears it.

**统计** (Stats) counts only time that was actually heard. Seeking, replaying and jumping do not add it twice. You can set a daily goal and see the last 7 days and the time per material.

```sh
cd android && ./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

It needs JDK 21 and the Android SDK (platform 37.2); set `sdk.dir` in `android/local.properties` or `ANDROID_HOME`.

### Synthesizing for the phone over the network

A computer with a GPU can do the synthesis for the phone (or any other client):

```sh
repi serve            # listens on :7849; --addr to change, --new-token to replace the token
```

It prints this computer's addresses and a token (saved in `server-token` next to `materials.json`). In the Android app tap **电脑合成** (Synthesize on computer), enter the address and token, then paste English or Chinese text, pick one of the computer's voices (tap ▶ to audition it) and tap the button; the computer makes a pack and the phone imports it, and the text is saved in the computer's library so the desktop app shows it too. All voices are offered, cloned ones included, and the audio cache is shared with the desktop app. The phone and the computer must be on the same network, and the port must be open in the firewall (`sudo ufw allow 7849/tcp`); over USB, `adb reverse tcp:7849 tcp:7849` and the address `127.0.0.1:7849` work too. The HTTP API is described in [`internal/server/server.go`](internal/server/server.go). It is plain HTTP with a token, meant for your own network: do not expose it to the internet as it is.

The same screen also syncs the desktop's library: the **电脑上的材料** (Materials on the computer) tab lists every material with whether the phone has it, has it up to date, or has an older text. **同步全部** (Sync all) brings over every missing or changed one, read in the voice and speed the desktop app uses, so sentences already synthesized on the desktop are not made again. An updated material replaces the phone's old copy and keeps where you were. Packs made this way carry `"source"` in their manifest (see [`internal/pack/pack.go`](internal/pack/pack.go)).

**同步学习记录** (Sync study) merges positions, words and listening time with the computer, on the same tokened server, and only when you tap it. For one material, the side that opened it later wins; the material that is loaded keeps its place until the next time it is opened. Words merge by headword, and the later review wins. A deleted word stays deleted unless the other side added or reviewed it after the deletion. Listening time is an absolute total per device, so sending the same report again does not double-count it, and the phone does not replace its own totals with the computer's sum. Tags come down from the computer. Pins stay on the phone. A pack imported without `source` does not send its position back.

The library searches titles (every word of the query must appear), keeps pinned materials first, and filters by the tags synced from the computer.

**资讯** (News) in the app lists the latest posts of OpenAI, Anthropic, Google AI, Google DeepMind, Google Research and Hugging Face, newest first; filter by source, pull down to refresh, tap a post to read it, and **让电脑读，加入材料** (Have the computer read it) turns it into a material in your English voice. The computer fetches the feeds (Anthropic has none, so its news page is read) and extracts the articles, so the phone needs no access to those sites. The sources are listed in [`internal/feed/feed.go`](internal/feed/feed.go).

### Where data lives

| What | Path |
| --- | --- |
| Sentence audio cache | `~/.cache/repi/audio` |
| Translation cache | `~/.cache/repi/translate` |
| Materials & progress | `~/.local/share/repi/materials.json` |
| Dictionary | `~/.local/share/repi/dict/` |
| Kokoro environment | `~/.local/share/repi/kokoro/` |
| Voice-cloning environment | `~/.local/share/repi/clone/` |
| Your voice recordings | `~/.local/share/repi/voices/` |

## How it works

Text is split into sentences (aware of `Mr.`, `e.g.`, decimals and quotes). Each sentence is synthesized once into a WAV, cached by `hash(voice + speed + text)`, and played back by a small state machine that handles loops, repeats and seeking. Already-synthesized sentences start playing while the rest are still being generated. Translations use the free MyMemory API (no key required).

```
main.go           app entry
internal/
  text/           sentence splitting
  tts/            Kokoro / Chatterbox / piper backends + cache
  player/         playback state machine + audio output
  align/          word-level timing estimation
  dict/           offline ECDICT lookup
  translate/      sentence translation + cache
  store/          materials library
```

## Development

```sh
go test ./...
cd android && ./gradlew testDebugUnitTest
```

Design notes live in [`docs/superpowers/specs`](docs/superpowers/specs).

## Contributing

Issues and pull requests are welcome. If you're planning something big, open an issue first so we can talk it through.

## Acknowledgements

[MyGo](https://github.com/egoist/mygo) · [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) · [Chatterbox](https://github.com/resemble-ai/chatterbox) · [piper](https://github.com/rhasspy/piper) · [ECDICT](https://github.com/skywind3000/ECDICT) · [MyMemory](https://mymemory.translated.net)

## Community & Friends

[LINUX DO - A New Ideal Community](https://linux.do)

## License

No license has been declared yet. Add a `LICENSE` file before accepting outside contributions.
