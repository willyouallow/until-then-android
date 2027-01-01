# Until Then — Android Loader

English · [Русский](README.ru.md)

**Local build 1.8 (versionCode 14)** uses the same package and signing
certificate as versions 1.1–1.7. Save your progress and export a ZIP backup
before updating in place. The launcher checks the existing import on startup.
Version 1.0 uses a separate package. See [migration instructions](docs/MIGRATION.md).

An Android Godot 4.1.4 host for your own PC copy of Until Then. Install a signed
APK, select the original `UntilThen.pck` with Android's document picker, and wait
for import. No manual extraction or patch preparation is needed.

The APK supplies the Android engine, native libraries and compatibility patches.
It does not include the original PCK or extracted game source. Translation assets
are excluded by default. Godot executes the scripts from the user's PCK.

## Requirements

- Android 7.0+ / API 24, arm64, Vulkan 1.0.
- The engine ELF uses 4 KiB alignment. Devices with 16 KiB pages remain unverified.
- An original PCK from a supported PC release.
- About 3.5 GB free for the private imported copy, in addition to the source file.
  Replacing an import temporarily retains both the old and incoming private packs.

The tested profile is Godot 4.1.4, 211,483 entries, data base 26,390,912, original
size 3,488,040,345 bytes. Required files are verified by hash. Other PC builds may
differ and are rejected before patch writes when they do not match the profile.

## Use

1. Copy your original PC `UntilThen.pck` to the phone.
2. Install a signed APK and choose **Select UntilThen.pck**.
3. Select the pack and wait for copying and patch installation.
4. Tap **Start game** after verification.

The original remains untouched. Interrupted imports can resume after checking the
entire existing prefix. Cancellation keeps a partial copy. Installation errors do
not start the engine; an undo journal recovers interrupted writes. APK upgrades
check patch revisions and update the existing import without selecting a PCK again.
This applies to future updates of the new app. On the first move from v1.0.0,
select your original PCK again.

## Saves and settings

The launcher's **Saves & settings** menu imports and exports ZIP backups without
root. It includes `savegame.res`, its backup, `settings.res`, `input.res`, `touch_controls.cfg` and
`store/` scene state. PCKs, game scripts and caches are excluded. You can also
import a ZIP of your PC save-directory contents with `savegame.res` at the ZIP
root. Save first and close the game before transferring a backup.

Import validates the complete archive before replacing data, saves an automatic
backup of the current profile, and recovers interrupted imports before starting
Godot. **Export previous backup** lets you recover the profile from before the
last import. The launcher waits for **Start game**, keeping these controls available.

The old v1.0.0 Android app has no backup export and disables Android system
backup. On a normal phone its private data cannot be extracted by the new app;
this feature cannot provide automatic migration from that old installation.
Use an existing accessible backup or PC saves. See [migration instructions](docs/MIGRATION.md).

## Touch controls

New installations use a fixed controller. The top-left sliders button opens
[layout settings](docs/TOUCH_CONTROLS.md) for adaptive controls, rhythm pads,
mirroring, opacity and placement. Upgrades keep your saved profile. Hold A to
type in chat and press again to send. The right stick moves the virtual cursor.

Use **D-pad spacing** to move the arrows apart without changing their size.
The default is 150%. Choose 100% for the previous spacing or up to 200% for
a wider layout.

Game-phone cleanup and FMOD volume/pause/listener synchronization have been fixed.
See [test results](docs/TEST_RESULTS.ru.md) for actual checks and remaining limits.
Patch verification is not a full playthrough.

## Build and distribute

The chapter 2 garbage/hallway softlock is fixed in the APK's native Ink library.
Updating only `patch_bundle.zip` is insufficient. Updating the installed APK
does not require selecting the original PCK again.

See [BUILD.md](docs/BUILD.md). The build compiles all launcher Java files and
creates a deterministic manifest-backed bundle. Ordinary APK builds need no PCK.
The root `UntilThen-Loader.apk` is the engine base. The release package is
`com.polychroma.untilport`; all its future releases must keep its new signing
key. Updating an existing install requires its original signing key. A temporary
test signature cannot update an APK signed with another key. Use `--test-package`
to install a separate test copy alongside it.

Developers can explicitly add an optional local translation with `--translation`.
Do not commit translation archives, PCKs, extracted game files or signing keys.
People installing the final APK only need their original PCK.

Until Then belongs to Polychroma Games. This project is unaffiliated. The
[MIT license](LICENSE) applies only to the original launcher code and
documentation in this repository. It does not apply to Until Then or any of its
assets, scripts, audio, text, models or other game content, which remain the
property of Polychroma Games and are not distributed by this project.

## Port settings, custom GPU drivers and localizations (1.8)

The pre-launch menu includes a three-tab **Port Settings** screen:

- **Performance / Optimizers**: quick presets (Low / Balanced / High / PC / Custom),
  renderer selection (`Mobile` Vulkan / `GLES3` OpenGL ES 3 Compatibility / `Forward+`),
  3D render scale (50%–100%), Bilinear / FSR 1.0 scaling, anti-aliasing (Off / FXAA /
  MSAA 2x / 4x), shadow atlas & softness (Off / 512 / 1024 / 2048 / 4096), FPS cap,
  individual effect optimizers (SSR/reflections, SSAO/SSIL, VoxelGI/SDFGI, Bokeh DoF,
  volumetrics/godrays, glow, debanding, occlusion culling), **MediaTek / Mali Safe Mode**
  (`Auto` / `On` / `Off`), optional in-game FPS + GPU HUD, and shader cache cleanup.
- **MediaTek / Dimensity / ARM Mali fixes**: 53 game shaders are patched automatically
  inside the private PCK to eliminate Mali `NaN` / FP16 overflow / out-of-bounds LUT
  `texelFetch` / dynamic sampler array artifacts and remove redundant `textureGrad` and
  vertex displacement fetches; Mali / Immortalis / PowerVR GPUs automatically activate
  safe shadow/bloom/clip defaults, and `GLES3` (`gl_compatibility`) provides a full
  OpenGL ES 3 fallback for broken vendor Vulkan drivers.
- **GPU Driver**: rootless custom Vulkan driver support (AdrenoTools / Mesa Turnip
  `.zip` or ARM64 `.so`, Android 9+ on Adreno) via `libvkhook.so` + `PortHost`,
  optional Adreno Turbo clocks (KGSL), automatic shader-cache clearing on switch,
  and safe fallback to System Vulkan if a driver fails.
- **Localizations**: import, apply, switch, and reversibly remove user-supplied
  translation packs (`.zip` or Godot format-2 `.pck`) for any language (Russian,
  Ukrainian, Polish, etc.). Original PCK index records are preserved for instant
  lossless rollback to Original, Android-patched scripts are kept compatible, and
  extra new localization files are mounted automatically at startup.
