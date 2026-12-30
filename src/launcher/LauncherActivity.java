package com.polychroma.untilthen;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.*;

/** Pure OLED minimalist launcher for Until Then Android Port. */
public final class LauncherActivity extends Activity {
  public static final String PCK_NAME = "UntilThen.pck",
      MOD_ZIP_ASSET = "patch_bundle.zip",
      RU_ZIP_ASSET = "ru_patch.zip";
  private static final int PICK = 1001,
      IMPORT_SAVE = 1002,
      EXPORT_SAVE = 1003,
      EXPORT_PREVIOUS = 1004,
      PICK_DRIVER = 1005,
      PICK_LOCALIZATION = 1006;

  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static volatile LauncherActivity active;
  private static volatile boolean running, initialized, cancelled;
  private static volatile boolean cancellableWork;
  private static volatile boolean packReady;
  private static volatile String phase = "idle",
      message = "Select UntilThen.pck from your PC copy of the game.";
  private static volatile int progress = -1;

  private TextView statusText, rowPerfText, rowDriverText, rowLocText;
  private OledWidgets.OledProgressBar progressBar;
  private LinearLayout actionPill;
  private OledWidgets.IconView actionIcon;
  private TextView actionLabel;
  private View tileSettings, tileDriver, tileLoc, tileFiles;
  private AlertDialog languageDialog;
  private PortSettingsUi settingsUi;
  private boolean launched;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    active = this;
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    if (getWindow() != null) {
      getWindow().setBackgroundDrawable(OledWidgets.rect(this, OledWidgets.BLACK, 0, 0));
    }
    buildUi();
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    active = this;
    if (!supportedDevice()) {
      update("unsupported", "Requires Android 7.0+ and Vulkan 1.0 support.", -1);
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
    if (settingsUi != null) settingsUi.dismiss();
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

  private int d(float v) {
    return OledWidgets.dp(this, v);
  }

  private void buildUi() {
    // Full-bleed pure #000000 OLED landscape layout
    LinearLayout screen = new LinearLayout(this);
    screen.setOrientation(LinearLayout.HORIZONTAL);
    screen.setGravity(Gravity.CENTER);
    screen.setBackgroundColor(OledWidgets.BLACK);
    screen.setPadding(d(40), d(24), d(40), d(24));

    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.HORIZONTAL);
    content.setGravity(Gravity.CENTER_VERTICAL);

    // ==================== LEFT COLUMN (Hero + Status + Launch CTA) ====================
    LinearLayout left = new LinearLayout(this);
    left.setOrientation(LinearLayout.VERTICAL);
    left.setGravity(Gravity.CENTER_VERTICAL);
    left.setPadding(0, 0, d(36), 0);

    // Twilight gradient bar + version pill
    LinearLayout topRow = new LinearLayout(this);
    topRow.setOrientation(LinearLayout.HORIZONTAL);
    topRow.setGravity(Gravity.CENTER_VERTICAL);

    View accentBar = OledWidgets.twilightBar(this);
    LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(d(50), d(4));
    ablp.rightMargin = d(12);
    topRow.addView(accentBar, ablp);

    TextView badge = new TextView(this);
    badge.setText("ANDROID PORT · v1.8");
    badge.setTextColor(OledWidgets.TEXT_SECONDARY);
    badge.setTextSize(10.5f);
    badge.setLetterSpacing(0.08f);
    badge.setTypeface(Typeface.DEFAULT_BOLD);
    badge.setBackground(OledWidgets.rect(this, OledWidgets.SURFACE, OledWidgets.BORDER_STRONG, 14));
    badge.setPadding(d(12), d(4), d(12), d(4));
    topRow.addView(badge);

    LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(-1, -2);
    trlp.bottomMargin = d(14);
    left.addView(topRow, trlp);

    // Hero title
    TextView title = new TextView(this);
    title.setText("UNTIL THEN");
    title.setTextColor(OledWidgets.WHITE);
    title.setTextSize(34);
    title.setLetterSpacing(0.03f);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(-1, -2);
    ttlp.bottomMargin = d(20);
    left.addView(title, ttlp);

    // Three minimalist status rows with colored dots & hairlines
    rowPerfText = addStatusRow(left, OledWidgets.DOT_AMBER, () -> openPortSettings(PortSettingsUi.TAB_PERFORMANCE));
    left.addView(OledWidgets.hairlineH(this));
    rowDriverText = addStatusRow(left, OledWidgets.DOT_INDIGO, () -> openPortSettings(PortSettingsUi.TAB_DRIVER));
    left.addView(OledWidgets.hairlineH(this));
    rowLocText = addStatusRow(left, OledWidgets.WHITE, () -> openPortSettings(PortSettingsUi.TAB_LOCALIZATION));

    // Subtle status text + slim progress bar (shown only when working/error/idle)
    statusText = new TextView(this);
    statusText.setTextColor(OledWidgets.TEXT_SECONDARY);
    statusText.setTextSize(12);
    statusText.setPadding(0, d(12), 0, d(6));
    left.addView(statusText, new LinearLayout.LayoutParams(-1, -2));

    progressBar = new OledWidgets.OledProgressBar(this);
    LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, d(3));
    pblp.bottomMargin = d(12);
    left.addView(progressBar, pblp);

