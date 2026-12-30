package com.polychroma.untilthen;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.List;
import java.util.Locale;

/** Pure OLED two-pane minimalist Port Settings screen (Performance, GPU Driver, Localizations). */
public final class PortSettingsUi {
  public static final int TAB_PERFORMANCE = 0;
  public static final int TAB_DRIVER = 1;
  public static final int TAB_LOCALIZATION = 2;

  public interface Host {
    File getFilesDir();

    boolean isPackReady();

    boolean isBusy();

    String activeLocalizationId();

    void onSettingsChanged(PortSettings settings);

    void onPickDriver();

    void onPickLocalization();

    void onApplyLocalization(LocalizationManager.LocInfo loc);

    void onDisableLocalization();

    void onClearShaderCache(Runnable afterClear);
  }

  private final Context ctx;
  private final Host host;
  private Dialog dialog;
  private PortSettings settings;
  private int currentTab;
  private LinearLayout sidebarNavHost;
  private TextView sidebarFooter;
  private LinearLayout contentHost;
  private TextView bannerMsg;

  public PortSettingsUi(Context ctx, Host host) {
    this.ctx = ctx;
    this.host = host;
  }

  private int d(float v) {
    return OledWidgets.dp(ctx, v);
  }

  public void show(int initialTab) {
    dismiss();
    this.currentTab = initialTab;
    this.settings = PortSettings.load(host.getFilesDir());

    dialog = new Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
    if (dialog.getWindow() != null) {
      dialog.getWindow().setBackgroundDrawable(OledWidgets.rect(ctx, OledWidgets.BLACK, 0, 0));
    }

    LinearLayout root = new LinearLayout(ctx);
    root.setOrientation(LinearLayout.HORIZONTAL);
    root.setBackgroundColor(OledWidgets.BLACK);

    // === LEFT SIDEBAR (25%) ===
    LinearLayout sidebar = new LinearLayout(ctx);
    sidebar.setOrientation(LinearLayout.VERTICAL);
    sidebar.setBackgroundColor(OledWidgets.BLACK);
    sidebar.setPadding(d(14), d(18), d(14), d(16));

    // Back arrow + "Settings"
    LinearLayout backRow = new LinearLayout(ctx);
    backRow.setOrientation(LinearLayout.HORIZONTAL);
    backRow.setGravity(Gravity.CENTER_VERTICAL);
    backRow.setPadding(d(8), d(4), d(8), d(18));
    backRow.setClickable(true);
    backRow.setOnClickListener(v -> dismiss());

    OledWidgets.IconView backIcon =
        new OledWidgets.IconView(ctx, OledWidgets.ICON_BACK, OledWidgets.TEXT_SECONDARY);
    LinearLayout.LayoutParams bilp = new LinearLayout.LayoutParams(d(20), d(20));
    bilp.rightMargin = d(12);
    backRow.addView(backIcon, bilp);

    TextView title = new TextView(ctx);
    title.setText("Settings");
    title.setTextColor(OledWidgets.WHITE);
    title.setTextSize(19);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    backRow.addView(title);
    sidebar.addView(backRow, new LinearLayout.LayoutParams(-1, -2));

    sidebarNavHost = new LinearLayout(ctx);
    sidebarNavHost.setOrientation(LinearLayout.VERTICAL);
    sidebar.addView(sidebarNavHost, new LinearLayout.LayoutParams(-1, -2));

    // Spacer
    sidebar.addView(new View(ctx), new LinearLayout.LayoutParams(-1, 0, 1f));

    // Bottom GPU status caption
    sidebarFooter = new TextView(ctx);
    sidebarFooter.setTextColor(OledWidgets.TEXT_MUTED);
    sidebarFooter.setTextSize(11);
    sidebarFooter.setPadding(d(8), d(8), d(4), 0);
    sidebar.addView(sidebarFooter, new LinearLayout.LayoutParams(-1, -2));

    root.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 0.25f));
    root.addView(OledWidgets.hairlineV(ctx));

    // === RIGHT CONTENT PANE (75%) ===
    LinearLayout rightPane = new LinearLayout(ctx);
    rightPane.setOrientation(LinearLayout.VERTICAL);
    rightPane.setBackgroundColor(OledWidgets.BLACK);
    rightPane.setPadding(d(28), d(16), d(28), d(12));

    bannerMsg = new TextView(ctx);
    bannerMsg.setTextColor(OledWidgets.TEXT_PRIMARY);
    bannerMsg.setTextSize(12.5f);
    bannerMsg.setPadding(d(14), d(8), d(14), d(8));
    bannerMsg.setBackground(OledWidgets.rect(ctx, OledWidgets.SURFACE_ALT, OledWidgets.BORDER_STRONG, 10));
    bannerMsg.setVisibility(View.GONE);
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
    blp.bottomMargin = d(12);
    rightPane.addView(bannerMsg, blp);

    ScrollView scroll = new ScrollView(ctx);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    contentHost = new LinearLayout(ctx);
    contentHost.setOrientation(LinearLayout.VERTICAL);
    contentHost.setPadding(0, 0, 0, d(28));
    scroll.addView(contentHost, new ViewGroup.LayoutParams(-1, -2));
    rightPane.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    root.addView(rightPane, new LinearLayout.LayoutParams(0, -1, 0.75f));

    dialog.setContentView(root);
    dialog.show();
    refresh();
  }

  public boolean isShowing() {
    return dialog != null && dialog.isShowing();
  }

  public void showBanner(String text) {
    if (bannerMsg == null) return;
    if (text == null || text.isEmpty()) {
      bannerMsg.setVisibility(View.GONE);
    } else {
      bannerMsg.setText(text);
      bannerMsg.setVisibility(View.VISIBLE);
    }
  }

  public void refresh() {
    if (!isShowing()) return;
    settings = PortSettings.load(host.getFilesDir());
    rebuildSidebar();
    contentHost.removeAllViews();
    if (currentTab == TAB_PERFORMANCE) buildPerformanceTab();
    else if (currentTab == TAB_DRIVER) buildDriverTab();
    else buildLocalizationTab();
  }

  public void dismiss() {
    if (dialog != null && dialog.isShowing()) dialog.dismiss();
    dialog = null;
  }

  private void rebuildSidebar() {
    sidebarNavHost.removeAllViews();
    int[] icons = {OledWidgets.ICON_GAUGE, OledWidgets.ICON_CHIP, OledWidgets.ICON_GLOBE};
    String[] labels = {"Performance", "GPU Driver", "Localizations"};
    for (int i = 0; i < 3; i++) {
      final int idx = i;
      boolean active = (i == currentTab);

      LinearLayout item = new LinearLayout(ctx);
      item.setOrientation(LinearLayout.HORIZONTAL);
      item.setGravity(Gravity.CENTER_VERTICAL);
      item.setBackground(active ? OledWidgets.rect(ctx, OledWidgets.SURFACE_ALT, 0, 10) : null);
      item.setPadding(d(4), d(11), d(10), d(11));
      item.setClickable(true);
      item.setOnClickListener(
          v -> {
            if (currentTab != idx) {
              currentTab = idx;
              showBanner(null);
              refresh();
            }
          });

      // Left thin white accent indicator bar
      View bar = new View(ctx);
      bar.setBackground(OledWidgets.rect(ctx, active ? OledWidgets.WHITE : 0x00000000, 0, 2));
      LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(d(3), d(20));
      indLp.rightMargin = d(10);
      item.addView(bar, indLp);

      OledWidgets.IconView iv =
          new OledWidgets.IconView(
              ctx, icons[i], active ? OledWidgets.WHITE : OledWidgets.TEXT_MUTED);
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(d(19), d(19));
      ilp.rightMargin = d(11);
      item.addView(iv, ilp);

      TextView tv = new TextView(ctx);
      tv.setText(labels[i]);
      tv.setTextColor(active ? OledWidgets.WHITE : OledWidgets.TEXT_SECONDARY);
      tv.setTextSize(14);
      tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      tv.setSingleLine(true);
      item.addView(tv);

      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.bottomMargin = d(4);
      sidebarNavHost.addView(item, lp);
    }

    String gpuInfo = DriverManager.readLastGpuInfo(host.getFilesDir());
    if (!gpuInfo.isEmpty()) {
      String cleanGpu = gpuInfo.replace(" (Vulkan ", " · Vulkan ").replace(" (OpenGL ", " · OpenGL ").replace(" (GLES3 ", " · GLES3 ").replace(" (GLES3)", " · GLES3");
      if (cleanGpu.endsWith(")")) cleanGpu = cleanGpu.substring(0, cleanGpu.length() - 1);
      sidebarFooter.setText(cleanGpu);
    } else {
      DriverManager.DriverInfo drv = DriverManager.find(host.getFilesDir(), settings.activeDriverId);
      sidebarFooter.setText(drv != null ? drv.displayTitle() : "System Vulkan");
    }
  }

  private void persistSettings() {
    try {
      settings.save(host.getFilesDir());
      host.onSettingsChanged(settings);
    } catch (Exception ex) {
      showBanner("Save error: " + ex.getMessage());
    }
  }

  // ===================== PERFORMANCE TAB =====================
  private void buildPerformanceTab() {
    // Full-width preset capsule at top
    LinearLayout presetCapsule =
        OledWidgets.segmentedCapsule(
            ctx,
            new String[] {
              PortSettings.PRESET_LOW,
              PortSettings.PRESET_BALANCED,
              PortSettings.PRESET_HIGH,
              PortSettings.PRESET_PC,
              PortSettings.PRESET_CUSTOM
            },
            new String[] {"Low", "Balanced", "High", "PC", "Custom"},
            settings.preset,
            true,
            val -> {
              if (!PortSettings.PRESET_CUSTOM.equals(val)) settings.applyPreset(val);
              else settings.preset = PortSettings.PRESET_CUSTOM;
              persistSettings();
              refresh();
            });
    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
    plp.bottomMargin = d(14);
    contentHost.addView(presetCapsule, plp);

    // Core setting rows separated by clean hairlines
    addSegmentedRow(
        "Renderer",
        new String[] {
          PortSettings.RENDERER_MOBILE,
          PortSettings.RENDERER_COMPATIBILITY,
          PortSettings.RENDERER_FORWARD_PLUS
        },
        new String[] {"Mobile", "GLES3", "Forward+"},
        settings.renderer,
        val -> {
          settings.renderer = val;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
          refresh();
        });

    addRenderScaleRow();

    addSegmentedRow(
        "Upscaling",
        new String[] {PortSettings.SCALE_BILINEAR, PortSettings.SCALE_FSR},
        new String[] {"Bilinear", "FSR 1.0"},
        settings.scalingMode,
        val -> {
          settings.scalingMode = val;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
          refresh();
        });

    addSegmentedRow(
        "Anti-Aliasing",
        new String[] {
          PortSettings.AA_OFF, PortSettings.AA_FXAA, PortSettings.AA_MSAA_2X, PortSettings.AA_MSAA_4X
        },
        new String[] {"Off", "FXAA", "2x", "4x"},
        settings.antiAliasing,
        val -> {
          settings.antiAliasing = val;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
          refresh();
        });

    addSegmentedRow(
        "Shadows",
        new String[] {
          PortSettings.SHADOW_OFF,
          PortSettings.SHADOW_LOW,
          PortSettings.SHADOW_MEDIUM,
          PortSettings.SHADOW_HIGH,
          PortSettings.SHADOW_ULTRA
        },
        new String[] {"Off", "Low", "Med", "High", "Ultra"},
        settings.shadowQuality,
        val -> {
          settings.shadowQuality = val;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
          refresh();
        });

    addSegmentedRow(
        "Max FPS",
        new String[] {"0", "30", "45", "60", "90", "120"},
        new String[] {"Auto", "30", "45", "60", "90", "120"},
        String.valueOf(settings.maxFps),
        val -> {
          settings.maxFps = Integer.parseInt(val);
          persistSettings();
          refresh();
        });

    // OPTIMIZERS section
    addSectionHeader("OPTIMIZERS");

    addSwitchRow(
        "Disable Reflections (SSR)",
        settings.disableReflections,
        v -> {
          settings.disableReflections = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable SSAO / SSIL",
        settings.disableSsao,
        v -> {
          settings.disableSsao = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Global Illumination",
        settings.disableGi,
        v -> {
          settings.disableGi = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Bokeh / Depth of Field",
        settings.disableBokeh,
        v -> {
          settings.disableBokeh = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Volumetric Fog & Godrays",
        settings.disableVolumetricFog,
        v -> {
          settings.disableVolumetricFog = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Glow / Bloom",
        settings.disableGlow,
        v -> {
          settings.disableGlow = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Debanding",
        settings.disableDebanding,
        v -> {
          settings.disableDebanding = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });
    addSwitchRow(
        "Disable Occlusion Culling",
        settings.disableOcclusionCulling,
        v -> {
          settings.disableOcclusionCulling = v;
          settings.preset = PortSettings.PRESET_CUSTOM;
          persistSettings();
        });

    // COMPATIBILITY section (MediaTek / Mali / Immortalis)
    addSectionHeader("MEDIATEK / MALI COMPATIBILITY");

    addSegmentedRow(
        "Mali / MediaTek Safe Mode",
        new String[] {PortSettings.MALI_AUTO, PortSettings.MALI_ON, PortSettings.MALI_OFF},
        new String[] {"Auto", "On", "Off"},
        settings.maliSafeMode,
        val -> {
          settings.maliSafeMode = val;
          persistSettings();
          refresh();
        });

    // MONITORING & CACHE section
    addSectionHeader("MONITORING & CACHE");

    addSwitchRow(
        "Performance HUD (FPS & GPU)",
        settings.showPerfHud,
        v -> {
          settings.showPerfHud = v;
          persistSettings();
        });

    long cacheBytes = PortSettings.shaderCacheBytes(host.getFilesDir());
    LinearLayout cacheRow = settingRowBase();
    TextView cacheLbl = new TextView(ctx);
    cacheLbl.setText(String.format(Locale.US, "Shader Cache (%.1f MB)", cacheBytes / 1048576.0));
    cacheLbl.setTextColor(OledWidgets.TEXT_PRIMARY);
    cacheLbl.setTextSize(14.5f);
    cacheRow.addView(cacheLbl, new LinearLayout.LayoutParams(0, -2, 1f));

    LinearLayout clearBtn =
        OledWidgets.pillAction(
            ctx,
            0,
            "Clear",
            false,
            () ->
                host.onClearShaderCache(
                    () -> {
                      showBanner("Shader cache cleared.");
                      refresh();
                    }));
    cacheRow.addView(clearBtn, new LinearLayout.LayoutParams(-2, -2));
    contentHost.addView(cacheRow);
  }

  private void addRenderScaleRow() {
    LinearLayout row = settingRowBase();
    boolean isGles3 = PortSettings.RENDERER_COMPATIBILITY.equals(settings.renderer);

    TextView lbl = new TextView(ctx);
    lbl.setText(isGles3 ? "Render Scale (Vulkan only)" : "Render Scale");
    lbl.setTextColor(isGles3 ? OledWidgets.TEXT_MUTED : OledWidgets.TEXT_PRIMARY);
    lbl.setTextSize(14.5f);
    row.addView(lbl, new LinearLayout.LayoutParams(0, -2, 0.42f));

    if (isGles3) {
      TextView fixed = new TextView(ctx);
      fixed.setText("100%");
      fixed.setTextColor(OledWidgets.TEXT_SECONDARY);
      fixed.setTextSize(14);
      fixed.setGravity(Gravity.END);
      row.addView(fixed, new LinearLayout.LayoutParams(0, -2, 0.58f));
      contentHost.addView(row);
      contentHost.addView(OledWidgets.hairlineH(ctx));
      return;
    }

    final TextView valTv = new TextView(ctx);
    valTv.setText(settings.renderScale + "%");
    valTv.setTextColor(OledWidgets.WHITE);
    valTv.setTextSize(14);
    valTv.setGravity(Gravity.END);

    OledWidgets.OledSlider slider =
        new OledWidgets.OledSlider(
            ctx,
            50,
            100,
            5,
            settings.renderScale,
            (val, done) -> {
              valTv.setText(val + "%");
              settings.renderScale = val;
              settings.preset = PortSettings.PRESET_CUSTOM;
              if (done) {
                persistSettings();
                refresh();
              }
            });
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, d(32), 0.46f);
    slp.rightMargin = d(12);
    row.addView(slider, slp);
    row.addView(valTv, new LinearLayout.LayoutParams(0, -2, 0.12f));

    contentHost.addView(row);
    contentHost.addView(OledWidgets.hairlineH(ctx));
  }

  // ===================== GPU DRIVER TAB =====================
  private void buildDriverTab() {
    File filesDir = host.getFilesDir();
    String gpuInfo = DriverManager.readLastGpuInfo(filesDir);
    String lastStatus = DriverManager.readLastStatus(filesDir);

    // Compact dark OLED status block
    LinearLayout statusBox = new LinearLayout(ctx);
    statusBox.setOrientation(LinearLayout.VERTICAL);
    statusBox.setBackground(OledWidgets.rect(ctx, OledWidgets.SURFACE, OledWidgets.BORDER, 12));
    statusBox.setPadding(d(16), d(13), d(16), d(13));

    TextView gpuTitle = new TextView(ctx);
    gpuTitle.setText(gpuInfo.isEmpty() ? "Active GPU: Not launched yet" : gpuInfo);
    gpuTitle.setTextColor(OledWidgets.WHITE);
    gpuTitle.setTextSize(14);
    gpuTitle.setTypeface(Typeface.DEFAULT_BOLD);
    statusBox.addView(gpuTitle);

    TextView sub = new TextView(ctx);
    String statusLine = lastStatus.isEmpty() ? "System Vulkan" : lastStatus;
    if (DriverManager.isMediaTekOrMaliDevice(filesDir)) {
      sub.setText(
          statusLine
              + "  ·  MediaTek / Mali GPU detected. Turnip drivers are Adreno-only; built-in Mali shader fixes are active automatically. For severe Vulkan bugs, switch Renderer to GLES3 in Performance.");
      sub.setTextColor(OledWidgets.DOT_AMBER);
    } else if (PortSettings.RENDERER_COMPATIBILITY.equals(settings.renderer)) {
      sub.setText(
          statusLine
              + "  ·  OpenGL ES 3 active. Custom Vulkan drivers apply when Renderer is set to Mobile or Forward+.");
      sub.setTextColor(OledWidgets.TEXT_SECONDARY);
    } else {
      sub.setText(
          statusLine
              + "  ·  Supports AdrenoTools / Mesa Turnip (.zip or ARM64 .so) without root on Android 9+.");
      sub.setTextColor(OledWidgets.TEXT_SECONDARY);
    }
    sub.setTextSize(12);
    sub.setPadding(0, d(4), 0, 0);
    statusBox.addView(sub);

    LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, -2);
    sblp.bottomMargin = d(16);
    contentHost.addView(statusBox, sblp);

    // Section header + Add button
    LinearLayout headRow = new LinearLayout(ctx);
    headRow.setOrientation(LinearLayout.HORIZONTAL);
    headRow.setGravity(Gravity.CENTER_VERTICAL);
    headRow.setPadding(0, d(2), 0, d(10));

    TextView h = sectionLabel("VULKAN DRIVERS");
    headRow.addView(h, new LinearLayout.LayoutParams(0, -2, 1f));

    LinearLayout addBtn =
        OledWidgets.pillAction(
            ctx,
            OledWidgets.ICON_PLUS,
            "Add Driver",
            true,
            () -> {
              if (!host.isBusy()) host.onPickDriver();
            });
    headRow.addView(addBtn, new LinearLayout.LayoutParams(-2, -2));
    contentHost.addView(headRow);
    contentHost.addView(OledWidgets.hairlineH(ctx));

    boolean isSystemActive =
        settings.activeDriverId == null
            || settings.activeDriverId.isEmpty()
            || DriverManager.find(filesDir, settings.activeDriverId) == null;

    addListEntryRow(
        "System Vulkan",
        "Default device driver",
        isSystemActive,
        true,
        OledWidgets.DOT_INDIGO,
        () -> selectDriver(""),
        null);

    List<DriverManager.DriverInfo> drivers = DriverManager.list(filesDir);
    for (DriverManager.DriverInfo drv : drivers) {
      boolean active = !isSystemActive && drv.id.equals(settings.activeDriverId);
      String desc = drv.libraryName + (drv.author.isEmpty() ? "" : " · " + drv.author);
      addListEntryRow(
          drv.displayTitle(),
          desc,
          active,
          true,
          OledWidgets.DOT_INDIGO,
          () -> selectDriver(drv.id),
          () -> confirmDeleteDriver(drv));
    }

    addSectionHeader("DRIVER OPTIONS");

    addSwitchRow(
        "Adreno Turbo Clocks (KGSL)",
        settings.adrenoTurbo,
        v -> {
          settings.adrenoTurbo = v;
          persistSettings();
        });
    addSwitchRow(
        "Clear Shader Cache on Switch",
        settings.autoClearShadersOnDriverChange,
        v -> {
          settings.autoClearShadersOnDriverChange = v;
          persistSettings();
        });
  }

  private void selectDriver(String driverId) {
    String prev = settings.activeDriverId == null ? "" : settings.activeDriverId;
    if (prev.equals(driverId)) return;
    settings.activeDriverId = driverId;
    if (settings.autoClearShadersOnDriverChange) {
      PortSettings.clearShaderCache(host.getFilesDir());
    }
    persistSettings();
    showBanner(driverId.isEmpty() ? "Switched to System Vulkan." : "Custom Vulkan driver selected.");
    refresh();
  }

  private void confirmDeleteDriver(DriverManager.DriverInfo drv) {
    new AlertDialog.Builder(ctx)
        .setTitle("Delete driver?")
        .setMessage("Remove \"" + drv.displayTitle() + "\"?")
        .setPositiveButton(
            "Delete",
            (d, w) -> {
              if (drv.id.equals(settings.activeDriverId)) {
                settings.activeDriverId = "";
                persistSettings();
              }
              DriverManager.deleteDriver(host.getFilesDir(), drv.id);
              showBanner("Driver removed.");
              refresh();
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  // ===================== LOCALIZATIONS TAB =====================
  private void buildLocalizationTab() {
    File filesDir = host.getFilesDir();
    String activeId = host.activeLocalizationId();

    LinearLayout infoBox = new LinearLayout(ctx);
    infoBox.setOrientation(LinearLayout.VERTICAL);
    infoBox.setBackground(OledWidgets.rect(ctx, OledWidgets.SURFACE, OledWidgets.BORDER, 12));
    infoBox.setPadding(d(16), d(13), d(16), d(13));

    TextView t = new TextView(ctx);
    t.setText("Community Localizations (.zip / .pck)");
    t.setTextColor(OledWidgets.WHITE);
    t.setTextSize(14);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    infoBox.addView(t);

    TextView sub = new TextView(ctx);
    sub.setText(
        host.isPackReady()
            ? "Install translations for any language (Russian, Ukrainian, Polish, etc.). Switching is reversible and preserves Android patches."
            : "Import UntilThen.pck first before applying localization packs.");
    sub.setTextColor(host.isPackReady() ? OledWidgets.TEXT_SECONDARY : OledWidgets.DOT_AMBER);
    sub.setTextSize(12);
    sub.setPadding(0, d(4), 0, 0);
    infoBox.addView(sub);

    LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(-1, -2);
    iblp.bottomMargin = d(16);
    contentHost.addView(infoBox, iblp);

    LinearLayout headRow = new LinearLayout(ctx);
    headRow.setOrientation(LinearLayout.HORIZONTAL);
    headRow.setGravity(Gravity.CENTER_VERTICAL);
    headRow.setPadding(0, d(2), 0, d(10));

    TextView h = sectionLabel("LANGUAGE PACKS");
    headRow.addView(h, new LinearLayout.LayoutParams(0, -2, 1f));

    LinearLayout addBtn =
        OledWidgets.pillAction(
            ctx,
            OledWidgets.ICON_PLUS,
            "Add Pack",
            true,
            () -> {
              if (!host.isBusy()) host.onPickLocalization();
            });
    headRow.addView(addBtn, new LinearLayout.LayoutParams(-2, -2));
    contentHost.addView(headRow);
    contentHost.addView(OledWidgets.hairlineH(ctx));

    boolean isOriginalActive = activeId == null || activeId.isEmpty();
    addListEntryRow(
        "Original",
        "Built-in game languages · no mods",
        isOriginalActive,
        host.isPackReady() && !host.isBusy(),
        OledWidgets.WHITE,
        () -> {
          dismiss();
          host.onDisableLocalization();
        },
        null);

    List<LocalizationManager.LocInfo> packs = LocalizationManager.list(filesDir);
    if (packs.isEmpty()) {
      TextView empty = new TextView(ctx);
      empty.setText("No packs imported yet. Tap \"+ Add Pack\" to select a .zip or .pck translation.");
      empty.setTextColor(OledWidgets.TEXT_MUTED);
      empty.setTextSize(12.5f);
      empty.setPadding(0, d(14), 0, d(4));
      contentHost.addView(empty);
    } else {
      for (LocalizationManager.LocInfo loc : packs) {
        boolean active = loc.id.equals(activeId);
        String desc =
            (loc.languageHint.isEmpty() ? "Custom" : loc.languageHint)
                + " · "
                + loc.format.toUpperCase(Locale.US)
                + " · "
                + loc.fileCount
                + " files · "
                + String.format(Locale.US, "%.1f MB", loc.sizeBytes / 1048576.0);
        addListEntryRow(
            loc.name,
            desc,
            active,
            host.isPackReady() && !host.isBusy(),
            OledWidgets.WHITE,
            () -> {
              dismiss();
              host.onApplyLocalization(loc);
            },
            () -> confirmDeleteLoc(loc, active));
      }
    }
  }

  private void confirmDeleteLoc(LocalizationManager.LocInfo loc, boolean isActive) {
    AlertDialog.Builder b =
        new AlertDialog.Builder(ctx)
            .setTitle("Delete localization?")
            .setMessage(
                isActive
                    ? "\"" + loc.name + "\" is currently active. Switch back to Original first."
                    : "Remove \"" + loc.name + "\"?");
    if (!isActive) {
      b.setPositiveButton(
          "Delete",
          (d, w) -> {
            LocalizationManager.deletePack(host.getFilesDir(), loc.id);
            showBanner("Localization removed.");
            refresh();
          });
    }
    b.setNegativeButton("Close", null).show();
  }

  // ===================== SHARED ROW BUILDERS =====================
  private LinearLayout settingRowBase() {
    LinearLayout row = new LinearLayout(ctx);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, d(12), 0, d(12));
    return row;
  }

  private void addSegmentedRow(
      String label,
      String[] values,
      String[] labels,
      String current,
      OledWidgets.StringConsumer onChange) {
    LinearLayout row = settingRowBase();
    TextView tv = new TextView(ctx);
    tv.setText(label);
    tv.setTextColor(OledWidgets.TEXT_PRIMARY);
    tv.setTextSize(14.5f);
    row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

    LinearLayout capsule =
        OledWidgets.segmentedCapsule(ctx, values, labels, current, false, onChange);
    row.addView(capsule, new LinearLayout.LayoutParams(-2, -2));

    contentHost.addView(row);
    contentHost.addView(OledWidgets.hairlineH(ctx));
  }

  private void addSwitchRow(String label, boolean checked, OledWidgets.OledSwitch.Listener l) {
    LinearLayout row = settingRowBase();
    TextView tv = new TextView(ctx);
    tv.setText(label);
    tv.setTextColor(OledWidgets.TEXT_PRIMARY);
    tv.setTextSize(14.5f);
    row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

    OledWidgets.OledSwitch sw = new OledWidgets.OledSwitch(ctx, checked, l);
    row.addView(sw, new LinearLayout.LayoutParams(-2, -2));

    contentHost.addView(row);
    contentHost.addView(OledWidgets.hairlineH(ctx));
  }

  private void addListEntryRow(
      String title,
      String subtitle,
      boolean active,
      boolean canActivate,
      int dotColor,
      Runnable onSelect,
      Runnable onDelete) {
    LinearLayout row = settingRowBase();

    View dot = OledWidgets.dot(ctx, active ? dotColor : OledWidgets.BORDER_STRONG, 7);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(d(7), d(7));
    dlp.rightMargin = d(12);
    row.addView(dot, dlp);

    LinearLayout col = new LinearLayout(ctx);
    col.setOrientation(LinearLayout.VERTICAL);

    TextView t = new TextView(ctx);
    t.setText(title);
    t.setTextColor(active ? OledWidgets.WHITE : OledWidgets.TEXT_PRIMARY);
    t.setTextSize(14.5f);
    t.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    col.addView(t);

    TextView s = new TextView(ctx);
    s.setText(subtitle);
    s.setTextColor(OledWidgets.TEXT_SECONDARY);
    s.setTextSize(11.5f);
    col.addView(s);
    row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

    if (active) {
      TextView badge = new TextView(ctx);
      badge.setText("Active");
      badge.setTextColor(OledWidgets.BLACK);
      badge.setTextSize(12);
      badge.setTypeface(Typeface.DEFAULT_BOLD);
      badge.setBackground(OledWidgets.rect(ctx, OledWidgets.WHITE, 0, 16));
      badge.setPadding(d(14), d(6), d(14), d(6));
      row.addView(badge, new LinearLayout.LayoutParams(-2, -2));
    } else {
      LinearLayout btn =
          OledWidgets.pillAction(
              ctx,
              0,
              "Apply",
              false,
              () -> {
                if (canActivate) onSelect.run();
              });
      btn.setAlpha(canActivate ? 1f : 0.4f);
      row.addView(btn, new LinearLayout.LayoutParams(-2, -2));
    }

    if (onDelete != null) {
      LinearLayout del = new LinearLayout(ctx);
      del.setGravity(Gravity.CENTER);
      del.setBackground(OledWidgets.rect(ctx, OledWidgets.SURFACE, OledWidgets.BORDER, 16));
      del.setClickable(true);
      del.setOnClickListener(v -> onDelete.run());
      OledWidgets.IconView x =
          new OledWidgets.IconView(ctx, OledWidgets.ICON_CLOSE, OledWidgets.TEXT_SECONDARY);
      del.addView(x, new LinearLayout.LayoutParams(d(14), d(14)));
      LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(d(34), d(34));
      xlp.leftMargin = d(8);
      row.addView(del, xlp);
    }

    contentHost.addView(row);
    contentHost.addView(OledWidgets.hairlineH(ctx));
  }

  private void addSectionHeader(String text) {
    TextView h = sectionLabel(text);
    h.setPadding(0, d(18), 0, d(4));
    contentHost.addView(h);
    contentHost.addView(OledWidgets.hairlineH(ctx));
  }

  private TextView sectionLabel(String text) {
    TextView h = new TextView(ctx);
    h.setText(text);
    h.setTextColor(OledWidgets.TEXT_MUTED);
    h.setTextSize(11);
    h.setLetterSpacing(0.10f);
    h.setTypeface(Typeface.DEFAULT_BOLD);
    return h;
  }
}
