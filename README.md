# Until Then — Android Loader

**🌐 Languages:** **English** · [Русский](README.ru.md)

Play **Until Then** (Polychroma Games) on Android using your own copy of the game.

This is a **native Android port**, not an emulator. The game's Godot 4.1 engine
(`libgodot_android.so`) and its GDExtension modules are compiled for **arm64**
and executed directly by the phone's CPU — no x86 translation, no compatibility
layer, no virtual machine.

The app ships **no game data**: you pick your own `UntilThen.pck`. The launcher
copies it into app storage, applies the Android patches, optionally embeds a
Russian fan translation, and starts the engine on that pack.

> Until Then and all of its assets belong to Polychroma Games. This project
> contains none of them and is not affiliated with or endorsed by the
> developers. You must own a legal copy of the game.

![Gameplay](docs/screenshots/03-gameplay.png)

## Features

- **Touch controls** — on-screen D-pad / analog stick, A/B/X/Y, LB/RB, SKIP and
  a quick-access toolbar (HIDE, OPAC, 4K, DPAD, PAUSE). Built for phones, no
  controller required.
- **Bring your own pack** — open the system file picker and select
  `UntilThen.pck` from your installed game. Nothing is bundled.
- **Automatic Android patches** — input hooks, mobile UI fixes, settings wiring
  and a fix for a phone-screen animation deadlock are applied on first run.
- **Optional Russian translation** — choose at first launch whether to embed the
  community translation or keep the original language.
- **Resumable copy** — a 3+ GB pack is copied with a progress bar and can be
  resumed if interrupted.
- **First-launch friendly** — the engine's cold start runs in its own process,
  so you never get a spurious *Application not responding* dialog.

## Screenshots

| In-game touch controls | Pause menu |
|---|---|
| ![Gameplay](docs/screenshots/03-gameplay.png) | ![Pause](docs/screenshots/04-pause.png) |

| Settings | Video settings |
|---|---|
| ![Settings](docs/screenshots/05-settings.png) | ![Video settings](docs/screenshots/06-video-settings.png) |

## Requirements

- Android 5.0+ (API 21), arm64 device
- A legal PC copy of **Until Then** — the `.pck` from
  `.../steamapps/common/Until Then/UntilThen.pck`
- ~4 GB free storage and ~4 GB RAM for a comfortable experience

## Getting the .pck

1. Install the game on PC (Steam).
2. In Steam: right-click **Until Then** → **Manage** → **Browse local files**.
3. Copy `UntilThen.pck` to your phone (USB, cloud, etc.).

## Usage

1. Install `UntilThen-Loader.apk`.
2. Open it and tap **Select UntilThen.pck**.
3. Pick your `UntilThen.pck`.
4. Wait for the copy, choose whether to embed the Russian translation.
5. The game starts. On later launches it goes straight into the game.

## Native, not emulated

| | This project | Emulator |
|---|---|---|
| Engine | Godot 4.1 built for arm64 | emulates another machine |
| Game code | native ARM, runs directly | translated / interpreted |
| Perf overhead | none from the launcher | CPU/GPU emulation cost |
| Needs game data | yes (your `.pck`) | yes (ROM/ISO) |

Everything that executes is native ARM code. The `.pck` contains data only
(scenes, textures, audio, scripts interpreted by the engine), so pointing the
engine at your pack is enough to run the game.

## How it works

The APK is a normal Godot 4.1 Android host (`libgodot_android.so` + the game's
GDExtension modules for arm64). The game logic lives in the `.pck`, so the
launcher only needs to point the engine at a pack you provide:

```
--use_immersive --main-pack /data/user/0/<pkg>/files/UntilThen.pck --rendering-method mobile
```

Android-specific behaviour is patched into the pack at first run: a touch
overlay driven by virtual joypad events, option buttons that cycle on tap,
settings that work without a mouse, and a fix for a shared-tween deadlock in
the phone UI.

## Download

Grab the latest APK from [`UntilThen-Loader.apk`](UntilThen-Loader.apk) in this
repository, or from the Releases page.

## Building from source

See [`docs/BUILD.md`](docs/BUILD.md). You need Android SDK build-tools and the
Java sources in `src/launcher/`. The Android patches live in `patches/`
(line hunks only — no game code) and are bundled as `patch_bundle.zip`.

## Disclaimer

- This project distributes **no game assets**, no `.pck`, and no decompiled
  game code.
- It is a personal interoperability project. Support the developers and buy the
  game.
- Trademarks and copyrights remain with their respective owners.

## License

The launcher code in this repository is MIT — see [LICENSE](LICENSE). The MIT
license does not cover Until Then or any of its content.
