package com.polychroma.untilthen;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;

/**
 * Launcher for Until Then.
 *
 * First run: the user picks their own UntilThen.pck (from a copy of the game
 * they own), it is copied into app storage, they choose whether to embed the
 * Russian translation, and then the Godot engine is started on that copy.
 *
 * No game data is bundled in this APK. The pack is supplied by the user.
 */
public class LauncherActivity extends Activity {

    public static final String PCK_NAME = "UntilThen.pck";
    public static final String MOD_ZIP_ASSET = "patch_bundle.zip";
    public static final String RU_ZIP_ASSET = "ru_patch.zip";

    private static final int REQ_PICK = 1001;
    private static final int MAGIC_GDPC = 0x43504447; // 'GDPC' LE
    private static final long MIN_PCK_BYTES = 100L * 1024 * 1024;
    private static final String PREFS = "launcher";
    private static final String KEY_URI = "pck_uri";
    private static final String KEY_RU = "ru_applied";     // 0 = no, 1 = yes
    private static final String KEY_STEAM = "pck_steam_md5";

    private boolean launchedGame = false;
    private boolean resumedOnce = false;
    private volatile boolean busy = false;
    private volatile boolean cancelRequested = false;
    private volatile boolean ruChoiceMade = false;

    private LinearLayout root;
    private TextView title;
    private TextView status;
    private ProgressBar bar;
    private Button action;

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        int pad = dp(28);
        root.setPadding(pad, pad, pad, pad);

        title = new TextView(this);
        title.setText("Until Then");
        title.setTextColor(Color.WHITE);
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#C8C8C8"));
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        blp.topMargin = pad / 2;
        blp.bottomMargin = pad / 2;
        root.addView(bar, blp);

        action = new Button(this);
        action.setText("Select UntilThen.pck");
        action.setOnClickListener(v -> {
            if (busy) {
                cancelRequested = true;
                status.setText("Cancelling…");
            } else {
                pickPack();
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = pad / 2;
        root.addView(action, alp);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (launchedGame) {
            finish();
            return;
        }
        if (busy) {
            return;
        }
        if (getPackFile().isFile()) {
            warmUpThenStart();
            return;
        }
        if (resumedOnce) {
            return;
        }
        resumedOnce = true;

        File part = new File(getFilesDir(), PCK_NAME + ".part");
        String savedUri = prefs().getString(KEY_URI, null);
        if (part.isFile() && part.length() > 0 && savedUri != null) {
            status.setText("Found an unfinished copy (" + mb(part.length()) + ").");
            action.setText("Resume copying");
            action.setOnClickListener(v -> {
                action.setOnClickListener(null);
                startCopy(Uri.parse(savedUri));
            });
        } else {
            status.setText("You need UntilThen.pck from your own copy of the game.\n"
                    + "Steam -> Manage -> Browse local files.");
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private File getPackFile() {
        return new File(getFilesDir(), PCK_NAME);
    }

    private File getAssetZip(String asset) {
        return new File(getCacheDir(), asset);
    }

    private File extractAsset(String asset) throws IOException {
        File out = new File(getCacheDir(), asset);
        try (java.io.InputStream in = getAssets().open(asset);
             FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelRequested) {
                    throw new IOException("cancelled");
                }
                fos.write(buf, 0, n);
            }
        }
        return out;
    }

    private int patchWith(File zip, String label) throws IOException {
        return patchWith(zip, label, false);
    }

    private int patchWith(File zip, String label, boolean isPatchBundle)
            throws IOException {
        PckPatcher patcher = new PckPatcher(getPackFile());
        try {
            if (isPatchBundle) {
                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
                    return PatchApplier.apply(zf, patcher, new PckPatcher.Progress() {
                        @Override
                        public void onProgress(int done, int total, String name) {
                            ui.post(() -> {
                                bar.setProgress(done * 1000 / Math.max(total, 1));
                                status.setText(label + ": " + done + " of " + total);
                            });
                        }

                        @Override
                        public boolean isCancelled() {
                            return cancelRequested;
                        }
                    });
                }
            }
            return patcher.patchFromZip(zip, new PckPatcher.Progress() {
                @Override
                public void onProgress(int done, int total, String name) {
                    if (done % 20 == 0 || done == total) {
                        ui.post(() -> {
                            bar.setProgress(done * 1000 / Math.max(total, 1));
                            status.setText(label + ": " + done + " of " + total);
                        });
                    }
                }

                @Override
                public boolean isCancelled() {
                    return cancelRequested;
                }
            });
        } finally {
            patcher.close();
        }
    }

    private void pickPack() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable t) {
            showError("Could not open the file picker: " + t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            status.setText("No file selected.");
            return;
        }
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        prefs().edit().putString(KEY_URI, uri.toString()).apply();
        startCopy(uri);
    }

