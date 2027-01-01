# Cl0de

An Android app that runs its own OpenCode server on the phone. It unpacks Ubuntu 24.04 in proot (no root), starts `opencode serve` on 127.0.0.1 and gives it a mobile UI. You don't need a computer, but you can also connect to OpenCode running on one.

Android 8+, arm64. Unofficial client, not affiliated with the OpenCode developers.

## What it adds

- **Deep provider.** Chat models (GPT, Claude, Gemini, DeepSeek, Kimi, Grok, Mistral, Sonar) plus Flux Schnell for images, through a local bridge. Chat only, no tools.
- **Offline models.** A catalog of 20 GGUF models (PocketPal selection) served by llama.cpp on the phone, no internet needed once downloaded.
- **Offline dictation.** tinyasr on the phone, Indonesian language pack (about 30 MB) downloaded once, works without a system speech service. The app speaks Indonesian by default.
- **GitHub health check.** The GitHub screen verifies the sign-in inside the environment and can repair the credential helper.
- **Updates** from this repo's GitHub releases, prereleases never offered.

Plus everything the base app does: team of agents, memory, skills, phone tools, GitHub sign-in, remote devices, backup.

## Install

Download the APK from [Releases](../../releases) and install it. Android will ask you to allow installs from this source. The first launch downloads Ubuntu and OpenCode (a few hundred MB) and sets them up.

To connect to a computer instead: Remote devices, Add device, Scan QR code. On the computer run `curl -fsSL https://raw.githubusercontent.com/cnyel9/cl0de/main/tools/connect-qr.sh | sh`.

## Build

Run `native/ears/android.sh` first (Rust and the Android NDK; it builds `libears.so` for arm64 into `app/src/main/jniLibs/`), then `./gradlew :app:assembleRelease` (JDK 21, Android SDK). Without the native step the APK still builds, but on-device dictation falls back to Android's recognizer. Release signing reads `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD` from the environment; without them the debug key is used.

## License and attribution

Cl0de is a fork of [cl0udly](https://github.com/mistqkw/cl0udly-mobile) by mistqkw and contributors, continued under the GNU GPL version 3 or later. See `LICENSE` and `NOTICE.md`, kept as they came from upstream. The name and logo note in `NOTICE.md` is upstream's; this fork uses its own name, Cl0de.

The app includes proot and libtalloc from Termux (GPL-2.0 / LGPL-3.0) and the terminal emulator and view from termux-app v0.118.3 (GPLv3-only repository, Apache-2.0 exception for the Terminal Emulator for Android code; included under GPL version 3, see `NOTICE.md`) and downloads Ubuntu Base 24.04 and OpenCode (MIT) on first launch; those keep their own licenses. Provider icons come from [@lobehub/icons](https://github.com/lobehub/lobe-icons) (MIT); the logos belong to their owners. Fonts: [typ0](https://github.com/mistqkw/typ0), Source Serif 4 and JetBrains Mono, all SIL OFL 1.1. On-device dictation uses tinyasr (Apache-2.0, vendored in `native/ears/vendor/tinyasr`) with Silero VAD (MIT); the offline model catalog follows PocketPal AI (MIT).