    // Primary white pill CTA ("Launch Game")
    actionPill = new LinearLayout(this);
    actionPill.setOrientation(LinearLayout.HORIZONTAL);
    actionPill.setGravity(Gravity.CENTER);
    actionPill.setBackground(OledWidgets.rect(this, OledWidgets.WHITE, 0, 24));
    actionPill.setPadding(d(24), d(12), d(28), d(12));
    actionPill.setClickable(true);

    actionIcon = new OledWidgets.IconView(this, OledWidgets.ICON_PLAY, OledWidgets.BLACK);
    LinearLayout.LayoutParams ailp = new LinearLayout.LayoutParams(d(16), d(16));
    ailp.rightMargin = d(9);
    actionPill.addView(actionIcon, ailp);

    actionLabel = new TextView(this);
    actionLabel.setText("Launch Game");
    actionLabel.setTextColor(OledWidgets.BLACK);
    actionLabel.setTextSize(14.5f);
    actionLabel.setTypeface(Typeface.DEFAULT_BOLD);
    actionPill.addView(actionLabel);

    LinearLayout.LayoutParams aplp = new LinearLayout.LayoutParams(-2, d(46));
    aplp.topMargin = d(10);
    left.addView(actionPill, aplp);

    content.addView(left, new LinearLayout.LayoutParams(0, -2, 0.50f));

    // ==================== RIGHT COLUMN (2x2 Flat OLED Tiles) ====================
    LinearLayout right = new LinearLayout(this);
    right.setOrientation(LinearLayout.VERTICAL);
    right.setGravity(Gravity.CENTER_VERTICAL);

