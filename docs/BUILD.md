# Building and checking the loader

The checked-in APK is the Android engine base. Rebuild its launcher and patch
bundle with the scripts below. An end user only installs the signed APK and
selects their original PC PCK; these development steps are not required on their phone.

## Tools

- JDK 17 or newer.
- `android.jar` from Android SDK platform 34.
- `r8.jar` from Google's R8 distribution (tested: 8.3.37).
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
python tools/build_apk.py --tools-dir "$SDK_JARS"   --output build/UntilThen-fixed-unsigned.apk
```

All `src/launcher/*.java` files are compiled. The new DEX replaces the base's
launcher-only `classes3.dex`. The script verifies that the two engine DEX files,
resources and other native libraries retain identical bytes, checks APK CRCs and ZIP
alignment, raises minSdk to 24 and increments versionCode. Use `--version-code 7 --version-name 1.1` to set the release metadata explicitly. The display name must
have the same encoded length as the base APK (`1.0` → `1.1`). Broad storage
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

Sign with your own existing release key to preserve compatibility with installed
versions. The repository does not contain that private key.

```sh
# Set UNTIL_KS_PASS locally, without committing it or writing it into scripts.
python tools/build_apk.py --tools-dir "$SDK_JARS"   --keystore /private/path/release.jks --alias untilthen   --output build/UntilThen-Loader.apk
```

Signing is followed by `apksigner verify` and another alignment check. Alignment
happens before signing, following the [Android guidance](https://developer.android.com/tools/zipalign).
An unsigned APK cannot be installed. A newly generated key cannot update an APK
signed by another key. Do not uninstall a user's game to work around that mismatch.

Use `--test-package` for a disposable `com.polychroma.untiltest` build alongside
the existing app. It has separate saves and its own imported PCK. The normal
package remains `com.polychroma.untilthen`.

## Checks

```sh
python tools/run_tests.py --json /path/to/json-20231013.jar
```

These execute the production Java installer against synthetic PCKs: strict
JSON parsing, upgrades, idempotence, preflight failure, cancellation rollback,
64-bit offsets, unknown-size streams, source changes, interrupted publication,
and forced JVM termination during append/index/commit. No original game data
is needed for these tests.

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

Native engine libraries are not rebuilt; the Ink fix is the only intentional
native byte change. ZIP alignment alone does not establish support for
Android devices with 16 KB memory pages.
