package com.polychroma.untilthen;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.*;

/** Owns import/installation in :launcher; game data is always supplied by its owner. */
public final class LauncherActivity extends Activity {
  public static final String PCK_NAME = "UntilThen.pck",
      MOD_ZIP_ASSET = "patch_bundle.zip",
      RU_ZIP_ASSET = "ru_patch.zip";
  private static final int PICK = 1001,
      IMPORT_SAVE = 1002,
      EXPORT_SAVE = 1003,
      EXPORT_PREVIOUS = 1004;
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static volatile LauncherActivity active;
  private static volatile boolean running, initialized, cancelled;
  private static volatile boolean cancellableWork;
  private static volatile boolean packReady;
  private static volatile String phase = "idle",
      message = "Select UntilThen.pck from your PC copy of the game.";
  private static volatile int progress = -1;
  private TextView status;
  private ProgressBar bar;
  private Button action, choose, dataOptions;
  private AlertDialog languageDialog;
  private boolean launched;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    active = this;
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    buildUi();
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    active = this;
    if (!supportedDevice()) {
      update("unsupported", "This build requires Android 7.0+ and Vulkan 1.0 support.", -1);
      return;
    }
    render();
    if (!initialized && !running) {
      initialized = true;
      work(this::bootstrap);
    }
  }

  @Override
  protected void onDestroy() {
    if (active == this) active = null;
    if (languageDialog != null) languageDialog.dismiss();
    super.onDestroy();
  }

  private Context app() {
    return getApplicationContext();
  }

  private File pack() {
    return new File(getFilesDir(), PCK_NAME);
  }

  private File part() {
    return new File(getFilesDir(), PCK_NAME + ".part");
  }

  private void buildUi() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setGravity(Gravity.CENTER);
    root.setPadding(40, 24, 40, 24);
    root.setBackgroundColor(Color.BLACK);
    TextView title = new TextView(this);
    title.setText("Until Then");
    title.setTextSize(30);
    title.setTextColor(Color.WHITE);
    root.addView(title);
    status = new TextView(this);
    status.setTextColor(Color.LTGRAY);
    status.setGravity(Gravity.CENTER);
    status.setPadding(0, 20, 0, 20);
    root.addView(status, new LinearLayout.LayoutParams(-1, -2));
    bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(1000);
    root.addView(bar, new LinearLayout.LayoutParams(-1, 18));
    action = new Button(this);
    root.addView(action, new LinearLayout.LayoutParams(-1, -2));
    choose = new Button(this);
    choose.setText("Choose another PCK");
    choose.setOnClickListener(v -> pick());
    root.addView(choose, new LinearLayout.LayoutParams(-1, -2));
    dataOptions = new Button(this);
    dataOptions.setText("Saves & settings / Сохранения");
    dataOptions.setOnClickListener(v -> backupMenu());
    root.addView(dataOptions, new LinearLayout.LayoutParams(-1, -2));
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.addView(root);
    setContentView(scroll);
  }

  private static void update(String next, String text, int value) {
    phase = next;
    message = text;
    progress = value;
    UI.post(
        () -> {
          LauncherActivity a = active;
          if (a != null && !a.isFinishing()) a.render();
        });
  }

  private void render() {
    status.setText(message);
    dataOptions.setEnabled(!running);
    bar.setVisibility(running ? View.VISIBLE : View.GONE);
    bar.setIndeterminate(progress < 0);
    if (progress >= 0) bar.setProgress(progress);
    choose.setVisibility(
        !running && !phase.equals("language") && !phase.equals("ready") ? View.VISIBLE : View.GONE);
    action.setEnabled(true);
    if (phase.equals("unsupported")) {
      choose.setVisibility(View.GONE);
      action.setText("Unsupported device");
      action.setEnabled(false);
      return;
    }
    if (running) {
      action.setText(cancellableWork ? "Cancel" : "Working…");
      action.setEnabled(cancellableWork);
      action.setOnClickListener(
          v -> {
            cancelled = true;
            action.setEnabled(false);
            status.setText("Cancelling safely…");
          });
    } else if (phase.equals("ready")) {
      action.setText("Start game");
      action.setOnClickListener(v -> startGame());
    } else if (phase.equals("language")) {
      action.setText("Select language");
      action.setOnClickListener(v -> askRussian());
      askRussian();
    } else {
      String uri = getSharedPreferences("launcher", MODE_PRIVATE).getString("pck_uri", null);
      boolean complete = PackImporter.complete(part()), resume = part().isFile() && uri != null;
      action.setText(
          complete
              ? "Retry installation"
              : resume
                  ? "Resume importing"
                  : pack().isFile() ? "Retry installation" : "Select UntilThen.pck");
      action.setOnClickListener(
          v -> {
            if (complete) {
              Context c = app();
              File p = part();
              work(() -> install(c, p, false));
            } else if (resume) copy(Uri.parse(uri));
            else if (pack().isFile()) work(this::bootstrap);
            else pick();
          });
    }
  }

  private interface Job {
    void run() throws Exception;
  }

  private static synchronized void work(Job job) {
    work(job, true);
  }

  private static synchronized void work(Job job, boolean allowCancel) {
    if (running) return;
    running = true;
    cancellableWork = allowCancel;
    cancelled = false;
    update("working", "Checking game files…", -1);
    new Thread(
            () -> {
              try {
                job.run();
              } catch (Throwable ex) {
                String text = ex.getMessage();
                update("error", text == null ? ex.toString() : text, -1);
              } finally {
                running = false;
                UI.post(
                    () -> {
                      LauncherActivity a = active;
                      if (a != null) a.render();
                    });
              }
            },
            "UntilThen installer")
        .start();
  }

  private void bootstrap() throws Exception {
    packReady = false;
    stopEngine(app());
    SaveTransfer.recover(getFilesDir());
    PackFiles.recover(part(), pack());
    PckPatcher.recover(part(), PatchApplier.stateFile(part()));
    if (PatchApplier.stateFile(part()).isFile()) {
      install(app(), part(), false);
    } else if (pack().isFile()) {
      install(app(), pack(), false);
    } else
      update(
          "idle",
          part().isFile()
              ? "An unfinished import can be resumed."
              : "Select UntilThen.pck from your PC copy of the game.",
          -1);
  }

  private void pick() {
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.setType("*/*");
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    try {
      startActivityForResult(i, PICK);
    } catch (Exception ex) {
      update("error", "Cannot open file picker: " + ex.getMessage(), -1);
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    if (request == IMPORT_SAVE) {
      new AlertDialog.Builder(this)
          .setTitle("Import saves & settings / Импорт")
          .setMessage(
              "This closes the game and replaces saves, settings, controls and scene state. A"
                  + " backup of the current data is kept before replacement. The PCK is not"
                  + " changed.\n\n"
                  + "Игра будет закрыта. Текущие сохранения и настройки заменятся; перед этим будет"
                  + " создана резервная копия.")
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton("Import / Импорт", (d, w) -> transferSaves(uri, IMPORT_SAVE))
          .show();
      return;
    }
    if (request == EXPORT_SAVE || request == EXPORT_PREVIOUS) {
      transferSaves(uri, request);
      return;
    }
    if (request != PICK) return;
    try {
      getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (SecurityException ignored) {
    }
    getSharedPreferences("launcher", MODE_PRIVATE)
        .edit()
        .putString("pck_uri", uri.toString())
        .apply();
    copy(uri);
  }

  private void backupMenu() {
    new AlertDialog.Builder(this)
        .setTitle("Saves & settings / Сохранения")
        .setItems(
            new String[] {
              "Import backup ZIP / Импорт ZIP",
              "Export backup ZIP / Экспорт ZIP",
              "Export previous backup / Копия до импорта",
              "About migration / О переносе"
            },
            (d, which) -> {
              if (which == 3) {
                new AlertDialog.Builder(this)
                    .setTitle("Migration / Перенос")
                    .setMessage(
                        "No root is needed. Import this loader's backup ZIP, or ZIP the contents of"
                            + " your PC save folder with savegame.res at the archive root."
                            + " Settings, controls and store/ scene state are supported. PCK and"
                            + " caches are excluded.\n\n"
                            + "The old v1.0 Android app has no export function and Android prevents"
                            + " access to its private saves. Installing this app does not"
                            + " automatically transfer them. Keep the old app until you have a"
                            + " usable backup.\n\n"
                            + "Root не нужен. Импортируйте резервный ZIP или ZIP содержимого папки"
                            + " сохранений ПК (savegame.res в корне архива). Автоматический доступ"
                            + " к закрытым данным старого APK невозможен.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
              } else {
                int request = which == 0 ? IMPORT_SAVE : which == 1 ? EXPORT_SAVE : EXPORT_PREVIOUS;
                if (request == EXPORT_PREVIOUS
                    && SaveTransfer.latestBackup(getFilesDir()) == null) {
                  Toast.makeText(
                          this,
                          "No previous import backup / Пока нет копии до импорта",
                          Toast.LENGTH_LONG)
                      .show();
                  return;
                }
                Intent intent =
                    new Intent(
                        request == IMPORT_SAVE
                            ? Intent.ACTION_OPEN_DOCUMENT
                            : Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(request == IMPORT_SAVE ? "*/*" : "application/zip");
                if (request != IMPORT_SAVE)
                  intent.putExtra(
                      Intent.EXTRA_TITLE,
                      "UntilThen-"
                          + (request == EXPORT_PREVIOUS ? "before-import-" : "backup-")
                          + System.currentTimeMillis()
                          + ".zip");
                try {
                  startActivityForResult(intent, request);
                } catch (Exception ex) {
                  update("error", "Cannot open file picker: " + ex.getMessage(), -1);
                }
              }
            })
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }

  private static void stopEngine(Context context) {
    ActivityManager manager = (ActivityManager) context.getSystemService(ACTIVITY_SERVICE);
    if (manager == null) return;
    java.util.List<ActivityManager.RunningAppProcessInfo> processes =
        manager.getRunningAppProcesses();
    if (processes == null) return;
    for (ActivityManager.RunningAppProcessInfo process : processes) {
      if (process.uid == android.os.Process.myUid()
          && process.pid != android.os.Process.myPid()
          && (process.processName.equals(context.getPackageName())
              || process.processName.equals(context.getPackageName() + ":phoenix"))) {
        android.os.Process.killProcess(process.pid);
      }
    }
  }

  private void transferSaves(Uri uri, int operation) {
    Context context = app();
    work(
        () -> {
          stopEngine(context);
          File root = context.getFilesDir();
          SaveTransfer.recover(root);
          if (operation == IMPORT_SAVE) {
            update("saves", "Checking and importing saves… / Импорт сохранений…", -1);
            int count;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
              if (input == null) throw new IOException("Cannot open backup.");
              count = SaveTransfer.importData(root, input);
            }
            update(
                packReady ? "ready" : "idle",
                "Imported "
                    + count
                    + " user files. / Данные перенесены. "
                    + (packReady ? "Start game when ready." : "Now select your original PCK."),
                1000);
          } else {
            update("saves", "Exporting saves… / Экспорт сохранений…", -1);
            try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
              if (output == null) throw new IOException("Cannot create backup.");
              if (operation == EXPORT_PREVIOUS) {
                File previous = SaveTransfer.latestBackup(root);
                if (previous == null) throw new IOException("No previous backup.");
                try (InputStream input = new FileInputStream(previous)) {
                  byte[] buffer = new byte[32768];
                  int n;
                  while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
                }
              } else SaveTransfer.exportData(root, output);
            }
            update(
                packReady ? "ready" : "idle",
                "Backup exported. / Резервная копия сохранена.",
                1000);
          }
        },
        false);
  }

  private void copy(Uri uri) {
    Context context = app();
    File target = part();
    work(
        () -> {
          long reported = -1;
          PckPatcher.recover(target, PatchApplier.stateFile(target));
          File previousState = PatchApplier.stateFile(target);
          if (previousState.exists() && !previousState.delete())
            throw new IOException("Cannot reset previous import state.");
          try (Cursor c =
              context
                  .getContentResolver()
                  .query(uri, new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) reported = c.getLong(0);
          } catch (Exception ignored) {
          }
          final long length = reported;
          PackImporter.copy(
              new PackImporter.Source() {
                public InputStream open() throws IOException {
                  InputStream in = context.getContentResolver().openInputStream(uri);
                  if (in == null) throw new IOException("Cannot open the selected PCK.");
                  return in;
                }

                public String identity() {
                  return uri.toString();
                }

                public long size() {
                  return length;
                }
              },
              target,
              new PackImporter.Progress() {
                private long last;

                public boolean cancelled() {
                  return cancelled;
                }

                public void update(long done, long total, boolean verifying) {
                  long now = System.currentTimeMillis();
                  if (now - last < 200) return;
                  last = now;
                  LauncherActivity.update(
                      "copy",
                      (verifying ? "Verifying previous copy: " : "Copying: ")
                          + (done / 1048576)
                          + " MB"
                          + (total > 0 ? " / " + (total / 1048576) + " MB" : ""),
                      total > 0 ? (int) (done * 1000 / total) : -1);
                }
              });
          if (target.length() < 100L * 1024 * 1024)
            throw new IOException("The selected PCK is too small for Until Then.");
          if (hasAsset(context, RU_ZIP_ASSET))
            update("language", "Choose the language for this imported copy.", -1);
          else install(context, target, false);
        });
  }

  private void askRussian() {
    if (languageDialog != null && languageDialog.isShowing()) return;
    languageDialog =
        new AlertDialog.Builder(this)
            .setTitle("Russian translation")
            .setMessage("Apply the optional bundled Russian translation?")
            .setCancelable(false)
            .setPositiveButton(
                "Russian",
                (d, w) -> {
                  Context c = app();
                  File p = part();
                  work(() -> install(c, p, true));
                })
            .setNegativeButton(
                "Original language",
                (d, w) -> {
                  Context c = app();
                  File p = part();
                  work(() -> install(c, p, false));
                })
            .create();
    languageDialog.show();
  }

  private static boolean hasAsset(Context c, String name) {
    try (InputStream in = c.getAssets().open(name)) {
      return true;
    } catch (IOException ex) {
      return false;
    }
  }

  private static File asset(Context context, String name) throws IOException {
    File out = new File(context.getCacheDir(), name);
    try (InputStream in = context.getAssets().open(name);
        FileOutputStream stream = new FileOutputStream(out)) {
      byte[] buffer = new byte[65536];
      int n;
      while ((n = in.read(buffer)) != -1) {
        if (cancelled) throw new InterruptedIOException("Installation cancelled.");
        stream.write(buffer, 0, n);
      }
      stream.getFD().sync();
    }
    return out;
  }

  private static void install(Context context, File file, boolean russian) throws Exception {
    packReady = false;
    update("install", "Checking Android patches…", -1);
    File mods = asset(context, MOD_ZIP_ASSET), ru = russian ? asset(context, RU_ZIP_ASSET) : null;
    try {
      PatchApplier.install(
          file,
          mods,
          ru,
          new PckPatcher.Progress() {
            private long last;

            public boolean isCancelled() {
              return cancelled;
            }

            public void onProgress(int done, int total, String name) {
              long now = System.currentTimeMillis();
              if (now - last < 150 && done != total) return;
              last = now;
              update("install", name, done * 1000 / Math.max(1, total));
            }
          });
      File destination = new File(context.getFilesDir(), PCK_NAME);
      if (!file.equals(destination)) PackFiles.publish(file, destination);
      if (russian)
        context
            .getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit()
            .putInt("ru_applied", 1)
            .apply();
      packReady = true;
      update("ready", "Game files are ready.", 1000);
    } finally {
      mods.delete();
      if (ru != null) ru.delete();
    }
  }

  private boolean supportedDevice() {
    return Build.VERSION.SDK_INT >= 24
        && getPackageManager().hasSystemFeature("android.hardware.vulkan.version", 0x400003);
  }

  private void startGame() {
    if (launched || running || !packReady || !phase.equals("ready")) return;
    if (!supportedDevice()) {
      update("error", "This build requires Android 7.0+ and Vulkan 1.0 support.", -1);
      return;
    }
    try {
      launched = true;
      Intent intent = new Intent();
      intent.setClassName(getPackageName(), "com.godot.game.GodotApp");
      startActivity(intent);
      finish();
    } catch (Exception ex) {
      launched = false;
      update("error", "Engine launch failed: " + ex.getMessage(), -1);
    }
  }
}
