# Building and checking the loader

The checked-in APK is the Android engine base. Rebuild its launcher and patch
bundle with the scripts below. An end user only installs the signed APK and
selects their original PC PCK; these development steps are not required on their phone.

## Tools

- JDK 17 or newer.
- `android.jar` from Android SDK platform 34.
- `r8.jar` from Google's R8 distribution (1.6 built with 8.9.27, earlier builds used 8.3.37).
- `apksigner.jar` from Android SDK Build Tools 34.
- Python 3.10+.
- For host tests only: `org.json:json:20231013` JAR. Android supplies its own JSON API.

Put the three Android JARs in one directory (`SDK_JARS` below). The build uses
Java classes from the SDK, so Gradle, apktool, aapt and native desktop executables
are not needed. On Android use an Android-compatible JDK; `tools/java_tools.py`
invokes it through Android's standard loader. Set `UNTIL_JAVA` or pass `--java`.
The scripts never download an SDK, JDK, game pack or optional Linux environment.

## Bundle

```sh
python tools/build_bundle.py
```

This produces a deterministic `patch_bundle.zip` from the exact assets listed
in `patches/manifest.json`. Obsolete nested `hunks_out` and `files_out` directories
are excluded. The manifest contains source/result SHA-256 values, required
archive targets, a compatibility profile and a content-derived revision.

The archive contains patch additions, replacement extension manifests and a
binary settings delta. It contains no PCK, original game scripts or translation
assets. Do not zip the entire `patches/` directory recursively.

For overlay development, edit `src/touch/TouchOverlay.gd`, then regenerate its
hunk and result hash using a locally owned, supported original PCK:

```sh
python tools/update_overlay.py --pck /path/to/UntilThen.pck
```

The helper opens that PCK read-only and writes only the overlay patch and hashes.
Other gameplay patch changes also require updating the manifest's result hashes.
The installer's hash checks must not be disabled to accept a changed patch.

## APK

```sh
python tools/build_apk.py --tools-dir "$SDK_JARS" --version-code 13 --version-name 1.7 --output build/UntilThen-fixed-unsigned.apk
```

The default release application ID is `com.polychroma.untilport`. It is separate
from v1.0.0 (`com.polychroma.untilthen`) because its old signing key is unavailable.
All `src/launcher/*.java` files are compiled. The new DEX replaces the base's
launcher-only `classes3.dex`. The script verifies that the two engine DEX files,
resources and other native libraries retain identical bytes, checks APK CRCs and ZIP
alignment, raises minSdk to 24 and increments versionCode. Use `--version-code 13 --version-name 1.7` to reproduce the local 1.7 metadata. For a subsequent release choose a higher code and update the version name. The display name must
have the same encoded length as the base APK (`1.7` → `1.8`). Broad storage
permissions are removed: import uses Android's document picker.

`tools/native_patches.py` also fixes the supplied ARM64 `libinkcpp.so`: shared
story globals were reset whenever a new runner was created. This caused the
chapter 2.5a garbage/hallway softlock and lost interaction counts. A verified
40-byte instruction replacement marks successful global initialization complete.
Whole-library SHA-256 checks accept only the known original or already-fixed
library. Unknown native builds fail. This fix is in the APK, not the PCK bundle;
updating `patch_bundle.zip` alone cannot fix it.

The base APK's optional `assets/ru_patch.zip` is excluded by default. Include a
locally prepared translation only explicitly with `--translation /path/to/ru_patch.zip`.
Keep it outside Git. This is separate from the Android compatibility patches.

Use the permanent v1.1.0 release key for future updates of the new package. Keep
the keystore and its password outside the repository and outside temporary build
folders, with a separate backup. The repository contains neither. This key does
not update the old v1.0.0 package.

Published v1.1.0 signing certificate SHA-256:
`b00dae0748575a14b15ea9d4002ae0733356607abe06cb2ee20e0b839a356a1f`.

```sh
# Set UNTIL_KS_PASS locally, without committing it or writing it into scripts.
python tools/build_apk.py --tools-dir "$SDK_JARS" --version-code 13 --version-name 1.7 --keystore /private/path/release-v2.p12 --alias untilthen --output build/UntilThen-Loader.apk
```

