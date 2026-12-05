# Building

You need:

- Android SDK build-tools (aapt2, d8, zipalign, apksigner)
- Android SDK platform (android-34)
- JDK 17
- A keystore (any; create your own for releases)

The launcher is a single `Activity` plus a `.pck` patcher. No Gradle required.

## 1. Prepare the base APK

Use the Godot 4.1 Android export of the game (the one that already contains the
arm64 `libgodot_android.so` and the GDExtension `.so` modules) as the base:

```bash
apktool d -s -o base base.apk
```

## 2. Drop in the launcher assets

```bash
cp patch_bundle.zip base/assets/
cp ru_patch.zip  base/assets/   # optional, see below
```

`patch_bundle.zip` is built from `patches/` and contains **no game code**:
only line numbers with the lines this project adds, our own GDExtension
manifests, and a binary delta for `project.binary`. The launcher applies it to
the user's own `.pck` on first run.

Rebuild the bundle after editing `patches/`:

```bash
cd patches && zip -qr ../patch_bundle.zip hunks files project.binary.bdelta
```

`ru_patch.zip` is the optional Russian translation and is **not** committed —
build it from your own translated files if you want that feature.

## 3. Add the launcher

```bash
mkdir -p base/smali_classes3
javac --release 11 -classpath "$ANDROID_JAR" -d out \
    src/launcher/LauncherActivity.java src/launcher/PckPatcher.java
d8 --lib "$ANDROID_JAR" --min-api 21 --output dex out/com/polychroma/untilthen/*.class
```

Put the resulting `classes.dex` into the APK as an extra dex
(`classes3.dex` when the base already has `classes.dex` and `classes2.dex`).

Point the launcher activity at `com.polychroma.untilthen.LauncherActivity` in
`AndroidManifest.xml` and run it in its own process:

```xml
<activity android:name="com.polychroma.untilthen.LauncherActivity"
          android:process=":launcher"
          android:exported="true"
          android:screenOrientation="landscape"
          android:theme="@android:style/Theme.DeviceDefault.NoActionBar.Fullscreen"/>
```

## 4. Replace the command line

`base/assets/_cl_` is a Godot command-line file: a `uint32` count followed by
length-prefixed strings. Point `--main-pack` at the app's private storage:

```python
import struct
args = [b"--use_immersive", b"--main-pack",
        b"/data/user/0/com.polychroma.untilthen/files/UntilThen.pck",
        b"--rendering-method", b"mobile"]
out = struct.pack("<I", len(args))
for a in args:
    out += struct.pack("<I", len(a)) + a
open("base/assets/_cl_", "wb").write(out)
```

## 5. Build and sign

```bash
apktool b -o unsigned.apk base
zipalign -f 4 unsigned.apk aligned.apk
apksigner sign --ks my.keystore --ks-pass pass:android \
    --key-pass pass:android --out UntilThen-Loader.apk aligned.apk
```

## Notes

- `source.properties` / `project.binary` come from the base export; do not edit
  them.
- The pck patcher only replaces entries that already exist in the archive and
  appends new bytes 16-byte aligned, matching Godot's own layout.
- Release builds should use your own keystore, never the debug one.
