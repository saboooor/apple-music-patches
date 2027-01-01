<div align="center">

# Saboor Patches


<details>
  <summary><b>Read this in other languages</b></summary>
  <br>
  <a href="README.md">English</a>&nbsp;&nbsp;•&nbsp;&nbsp;<a href="README.ja.md">日本語</a>
</details>

<br>

<p align="center">
  <a href="https://github.com/saboooor/apple-music-patches/releases/latest"><img src="https://img.shields.io/github/v/release/saboooor/apple-music-patches?style=flat-square&color=blue" alt="GitHub Release"></a>
  <a href="https://github.com/saboooor/apple-music-patches/releases"><img src="https://img.shields.io/github/v/release/saboooor/apple-music-patches?include_prereleases&sort=semver&style=flat-square&label=pre-release&color=orange" alt="GitHub Pre-release"></a>
  <a href="https://github.com/saboooor/apple-music-patches/actions"><img src="https://img.shields.io/github/actions/workflow/status/saboooor/apple-music-patches/release.yml?branch=main&style=flat-square&label=CI" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/saboooor/apple-music-patches?style=flat-square" alt="License"></a>
  <a href="https://morphe.software"><img src="https://img.shields.io/badge/Morphe-compatible-00D26A?style=flat-square" alt="Morphe Compatibility"></a>
  <a href="https://play.google.com/store/apps/details?id=com.apple.android.music"><img src="https://img.shields.io/badge/Apple%20Music-v7.0.0--7.1.0-FA243C?logo=apple-music&logoColor=white&style=flat-square" alt="Apple Music 7.0.0-7.1.0"></a>
  <a href="https://play.google.com/store/apps/details?id=com.twitter.android"><img src="https://img.shields.io/badge/X-v12.19.1-000000?logo=x&logoColor=white&style=flat-square" alt="X (Twitter) 12.19.1-release.0"></a>
</p>

<p align="center">
  <strong>Beat-matched transitions for Apple Music on Android</strong><br>
  This fork adds AutoMix to <a href="https://github.com/Nich87/nich87-patches">Nich87’s patch collection</a> for use with <a href="https://morphe.software">Morphe</a>.<br>
  It also includes the upstream playback, lyrics, library, Discord and Twitter/X patches.
</p>

</div>

## Using the patches

Add the source to Morphe Manager with the button below, or enter `https://github.com/saboooor/apple-music-patches` manually.

<a href="https://morphe.software/add-source?github=saboooor/apple-music-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

### AutoMix

> **Updating from v1.17.0 or v1.18.0-dev.1?** Turn off AutoMix until you repatch Apple Music with the fix for loud static during 16-bit tempo changes. Updating the patch source alone leaves the installed app unchanged.

1. In Morphe Manager, choose an original Apple Music installer. AutoMix supports **7.0.0**, **7.0.1**, **7.0.2**, **7.0.3** and **7.1.0** on Android 11 or later. For split installs, use a complete XAPK.
2. Select **AutoMix** from this source. Choose just one copy of each patch if you also have Nich87’s source or a standalone AutoMix bundle installed.
3. In Apple Music, set **Settings → Audio → Crossfade → Automatic**. Open **Settings → Audio → AutoMix** or **Settings → Saboor Patches → Audio & Playback → AutoMix**.

AutoMix matches beats, swaps the bass between songs and eases the next track back to its usual tempo. Strong matches can overlap for **up to 64 beats or 32 seconds**, with a limit of one third of either song. At 120 BPM, 48 beats last 24 seconds and 64 beats last 32 seconds. Short tracks, limited buffering, clashing keys or overlapping vocals can shorten the mix. If timing is unreliable, the player uses its usual transition. Manual and Off keep their original behaviour.

**Lossless and Hi-Res Lossless** work automatically in stereo. Leave your audio quality setting as it is. When Apple Music uses floating-point audio, AutoMix adjusts tempo at the original sample rate without reducing it to 16-bit. Verbose mode shows **Tempo ramp (float PCM)** during these adjustments. The mix changes audio samples, so USB Direct and bit-perfect modes can disable crossfading.