    LinearLayout tileRow1 = new LinearLayout(this);
    tileRow1.setOrientation(LinearLayout.HORIZONTAL);
    tileSettings =
        makeTile(
            OledWidgets.ICON_SLIDERS,
            "Port Settings",
            "Renderer, scale, optimizers",
            () -> openPortSettings(PortSettingsUi.TAB_PERFORMANCE));
    tileDriver =
        makeTile(
            OledWidgets.ICON_CHIP,
            "GPU Driver",
            "Vulkan, Turnip, Turbo",
            () -> openPortSettings(PortSettingsUi.TAB_DRIVER));
    LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, d(126), 1f);
    LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, d(126), 1f);
    t2.leftMargin = d(14);
    tileRow1.addView(tileSettings, t1);
    tileRow1.addView(tileDriver, t2);

    LinearLayout tileRow2 = new LinearLayout(this);
    tileRow2.setOrientation(LinearLayout.HORIZONTAL);
    tileLoc =
        makeTile(
            OledWidgets.ICON_GLOBE,
            "Localizations",
            "ZIP / PCK language packs",
            () -> openPortSettings(PortSettingsUi.TAB_LOCALIZATION));
    tileFiles =
        makeTile(
            OledWidgets.ICON_FOLDER,
            "Saves & Files",
            "Backups, PCK, repair",
            this::savesAndFilesMenu);
    LinearLayout.LayoutParams t3 = new LinearLayout.LayoutParams(0, d(126), 1f);
    LinearLayout.LayoutParams t4 = new LinearLayout.LayoutParams(0, d(126), 1f);
    t4.leftMargin = d(14);
    tileRow2.addView(tileLoc, t3);
    tileRow2.addView(tileFiles, t4);

    LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
    r1lp.bottomMargin = d(14);
    right.addView(tileRow1, r1lp);
    right.addView(tileRow2, new LinearLayout.LayoutParams(-1, -2));

    content.addView(right, new LinearLayout.LayoutParams(0, -2, 0.50f));

    int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - d(88), d(780));
    screen.addView(content, new LinearLayout.LayoutParams(maxW, -2));
    setContentView(screen);
  }

  private TextView addStatusRow(LinearLayout parent, int dotColor, Runnable onTap) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, d(11), 0, d(11));
    row.setClickable(true);
    row.setOnClickListener(
        v -> {
          if (!running) onTap.run();
        });

    View dot = OledWidgets.dot(this, dotColor, 7);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(d(7), d(7));
    dlp.rightMargin = d(12);
    row.addView(dot, dlp);

    TextView tv = new TextView(this);
    tv.setTextColor(OledWidgets.TEXT_SECONDARY);
    tv.setTextSize(13);
    tv.setSingleLine(true);
    row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
    parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    return tv;
  }

  private LinearLayout makeTile(int icon, String title, String subtitle, Runnable onTap) {
    LinearLayout tile = new LinearLayout(this);
    tile.setOrientation(LinearLayout.VERTICAL);
    tile.setGravity(Gravity.BOTTOM);
    tile.setBackground(OledWidgets.rect(this, OledWidgets.SURFACE, OledWidgets.BORDER, 14));
    tile.setPadding(d(18), d(16), d(18), d(16));
    tile.setClickable(true);
    tile.setOnClickListener(
        v -> {
          if (!running) onTap.run();
        });

    OledWidgets.IconView iv = new OledWidgets.IconView(this, icon, OledWidgets.TEXT_SECONDARY);
    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(d(26), d(26));
    ilp.bottomMargin = d(18);
    tile.addView(iv, ilp);

    // Push title/subtitle cleanly below icon
    View spacer = new View(this);
    tile.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1f));

    TextView t = new TextView(this);
    t.setText(title);
    t.setTextColor(OledWidgets.WHITE);
    t.setTextSize(15);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setSingleLine(true);
    tile.addView(t);

    TextView s = new TextView(this);
    s.setText(subtitle);
    s.setTextColor(OledWidgets.TEXT_MUTED);
    s.setTextSize(11.5f);
    s.setSingleLine(true);
    s.setPadding(0, d(3), 0, 0);
    tile.addView(s);
    return tile;
  }

  private void updateSummaryRows() {
    File filesDir = getFilesDir();
    PortSettings s = PortSettings.load(filesDir);
    rowPerfText.setText("Performance — " + s.summaryLine());

    DriverManager.DriverInfo drv = DriverManager.find(filesDir, s.activeDriverId);
    String drvName = drv != null ? drv.displayTitle() : "System Vulkan";
    rowDriverText.setText("GPU Driver — " + drvName + (s.adrenoTurbo ? " · Turbo" : ""));

    String locId = PatchApplier.activeLocalizationId(pack());
    LocalizationManager.LocInfo loc = LocalizationManager.find(filesDir, locId);
    String locText = loc != null ? loc.name : (locId.isEmpty() ? "Original" : locId);
    rowLocText.setText("Localization — " + locText);
  }

  private void openPortSettings(int initialTab) {
    if (settingsUi == null) {
      settingsUi =
          new PortSettingsUi(
              this,
              new PortSettingsUi.Host() {
                public File getFilesDir() {
                  return LauncherActivity.this.getFilesDir();
                }

                public boolean isPackReady() {
                  return packReady;
                }

                public boolean isBusy() {
                  return running;
                }

                public String activeLocalizationId() {
                  return PatchApplier.activeLocalizationId(pack());
                }

                public void onSettingsChanged(PortSettings settings) {
                  updateSummaryRows();
                }

                public void onPickDriver() {
                  pickDocument(PICK_DRIVER);
                }

                public void onPickLocalization() {
                  pickDocument(PICK_LOCALIZATION);
                }

                public void onApplyLocalization(LocalizationManager.LocInfo loc) {
                  applyLocalizationAsync(loc);
                }

                public void onDisableLocalization() {
                  applyLocalizationAsync(null);
                }

                public void onClearShaderCache(Runnable afterClear) {
                  PortSettings.clearShaderCache(LauncherActivity.this.getFilesDir());
                  if (afterClear != null) afterClear.run();
                }
              });
    }
    settingsUi.show(initialTab);
  }

  private void savesAndFilesMenu() {
    new AlertDialog.Builder(this)
        .setTitle("Saves & Files")
        .setItems(
            new String[] {
              "Import save backup (.zip)",
              "Export save backup (.zip)",
              "Export backup before last import",
              "Choose another UntilThen.pck",
              "Repair Android patches",
              "Clear shader cache",
              "About save migration"
            },
            (d, which) -> {
              if (which == 0) startSavePicker(IMPORT_SAVE);
              else if (which == 1) startSavePicker(EXPORT_SAVE);
              else if (which == 2) startSavePicker(EXPORT_PREVIOUS);
              else if (which == 3) pick();
              else if (which == 4) repairPatchesAsync();
              else if (which == 5) {
                PortSettings.clearShaderCache(getFilesDir());
                Toast.makeText(this, "Shader cache cleared", Toast.LENGTH_SHORT).show();
              } else if (which == 6) showMigrationInfo();
            })
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }

  private void startSavePicker(int request) {
    if (request == EXPORT_PREVIOUS && SaveTransfer.latestBackup(getFilesDir()) == null) {
      Toast.makeText(this, "No previous import backup available.", Toast.LENGTH_LONG).show();
      return;
    }
    Intent intent =
        new Intent(
            request == IMPORT_SAVE ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType(request == IMPORT_SAVE ? "*/*" : "application/zip");
    if (request != IMPORT_SAVE) {
      intent.putExtra(
          Intent.EXTRA_TITLE,
          "UntilThen-"
              + (request == EXPORT_PREVIOUS ? "before-import-" : "backup-")
              + System.currentTimeMillis()
              + ".zip");
    }
    try {
      startActivityForResult(intent, request);
    } catch (Exception ex) {
      update("error", "Cannot open file picker: " + ex.getMessage(), -1);
    }
  }

  private void showMigrationInfo() {
    new AlertDialog.Builder(this)
        .setTitle("Save Migration")
        .setMessage(
            "No root is needed. Import this loader's backup ZIP, or ZIP the contents of your PC"
                + " save folder with savegame.res at the archive root. Settings, controls and"
                + " store/ scene state are included. PCK and caches are excluded.")
        .setPositiveButton(android.R.string.ok, null)
        .show();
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
    updateSummaryRows();
    float tileAlpha = running ? 0.45f : 1f;
    tileSettings.setAlpha(tileAlpha);
    tileDriver.setAlpha(tileAlpha);
    tileLoc.setAlpha(tileAlpha);
    tileFiles.setAlpha(tileAlpha);

    boolean showStatus = !phase.equals("ready") || (message != null && !message.equals("ready"));
    statusText.setVisibility(showStatus ? View.VISIBLE : View.GONE);
    statusText.setTextColor(phase.equals("error") ? OledWidgets.DANGER : OledWidgets.TEXT_SECONDARY);
    statusText.setText(message);

    progressBar.setVisibility(running ? View.VISIBLE : View.GONE);
    if (running) progressBar.setProgressValue(progress);

    actionPill.setEnabled(true);
    actionPill.setAlpha(1f);

    if (phase.equals("unsupported")) {
      actionPill.setBackground(OledWidgets.rect(this, OledWidgets.SURFACE, OledWidgets.BORDER, 24));
      actionIcon.setVisibility(View.GONE);
      actionLabel.setTextColor(OledWidgets.TEXT_MUTED);
      actionLabel.setText("Unsupported Device");
      actionPill.setEnabled(false);
      return;
    }

    if (running) {
      actionIcon.setVisibility(View.GONE);
      actionPill.setBackground(
          OledWidgets.rect(
              this,
              OledWidgets.SURFACE,
              cancellableWork ? OledWidgets.DANGER : OledWidgets.BORDER,
              24));
      actionLabel.setTextColor(cancellableWork ? OledWidgets.DANGER : OledWidgets.TEXT_SECONDARY);
      actionLabel.setText(cancellableWork ? "Cancel" : "Working…");
      actionPill.setEnabled(cancellableWork);
      actionPill.setOnClickListener(
          v -> {
            cancelled = true;
            actionPill.setEnabled(false);
            statusText.setText("Cancelling safely…");
          });
    } else if (phase.equals("ready")) {
      actionPill.setBackground(OledWidgets.rect(this, OledWidgets.WHITE, 0, 24));
      actionIcon.setVisibility(View.VISIBLE);
      actionIcon.setColor(OledWidgets.BLACK);
      actionLabel.setTextColor(OledWidgets.BLACK);
      actionLabel.setText("Launch Game");
      actionPill.setOnClickListener(v -> startGame());
    } else if (phase.equals("language")) {
      actionPill.setBackground(OledWidgets.rect(this, OledWidgets.WHITE, 0, 24));
      actionIcon.setVisibility(View.GONE);
      actionLabel.setTextColor(OledWidgets.BLACK);
      actionLabel.setText("Select Language");
      actionPill.setOnClickListener(v -> askRussian());
      askRussian();
    } else {
      String uri = getSharedPreferences("launcher", MODE_PRIVATE).getString("pck_uri", null);
      boolean complete = PackImporter.complete(part()), resume = part().isFile() && uri != null;
      actionPill.setBackground(OledWidgets.rect(this, OledWidgets.WHITE, 0, 24));
      actionIcon.setVisibility(View.GONE);
      actionLabel.setTextColor(OledWidgets.BLACK);
      actionLabel.setText(
          complete
              ? "Retry Installation"
              : resume
                  ? "Resume Import"
                  : pack().isFile() ? "Retry Check" : "Select UntilThen.pck");
      actionPill.setOnClickListener(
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

    if (settingsUi != null && settingsUi.isShowing()) {
      settingsUi.refresh();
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
    } else {
      update(
          "idle",
          part().isFile()
              ? "An unfinished import can be resumed."
              : "Select UntilThen.pck from your PC copy of the game.",
          -1);
    }
  }

  private void pick() {
    pickDocument(PICK);
  }

  private void pickDocument(int requestCode) {
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.setType("*/*");
    i.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    try {
      startActivityForResult(i, requestCode);
    } catch (Exception ex) {
      update("error", "Cannot open file picker: " + ex.getMessage(), -1);
    }
  }

  private String queryDisplayName(Uri uri) {
    try (Cursor c =
        getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
    } catch (Exception ignored) {
    }
    return uri.getLastPathSegment();
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    if (request == PICK_DRIVER) {
      importDriverAsync(uri);
      return;
    }
    if (request == PICK_LOCALIZATION) {
      importLocalizationAsync(uri);
      return;
    }
    if (request == IMPORT_SAVE) {
      new AlertDialog.Builder(this)
          .setTitle("Import Saves")
          .setMessage(
              "Replaces saves, settings, controls and scene state. A backup of the current data is"
                  + " kept automatically. The PCK is not changed.")
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton("Import", (d, w) -> transferSaves(uri, IMPORT_SAVE))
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

  private void importDriverAsync(Uri uri) {
    final String displayName = queryDisplayName(uri);
    final Context context = app();
    final File filesDir = getFilesDir();
    new Thread(
            () -> {
              try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot read selected driver file.");
                DriverManager.DriverInfo info =
                    DriverManager.importDriver(filesDir, in, displayName);
                UI.post(
                    () -> {
                      if (settingsUi != null && settingsUi.isShowing()) {
                        settingsUi.showBanner("Driver imported: " + info.displayTitle());
                        settingsUi.refresh();
                      }
                      updateSummaryRows();
                    });
              } catch (Throwable ex) {
                final String err = ex.getMessage() != null ? ex.getMessage() : ex.toString();
                UI.post(
                    () -> {
                      if (settingsUi != null && settingsUi.isShowing()) {
                        settingsUi.showBanner("Driver error: " + err);
                      } else {
                        Toast.makeText(LauncherActivity.this, err, Toast.LENGTH_LONG).show();
                      }
                    });
              }
            },
            "UntilThen driver import")
        .start();
  }

  private void importLocalizationAsync(Uri uri) {
    final String displayName = queryDisplayName(uri);
    final Context context = app();
    final File filesDir = getFilesDir();
    new Thread(
            () -> {
              UI.post(
                  () -> {
                    if (settingsUi != null && settingsUi.isShowing()) {
                      settingsUi.showBanner("Importing localization pack…");
                    }
                  });
              try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot read selected localization file.");
                LocalizationManager.LocInfo info =
                    LocalizationManager.importPack(filesDir, in, displayName);
                UI.post(
                    () -> {
                      if (settingsUi != null && settingsUi.isShowing()) {
                        settingsUi.showBanner(
                            "Imported: " + info.name + " (" + info.fileCount + " files). Tap Apply.");
                        settingsUi.refresh();
                      }
                    });
              } catch (Throwable ex) {
                final String err = ex.getMessage() != null ? ex.getMessage() : ex.toString();
                UI.post(
                    () -> {
                      if (settingsUi != null && settingsUi.isShowing()) {
                        settingsUi.showBanner("Localization error: " + err);
                      } else {
                        Toast.makeText(LauncherActivity.this, err, Toast.LENGTH_LONG).show();
                      }
                    });
              }
            },
            "UntilThen loc import")
        .start();
  }

  private void applyLocalizationAsync(LocalizationManager.LocInfo loc) {
    if (!pack().isFile()) {
      update("error", "Import UntilThen.pck first.", -1);
      return;
    }
    Context context = app();
    File pck = pack();
    File filesDir = getFilesDir();
    work(
        () -> {
          packReady = false;
          stopEngine(context);
          update(
              "install",
              loc != null ? "Applying " + loc.name + "…" : "Restoring original language…",
              -1);
          File mods = asset(context, MOD_ZIP_ASSET);
          try {
            PatchApplier.LocalizationResult r =
                PatchApplier.applyLocalization(
                    pck,
                    mods,
                    loc != null ? loc.packFile : null,
                    loc != null ? loc.format : "zip",
                    loc != null ? loc.id : "",
                    LocalizationManager.activeExtraZip(filesDir),
                    false,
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
            packReady = true;
            String summary =
                loc != null
                    ? ("Applied "
                        + loc.name
                        + " ("
                        + r.appliedPck
                        + " files"
                        + (r.extraOverlay > 0 ? ", +" + r.extraOverlay + " extra" : "")
                        + ").")
                    : ("Restored Original (" + r.restoredVanilla + " files reverted).");
            update("ready", summary, 1000);
          } finally {
            mods.delete();
          }
        });
  }

  private void repairPatchesAsync() {
    if (!pack().isFile()) {
      update("error", "UntilThen.pck not found.", -1);
      return;
    }
    Context context = app();
    File pck = pack();
    File filesDir = getFilesDir();
    work(
        () -> {
          packReady = false;
          stopEngine(context);
          update("install", "Repairing Android patches…", -1);
          File mods = asset(context, MOD_ZIP_ASSET);
          try {
            String activeLocId = PatchApplier.activeLocalizationId(pck);
            LocalizationManager.LocInfo loc = LocalizationManager.find(filesDir, activeLocId);
            PatchApplier.applyLocalization(
                pck,
                mods,
                loc != null ? loc.packFile : null,
                loc != null ? loc.format : "zip",
                loc != null ? loc.id : "",
                LocalizationManager.activeExtraZip(filesDir),
                true,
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
            packReady = true;
            update("ready", "Android patches repaired.", 1000);
          } finally {
            mods.delete();
          }
        });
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
    File root = getFilesDir();
    work(
        () -> {
          stopEngine(context);
          SaveTransfer.recover(root);
          if (operation == IMPORT_SAVE) {
            update("saves", "Importing saves…", -1);
            int count;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
              if (input == null) throw new IOException("Cannot open the selected backup.");
              count = SaveTransfer.importData(root, input);
            }
            update(packReady ? "ready" : "idle", "Imported " + count + " user files.", 1000);
          } else {
            update("saves", "Exporting saves…", -1);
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
            update(packReady ? "ready" : "idle", "Backup exported.", 1000);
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
                      (verifying ? "Verifying: " : "Copying: ")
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
      update("ready", "ready", 1000);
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
      update("error", "Requires Android 7.0+ and Vulkan 1.0 support.", -1);
      return;
    }
    try {
      PortSettings.load(getFilesDir()).save(getFilesDir());
    } catch (Exception ignored) {
    }
    try {
      launched = true;
      Intent intent = new Intent();
      intent.setClassName(getPackageName(), "com.godot.game.PortHost");
      startActivity(intent);
      finish();
    } catch (Exception ex) {
      launched = false;
      update("error", "Engine launch failed: " + ex.getMessage(), -1);
    }
  }
}