    private void startCopy(Uri uri) {
        File tmp = new File(getFilesDir(), PCK_NAME + ".part");
        status.setText(tmp.isFile() && tmp.length() > 0
                ? "Resuming from " + mb(tmp.length()) + "…"
                : "Checking file…");
        action.setText("Cancel");
        busy = true;
        cancelRequested = false;
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        new Thread(() -> copyWorker(uri)).start();
    }

    private void copyWorker(Uri uri) {
        final File tmp = new File(getFilesDir(), PCK_NAME + ".part");
        final File dst = getPackFile();

        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                throw new IOException("could not open the selected file");
            }
            long size;
            try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
                 FileChannel src = in.getChannel()) {
                size = src.size();
                if (size <= 0) {
                    throw new IOException("the provider does not report the file size");
                }
                if (size < MIN_PCK_BYTES) {
                    throw new IOException("file is too small: " + mb(size));
                }

                long done = tmp.isFile() ? tmp.length() : 0;
                boolean append = done > 0 && done <= size;
                if (!append) {
                    done = 0;
                }

                try (FileOutputStream out = new FileOutputStream(tmp, append);
                     FileChannel dch = out.getChannel()) {
                    if (append) {
                        dch.position(done);
                    }
                    src.position(done);
                    long lastReport = 0;
                    final long total = size;
                    while (done < size) {
                        if (cancelRequested) {
                            throw new IOException("cancelled");
                        }
                        long moved = src.transferTo(done, Math.min(8L << 20, size - done), dch);
                        if (moved <= 0) {
                            break;
                        }
                        done += moved;
                        long now = System.currentTimeMillis();
                        if (now - lastReport > 250) {
                            lastReport = now;
                            final long d = done;
                            ui.post(() -> {
                                bar.setProgress((int) (d * 1000 / total));
                                status.setText("Copying: " + mb(d) + " of " + mb(total)
                                        + "  (" + (d * 100 / total) + "%)");
                            });
                        }
                    }
                    out.flush();
                    out.getFD().sync();
                    if (done < size) {
                        throw new IOException("copied " + mb(done) + " of " + mb(size));
                    }
                }
            } finally {
                pfd.close();
            }

            int magic = 0;
            try (FileInputStream chk = new FileInputStream(tmp)) {
                byte[] h = new byte[4];
                if (chk.read(h) == 4) {
                    magic = (h[0] & 0xff) | ((h[1] & 0xff) << 8)
                            | ((h[2] & 0xff) << 16) | ((h[3] & 0xff) << 24);
                }
            }
            if (magic != MAGIC_GDPC) {
                tmp.delete();
                throw new IOException("this is not a Godot .pck file. Pick UntilThen.pck "
                        + "from the game folder.");
            }
            if (dst.exists() && !dst.delete()) {
                throw new IOException("could not replace the old pck");
            }
            if (!tmp.renameTo(dst)) {
                throw new IOException("could not save the pck");
            }

            ui.post(() -> {
                bar.setProgress(0);
                status.setText("Installing Android mods…");
                new Thread(this::installMods).start();
            });
        } catch (Throwable t) {
            final String msg = (t.getMessage() == null) ? t.toString() : t.getMessage();
            if (cancelRequested) {
                tmp.delete();
                cancelRequested = false;
            }
            ui.post(() -> {
                busy = false;
                bar.setVisibility(View.GONE);
                status.setText("Error: " + msg);
                action.setText("Choose another file");
                action.setOnClickListener(v -> pickPack());
            });
        }
    }

    // ------------------------------------------------------------ russian

    private void askRussian() {
        if (ruChoiceMade) {
            return;
        }
        ruChoiceMade = true;

        if (!hasAsset(RU_ZIP_ASSET)) {
            startGame();
            return;
        }

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("Russian translation");
        b.setMessage("Embed the Russian translation into the game?\n\n"
                + "It replaces dialogue, UI and text with Russian.\n"
                + "The original English data stays in the file, "
                + "but the game will display Russian.");
        b.setCancelable(false);
        b.setPositiveButton("Embed Russian", (d, w) -> {
            prefs().edit().putInt(KEY_RU, 1).apply();
            startRuPatch();
        });
        b.setNegativeButton("Keep English", (d, w) -> {
            prefs().edit().putInt(KEY_RU, 0).apply();
            startGame();
        });
        b.show();
    }

    private boolean hasRussianPatch() {
        try {
            getAssets().open(RU_ZIP_ASSET).close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Always applied: Android-only scripts (touch overlay, input, fixes). */
    private void installMods() {
        busy = true;
        cancelRequested = false;
        try {
            if (!hasAsset(MOD_ZIP_ASSET)) {
                ui.post(this::askRussian);
                return;
            }
            File zip = extractAsset(MOD_ZIP_ASSET);
            int n = patchWith(zip, "Android mods", true);
            zip.delete();
            if (n == 0) {
                throw new IOException("mods do not match this game version");
            }
            ui.post(this::askRussian);
        } catch (Throwable t) {
            final String msg = (t.getMessage() == null) ? t.toString() : t.getMessage();
            ui.post(() -> {
                busy = false;
                bar.setVisibility(View.GONE);
                showError("Could not apply Android mods: " + msg);
                askRussian();
            });
        }
    }

    private boolean hasAsset(String asset) {
        try {
            getAssets().open(asset).close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Optional: Russian translation data. */
    private void startRuPatch() {
        busy = true;
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        action.setText("Cancel");
        action.setOnClickListener(v -> cancelRequested = true);
        status.setText("Preparing translation…");

        new Thread(() -> {
            try {
                File zip = extractAsset(RU_ZIP_ASSET);
                int replaced = patchWith(zip, "Russian translation");
                zip.delete();
                if (cancelRequested) {
                    throw new IOException("cancelled");
                }
                if (replaced == 0) {
                    throw new IOException("the translation files do not match this game version");
                }
                ui.post(() -> {
                    busy = false;
                    startGame();
                });
            } catch (Throwable t) {
                final String msg = (t.getMessage() == null) ? t.toString() : t.getMessage();
                ui.post(() -> {
                    busy = false;
                    bar.setVisibility(View.GONE);
                    new AlertDialog.Builder(this)
                            .setTitle("Could not embed the translation")
                            .setMessage(msg + "\n\nThe game will start in English.")
                            .setPositiveButton("OK", (d, w) -> startGame())
                            .setCancelable(false)
                            .show();
                });
            }
        }).start();
    }

    // --------------------------------------------------------------- launch

    /**
     * The first launch after install blocks the UI thread inside
     * GodotLib.setup() (native library relocation + reading the 3 GB pack),
     * which is long enough for Android to raise an ANR dialog.
     *
     * Warm the native library and the pack in a background thread first, with
     * a visible progress screen, so the engine's own setup finishes quickly.
     */
    private void warmUpThenStart() {
        if (launchedGame || busy) {
            return;
        }
        busy = true;
        cancelRequested = false;
        status.setText("Preparing engine support files…");
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        action.setText("Please wait");
        action.setOnClickListener(null);

        new Thread(() -> {
            // 1. Native library: primes ELF relocation / page cache.
            ui.post(() -> {
                bar.setProgress(50);
                status.setText("Preparing engine…");
            });
            try {
                System.loadLibrary("godot_android");
            } catch (Throwable ignored) {
            }

            // 2. Pack: primes the kernel page cache for the 3 GB archive.
            File pack = getPackFile();
            long size = pack.length();
            if (size > 0) {
                try (FileInputStream in = new FileInputStream(pack);
                     FileChannel ch = in.getChannel()) {
                    java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocateDirect(8 << 20);
                    long done = 0, lastReport = 0;
                    while (done < size) {
                        buf.clear();
                        int n = ch.read(buf);
                        if (n <= 0) {
                            break;
                        }
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastReport > 200) {
                            lastReport = now;
                            final long d = done;
                            ui.post(() -> {
                                bar.setProgress(500 + (int) (d * 499 / size));
                                status.setText("Loading game data… " + (d * 100 / size) + "%");
                            });
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            ui.post(() -> {
                bar.setProgress(1000);
                status.setText("Starting…");
                busy = false;
                // Let the window drop focus before the engine blocks the thread.
                startGame();
            });
        }).start();
    }

    private void startGame() {
        if (launchedGame) {
            return;
        }
        launchedGame = true;
        try {
            Intent gameIntent = new Intent();
            gameIntent.setClassName(getPackageName(), "com.godot.game.GodotApp");
            startActivity(gameIntent);
            overridePendingTransition(0, 0);
            finish();
        } catch (Throwable t) {
            launchedGame = false;
            showError("Engine launch failed: " + t);
        }
    }

    private void showError(String msg) {
        new AlertDialog.Builder(this)
                .setTitle("Error")
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private String mb(long bytes) {
        return String.format(java.util.Locale.US, "%.0f MB", bytes / 1048576.0);
    }
}