**Beat looping** starts on. When both songs have a clear pulse and the vocals are unlikely to clash, AutoMix captures 1, 2, 4 or 8 beats of the outgoing song and repeats the phrase three to six times. After two full repeats, the loop gradually fades back into the live track. The song keeps playing underneath, so the loop adds no time. Turn it off to keep beat matching without repeats.

**Filter sweep** gently softens the outgoing song’s highs and the incoming song’s lows. During a long blend, the incoming mids play over the old bassline, then the outgoing mids linger over the new one. The bass swap takes at most eight beats. The filters affect instruments as well as voices and cannot isolate vocals. Switching off the sweep keeps beat matching, beat loops and the bass handoff. AutoMix limits the combined volume of both songs during the overlap.

**Stem mixing** is optional. Select **On-device vocal separation** alongside **AutoMix** when patching. In AutoMix settings choose **Auto** to keep the more prominent vocal over the other song’s backing. Auto compares the first four seconds of both separated tracks once per transition. Near ties favour the incoming singer. For manual control choose **Vocals first** for the next singer over the current backing, or **Beat first** for the current singer over the next backing. Beat first skips the beat loop so a line of singing plays only once. Leave the lyrics slider centred. Tapping OK with a mode selected downloads the 30 MB model once if needed. After it loads, start a fresh pair of stereo tracks.

The device estimates vocals and a single backing track locally. Expect some bleed. Beat-matched transitions of eight seconds or more can use stems. The player decodes 7.5 seconds ahead, so starting and seeking can take longer. Verbose mode shows when both estimates are in use. When a device cannot keep up, AutoMix uses the regular blend. Turn **Stem mixing** off to remove the extra buffer on new tracks.

**Longer skips** is off by default. **Soften overlapping vocals** reduces competing sounds in the stereo centre and can also affect instruments. No model download is needed.

**Verbose mode** is off by default. Turn it on to see live status on the Now Playing artwork and above the mini-player. Lyrics and Queue show a shorter status above the track when there’s room. The settings dialog also shows a live preview.

**Ready ✨** shows the planned overlap, loop length, effects and the times where the songs meet. Once the mix starts, the display follows the selected cue and shows progress. If Apple Music handles the transition, the status explains why.

Select **Now Playing swipe gestures** separately to change tracks by swiping left or right on the mini-player or the track info at the top of Lyrics and Queue.

<details>
<summary>See the AutoMix settings</summary>
<br>
<img src=".github/assets/automix.png" alt="AutoMix settings with Verbose mode showing a ready 24-second mix and a four-beat loop" width="310">
</details>

A locally signed APK may require a separate installation. Uninstalling Apple Music removes its local data and offline downloads. The [test notes](integration/automix/README.md) describe what has been verified with an emulator.

Enable pre-releases in Manager to try development builds from `dev`.

## Upstream preview

Overview of the Apple Music patches (turn sound on for the on-device vocal separation demo):

https://github.com/user-attachments/assets/85db8424-fd96-4523-a3c8-d5f4a4a7e504

## Patches