Signing is followed by `apksigner verify` and another alignment check. Alignment
happens before signing, following the [Android guidance](https://developer.android.com/tools/zipalign).
An unsigned APK cannot be installed. A newly generated key cannot update an APK
signed by another key. Do not uninstall a user's game to work around that mismatch.

Use `--test-package` for a disposable `com.polychroma.untiltest` build alongside
the existing app. It has separate saves and its own imported PCK. The normal
release package is `com.polychroma.untilport`. The builder accepts the original,
new release and test bases. `--application-id` optionally selects an equal-length
identifier; it updates the manifest, FileProvider authority and Godot pack path
without renaming engine or launcher classes. Do not combine it with `--test-package`.

## Save backups

The APK imports and exports portable user-data ZIPs with Android's document
picker. It never requests root or broad storage permissions. `SaveTransfer`
validates paths, entry count, CRC, size and optional manifest checksums before
touching current saves. It keeps a portable pre-import backup and a recoverable
copy of the old profile until the replacement commits. `LauncherActivity`
recovers an interrupted import before starting Godot and closes its own engine
before user-data operations. PCK and install state are excluded.

See [MIGRATION.md](MIGRATION.md) for user steps and the unavoidable limitation of
old Android private data. `tools/backup_user_data.py` exports any already
accessible save folder; it does not request or grant extra access.

## Checks

GitHub Actions runs the game-independent checks on branch pushes and pull
requests: Python syntax, Java installer/save recovery tests, and a rebuilt bundle
content comparison. The host-only JSON dependency and external Actions are
pinned by SHA-256 and commit SHA respectively. CI does not download a game PCK,
use signing keys, publish an APK, or replace device and full-game testing.

```sh
python tools/run_tests.py --json /path/to/json-20231013.jar
```

These execute the production Java installer against synthetic PCKs: strict
JSON parsing, upgrades, idempotence, preflight failure, cancellation rollback,
64-bit offsets, unknown-size streams, source changes, interrupted publication,
and forced JVM termination during append/index/commit. No original game data
is needed for these tests.
The same command exercises `SaveTransfer` round trips, previous-profile restore,
plain PC ZIPs, malicious/truncated/oversized archives, linked destinations and
rollback after forcibly terminating a JVM during save replacement.

For optional integration with a supported original PCK:

```sh
python tools/check_real_pack.py --pck /path/to/UntilThen.pck   --json /path/to/json-20231013.jar
```

It makes a disposable copy under `build/`, installs twice, and independently
checks SHA-256, MD5, bounds and all 211,483 index entries. It opens the original
read-only. `--legacy-bundle old.zip` checks migration from the old Android patch
format; `--translation local.zip` checks the optional translation path.

See [TEST_RESULTS.ru.md](TEST_RESULTS.ru.md) for what was actually checked on the
supplied pack and the limits of those checks. On Android ARM64, test the actual
Ink library with a synthetic story and optionally the original chapter script:

```sh
python tools/check_native_ink.py --apk UntilThen-Loader.apk --pck /path/to/UntilThen.pck
```

`--original --apk /path/to/old-loader.apk` reproduces the old reset and softlock.
The test extracts native libraries only under `build/`, opens the PCK read-only,
and checks shared flags/counters, separate globals and stories without globals.

Native engine libraries are not rebuilt, and the Ink fix is the only intentional
native byte change. ZIP alignment alone does not establish support for
Android devices with 16 KB memory pages.

## Touch overlay checks

```sh
python tools/check_touch.py --godot /path/to/godot
```

This runs the production overlay in an isolated synthetic project without game
resources. On Android, `--android-libs /path/to/libraries` invokes a native Godot
binary through Android's loader. See [TOUCH_CONTROLS.md](TOUCH_CONTROLS.md) for
coverage and the difference between headless checks and installed-game testing.
Touch preferences (`touch_controls.cfg`) are included in ZIP backups.


## Release checks for 1.7

Run the Java suite first. Test the original PCK and upgrades from prior
schema-1 bundles on the same disposable copy. Repeat `--upgrade-from` as needed.

```sh
python tools/check_real_pack.py --pck "$PCK" --json "$JSON_JAR" --upgrade-from "$PREVIOUS_BUNDLE"
python tools/check_scripts.py --pck build/real-test.pck
python tools/check_touch.py --godot "$GODOT" --patched-pck build/real-test.pck
python tools/check_native_ink.py --require-fixed --apk UntilThen-Loader.apk --pck "$PCK"
python tools/check_playability.py --patched-pck build/real-test.pck --godot "$GODOT" --native-apk UntilThen-Loader.apk
```

The optional grammar check uses gdtoolkit and lark. The Ink check requires
Android ARM64. The touch tests extract only local fixtures into a temporary
directory. The synthetic runtime probe excludes those game fixtures. Godot 4.1
desktop headless needs a test subclass to forward parsed events into the
viewport. The shipping overlay uses the engine's normal dispatch.

The builder reports ELF LOAD alignment below 16 KiB separately from ZIP
alignment. The current `libgodot_android.so` reports 4096 bytes. Native
16 KiB support needs a compatible engine build and device validation.