<!-- PATCHES_START -->
> **[v1.18.0-dev.4](https://github.com/saboooor/apple-music-patches/releases/tag/v1.18.0-dev.4)**&nbsp;&nbsp;•&nbsp;&nbsp;`dev`&nbsp;&nbsp;•&nbsp;&nbsp;47 patches total
<details>
<summary>📦 Apple Music&nbsp;&nbsp;•&nbsp;&nbsp;45 patches</summary>
<br>

**Package name:** `com.apple.android.music`

**🎯 Supported versions:**

| 7.1.0-beta | 7.1.0 | 7.0.3 | 7.0.2 | 7.0.1 | 7.0.0 |
| :---: | :---: | :---: | :---: | :---: | :---: |

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [Add a song to multiple playlists](#add-a-song-to-multiple-playlists) | Select multiple playlists in Apple's Add to Playlist screen and add the song to all selected playlists in order. |  |
| [Android Auto album and artist browsing](#android-auto-album-and-artist-browsing) | Browse a library album or artist in Android Auto and play its songs in order starting at the selected track. |  |
| [Android Auto full library lists](#android-auto-full-library-lists) | Adds Songs to the Android Auto library and shows complete song, album, artist, and playlist lists. |  |
| [Android Auto full playback queue](#android-auto-full-playback-queue) | Show all upcoming tracks in a single scrollable Android Auto playback queue. |  |
| [Apple Music clone support](#apple-music-clone-support) | Use with Morphe's Clone app to install a separately signed copy alongside Apple Music. |  |
| [Audio quality signal path](#audio-quality-signal-path) | Shows the live audio signal path (current output, source format, resampling, playback device, connected hardware, and Bluetooth codec) when you tap a Now Playing quality badge. |  |
| [AutoMix](#automix) | Adds beat matching, beat loops and adaptive transitions to Automatic crossfade, including stereo Lossless and Hi-Res Lossless. Verbose mode shows live status. |  |
| [Binaural playback](#binaural-playback) | Adds the Now Playing quality switch and automatic binaural streaming for headphones and optional speakers on Android 13 or later. |  |
| [Blur unfocused lyrics](#blur-unfocused-lyrics) | Blurs unfocused synced lyrics during playback. Can be turned off in Lyrics settings. Requires Android 12 or later. |  |
| [Classic Replay highlight reel](#classic-replay-highlight-reel) | Renders Apple Music Replay 2026 (and newer) highlight reels in the classic 2025, 2024, or 2023 format—or the original 2026 format—via an in-Replay switcher with accurate year branding, localized strings, image/video sharing, and an optional toggle to apply the chosen format to earlier years (2022–2025). |  |
| [Classic playlist collage artwork](#classic-playlist-collage-artwork) | Creates new playlists with the classic 4-up track collage artwork instead of auto-generated title-gradient covers, while keeping custom photo uploads and manual cover style selection. |  |
| [Custom font](#custom-font) | Replaces Apple Music's font across views, Compose screens, and lyrics using imported .ttf/.otf/.ttc files or system fonts, with optional SF Pro Latin preservation and per-scope settings. |  |
| [Custom launcher icon](#custom-launcher-icon) | Recreates the classic white music note on a pink-to-red gradient, or uses your own PNG launcher icon. | • Custom icon<br>• Themed icon |
| [Discord Rich Presence](#discord-rich-presence) | Shares playback on Discord using local IPC or OAuth, with optional song and project buttons. | • Discord Application ID |
| [Fix Wear OS media controls](#fix-wear-os-media-controls) | Lets watch companion apps with notification access control playback and select upcoming songs. |  |
| [Fix album artist navigation](#fix-album-artist-navigation) | Recovers the artist ID for album headers when Apple Music returns incomplete artist relationships, so tapping the artist name consistently opens the artist profile. |  |
| [Fix playlist header metadata](#fix-playlist-header-metadata) | Keeps audio badges and the updated date when a playlist refresh omits them from the catalog response. |  |
| [Fix search history download icon flicker](#fix-search-history-download-icon-flicker) | Keeps the downloaded icon stable for songs in Recently Searched. |  |
| [Hide bottom bar tabs](#hide-bottom-bar-tabs) | Choose which tabs appear in the phone bottom bar and tablet navigation in Apple Music settings. |  |
| [Immersive player](#immersive-player) | Expand Now Playing artwork edge to edge, hide system bars and fade controls after inactivity. |  |
| [Keep playback controls visible in lyrics](#keep-playback-controls-visible-in-lyrics) | Adds a switch in Lyrics settings to keep playback controls visible during playback and scrolling. Off by default. |  |
| [Keep playing after closing](#keep-playing-after-closing) | Keeps music playing when you swipe Apple Music away from recent apps. |  |
| [LRCLIB lyrics](#lrclib-lyrics) | Loads synced and unsynced lyrics from LRCLIB (lrclib.net) with automatic matching, manual search, per-song overrides, timing offsets, LRC export, and a source indicator. Can be used standalone or alongside Local LRC lyrics. |  |
| [Library import, export and downloads](#library-import-export-and-downloads) | Adds JSON library and playlist backups, additive import, and a native download action for the entire library. |  |
| [Liquid Glass bottom bar](#liquid-glass-bottom-bar) | Adds live refractive glass to Apple Music's mini-player, bottom tabs, tablet sidebar, top navigation, floating buttons, playlist actions and search bar, with an animated selection lens and a glass transition between the mini-player and Now Playing. Android 13 or newer is required for refraction and for adjusting blur and opacity in settings. |  |
| [Local LRC lyrics](#local-lrc-lyrics) | Loads local LRC and Apple TTML files for individual songs or from an auto-matched folder, and accepts pasted plain text, LRC, or Apple TTML. Works offline with per-song overrides, timing offsets, LRC export, and a source indicator. Works standalone or alongside LRCLIB lyrics. |  |
| [Local smart playlists](#local-smart-playlists) | Builds local smart playlists from grouped playlist and song rules, with optional limits, sorting, and live updates. |  |
| [Lyrics editor](#lyrics-editor) | Adds an Apple Music-style full-song lyrics editor (accessed by long-pressing any lyric line) with batch editing, timing adjustments, interlude insertion with native three-dot indicators, LRC export, and edit restore controls. |  |
| [Lyrics frame rate limit](#lyrics-frame-rate-limit) | Caps syllable-synced lyrics at 60 or 90 fps and line-synced lyrics at 60 fps. Off by default in Lyrics settings. |  |
| [Material You accent](#material-you-accent) | Sets Apple Music's accent to a custom HEX color or the Android 12+ system palette. | • Custom accent color |
| [Mini-player previous button](#mini-player-previous-button) | Adds Apple Music's previous track button to the left of play/pause in the phone mini-player. |  |
| [Minimize bottom bar on scroll](#minimize-bottom-bar-on-scroll) | Combines the mini-player and bottom tabs into one row when scrolling down on phones. The left button can follow the current tab or open a tab you choose. |  |
| [Music recommendations](#music-recommendations) | Adds a Library section with Apple Music songs picked from listening history, favorite genres and related artists. |  |
| [Now Playing swipe gestures](#now-playing-swipe-gestures) | Swipe left or right to change tracks on Now Playing, the mini-player, or the track header in Lyrics and Queue. Swipe up on Now Playing to open Lyrics or Queue. |  |
| [On-device pronunciation guides](#on-device-pronunciation-guides) | Generates on-device pronunciation guides for Apple Music, custom, and external lyrics (offline Japanese Kuromoji dictionary and Android ICU) with word-synced karaoke and unsynced lyrics support. |  |
| [On-device vocal separation](#on-device-vocal-separation) | Adds a vocal and accompaniment mix slider to the lyrics screen. Supports stereo and Dolby Atmos PCM after a one-time model download. |  |
| [Playback history](#playback-history) | Adds a Library section for browsing and playing recently played Apple Music tracks. |  |
| [Playback quality switch](#playback-quality-switch) | Choose Dolby Atmos, Apple’s binaural mix or the highest available stereo quality in the Now Playing Audio Quality sheet. Streams an alternate format when needed and keeps downloads available offline. |  |
| [Predictive back gesture](#predictive-back-gesture) | Slide back with a swipe, the Back button or the toolbar arrow. Swipe back to collapse Now Playing. Requires Android 14 or later. |  |
| [Repair Japanese library metadata](#repair-japanese-library-metadata) | Finds romanized library metadata and repairs selected songs using Japanese catalog data, preserving library entries and syncing changes to the account. |  |
| [Repair unavailable library tracks](#repair-unavailable-library-tracks) | Detects unavailable tracks in the library and playlists, compares playable album replacements using Apple Music equivalents, ISRC and catalog search, and repairs selected tracks while preserving playlist positions. |  |
| [Samsung Modes and Routines support](#samsung-modes-and-routines-support) | Adds Apple Music to Samsung Modes and Routines' Play music action so a routine can resume the current playback queue. |  |
| [Song tempo and key](#song-tempo-and-key) | Shows the tempo and key of the current song below the audio quality badge on Now Playing. |  |
| [Tablet split-view Now Playing](#tablet-split-view-now-playing) | Switches navigation and Now Playing with the window shape. Wide windows use tablet navigation and two columns for Now Playing, lyrics and Up Next. Square and tall windows use the phone layout. |  |
| [USB DAC bit-perfect output](#usb-dac-bit-perfect-output) | Adds bit-perfect USB DAC output to bypass Android resampling and mixing via Android 14+ USB exclusive/native-rate mixer modes or an experimental userspace USB Direct driver with DAC hardware volume. Configured from the Now Playing audio quality sheet. |  |

</details>

<details>
<summary>📦 Discord&nbsp;&nbsp;•&nbsp;&nbsp;1 patch</summary>
<br>

**Package name:** `com.discord`

**🎯 Supported versions:**

| 356.11 - Stable |
| :---: |

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [Message translation](#message-translation) | Adds a button beside Discord messages to translate text with DeepL, Google Cloud Translation, or LibreTranslate. |  |

</details>

<details>
<summary>📦 Twitter&nbsp;&nbsp;•&nbsp;&nbsp;1 patch</summary>
<br>

**Package name:** `com.twitter.android`

**🎯 Supported versions:**

| 12.19.1-release.0 |
| :---: |

| 💊&nbsp;Patch | 📜&nbsp;Description | ⚙️&nbsp;Options |
|----------|----------------|-----------|
| [Spaces local mute](#spaces-local-mute) | Locally mute specific speakers on the listener side in Twitter/X Spaces and replays (via Space profile popups or header mute sheet) without affecting other listeners. Compatible standalone or alongside Piko. |  |

</details>

<!-- PATCHES_END -->

## Development

Use JDK 21, Android SDK Platform 36, Build Tools 36.0.0 and the Android NDK.
Authenticate GitHub CLI with the `read:packages` scope, then build on `dev`.

```sh
gh auth refresh --hostname github.com --scopes read:packages
./scripts/gradle.sh buildAndroid
```

The Android bundle is written to `patches/build/libs/patches-*.mpp`.
The local launcher reads credentials from GitHub CLI and uses a separate
temporary Gradle cache. It does not store the token in this repository.

For setup, validation and release rules, see [DEVELOPMENT.md](DEVELOPMENT.md). Coding agents should also read [AGENTS.md](AGENTS.md) and the repository's development skill.

## Contributors

[![Contributors to Saboor Patches](https://contrib.rocks/image?repo=saboooor/apple-music-patches)](https://github.com/saboooor/apple-music-patches/graphs/contributors)

Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening an issue or pull request.

- **Complete, detailed descriptions are required.** Include the target app and version, reproduction steps or use case, and verification results for code changes. Incomplete submissions may be closed without review.
- We immediately close requests and contributions that bypass subscriptions, billing, paywalls or platform restrictions, or involve unauthorized or unofficial access to third-party services or APIs. In malicious, abusive or repeated cases, we lock the conversation and block the user.

## Disclaimer

Saboor Patches is a completely independent project created **strictly for educational and learning purposes**.
It is **not affiliated with, endorsed by, or associated with Apple Inc.**, Discord Inc., X Corp., or any other third-party app or service owner.
All trademarks, logos and brand names belong to their respective owners.

This software is provided “as is” without warranty of any kind.
The author and contributors assume no responsibility or liability for any damages, losses, account restrictions or other issues arising from its use.
**Use it entirely at your own risk.**

## License

Licensed under [GPLv3](LICENSE), with the name restrictions in [NOTICE](NOTICE).

See [Third-party licenses and credits](THIRD_PARTY_LICENSES.md) for bundled components and optional downloads.
In Apple Music, open **Settings → Saboor Patches → Third-party licenses** to see the notices for the patches you applied.
