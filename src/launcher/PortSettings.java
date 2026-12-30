package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.*;

/** Port-wide renderer, optimizer, HUD and driver preferences shared with Godot. */
public final class PortSettings {
  public static final String JSON_NAME = "port_settings.json";
  public static final String CFG_NAME = "port_settings.cfg";
  public static final String OVERRIDE_CFG_NAME = "override.cfg";

  public static final String PRESET_LOW = "low";
  public static final String PRESET_BALANCED = "balanced";
  public static final String PRESET_HIGH = "high";
  public static final String PRESET_PC = "pc";
  public static final String PRESET_CUSTOM = "custom";

  public static final String RENDERER_MOBILE = "mobile";
  public static final String RENDERER_COMPATIBILITY = "gl_compatibility";
  public static final String RENDERER_FORWARD_PLUS = "forward_plus";

  public static final String MALI_AUTO = "auto";
  public static final String MALI_ON = "on";
  public static final String MALI_OFF = "off";

  public static final String SCALE_BILINEAR = "bilinear";
  public static final String SCALE_FSR = "fsr";

  public static final String AA_OFF = "off";
  public static final String AA_FXAA = "fxaa";
  public static final String AA_MSAA_2X = "msaa_2x";
  public static final String AA_MSAA_4X = "msaa_4x";

  public static final String SHADOW_OFF = "off";
  public static final String SHADOW_LOW = "low";
  public static final String SHADOW_MEDIUM = "medium";
  public static final String SHADOW_HIGH = "high";
  public static final String SHADOW_ULTRA = "ultra";

  public static final int[] SCALE_OPTIONS = {50, 60, 65, 70, 75, 85, 100};
  public static final int[] FPS_OPTIONS = {0, 30, 45, 60, 90, 120};

  public String preset = PRESET_BALANCED;
  public String renderer = RENDERER_MOBILE;
  public int renderScale = 85;
  public String scalingMode = SCALE_BILINEAR;
  public String antiAliasing = AA_OFF;
  public String shadowQuality = SHADOW_MEDIUM;
  public int maxFps = 0;

  public boolean disableReflections = true;
  public boolean disableSsao = true;
  public boolean disableGi = true;
  public boolean disableBokeh = true;
  public boolean disableVolumetricFog = true;
  public boolean disableGlow = false;
  public boolean disableDebanding = true;
  public boolean disableOcclusionCulling = true;
  public String maliSafeMode = MALI_AUTO;

  public boolean showPerfHud = false;

  public String activeDriverId = "";
  public boolean adrenoTurbo = false;
  public boolean autoClearShadersOnDriverChange = true;

  public static PortSettings load(File filesDir) {
    PortSettings s = new PortSettings();
    File f = new File(filesDir, JSON_NAME);
    if (!f.isFile()) return s;
    try {
      JSONObject j =
          new JSONObject(new String(PckPatcher.readFile(f, 1 << 20), StandardCharsets.UTF_8));
      s.preset = validPreset(j.optString("preset", PRESET_BALANCED));
      s.renderer = validRenderer(j.optString("renderer", RENDERER_MOBILE));
      s.renderScale = clampScale(j.optInt("render_scale", 85));
      s.scalingMode = validScaling(j.optString("scaling_mode", SCALE_BILINEAR));
      s.antiAliasing = validAa(j.optString("anti_aliasing", AA_OFF));
      s.shadowQuality = validShadow(j.optString("shadow_quality", SHADOW_MEDIUM));
      s.maxFps = clampFps(j.optInt("max_fps", 0));
      s.disableReflections = j.optBoolean("disable_reflections", true);
      s.disableSsao = j.optBoolean("disable_ssao", true);
      s.disableGi = j.optBoolean("disable_gi", true);
      s.disableBokeh = j.optBoolean("disable_bokeh", true);
      s.disableVolumetricFog = j.optBoolean("disable_volumetric_fog", true);
      s.disableGlow = j.optBoolean("disable_glow", false);
      s.disableDebanding = j.optBoolean("disable_debanding", true);
      s.disableOcclusionCulling = j.optBoolean("disable_occlusion_culling", true);
      s.maliSafeMode = validMaliSafe(j.optString("mali_safe_mode", MALI_AUTO));
      s.showPerfHud = j.optBoolean("show_perf_hud", false);
      s.activeDriverId = j.optString("active_driver_id", "");
      s.adrenoTurbo = j.optBoolean("adreno_turbo", false);
      s.autoClearShadersOnDriverChange = j.optBoolean("auto_clear_shaders_on_driver_change", true);
    } catch (Exception ignored) {
    }
    return s;
  }

  public void applyPreset(String name) {
    preset = validPreset(name);
    if (PRESET_LOW.equals(preset)) {
      renderer = RENDERER_MOBILE;
      renderScale = 65;
      scalingMode = SCALE_BILINEAR;
      antiAliasing = AA_OFF;
      shadowQuality = SHADOW_LOW;
      disableReflections = true;
      disableSsao = true;
      disableGi = true;
      disableBokeh = true;
      disableVolumetricFog = true;
      disableGlow = true;
      disableDebanding = true;
      disableOcclusionCulling = true;
    } else if (PRESET_BALANCED.equals(preset)) {
      renderer = RENDERER_MOBILE;
      renderScale = 85;
      scalingMode = SCALE_BILINEAR;
      antiAliasing = AA_OFF;
      shadowQuality = SHADOW_MEDIUM;
      disableReflections = true;
      disableSsao = true;
      disableGi = true;
      disableBokeh = true;
      disableVolumetricFog = true;
      disableGlow = false;
      disableDebanding = true;
      disableOcclusionCulling = true;
    } else if (PRESET_HIGH.equals(preset)) {
      renderer = RENDERER_MOBILE;
      renderScale = 100;
      scalingMode = SCALE_BILINEAR;
      antiAliasing = AA_FXAA;
      shadowQuality = SHADOW_HIGH;
      disableReflections = false;
      disableSsao = true;
      disableGi = true;
      disableBokeh = false;
      disableVolumetricFog = true;
      disableGlow = false;
      disableDebanding = false;
      disableOcclusionCulling = true;
    } else if (PRESET_PC.equals(preset)) {
      renderer = RENDERER_FORWARD_PLUS;
      renderScale = 100;
      scalingMode = SCALE_BILINEAR;
      antiAliasing = AA_MSAA_2X;
      shadowQuality = SHADOW_ULTRA;
      disableReflections = false;
      disableSsao = false;
      disableGi = false;
      disableBokeh = false;
      disableVolumetricFog = false;
      disableGlow = false;
      disableDebanding = false;
      disableOcclusionCulling = false;
    }
  }

  public void save(File filesDir) throws IOException {
    try {
      JSONObject j = new JSONObject();
      j.put("schema", 1);
      j.put("preset", preset);
      j.put("renderer", renderer);
      j.put("render_scale", renderScale);
      j.put("scaling_mode", scalingMode);
      j.put("anti_aliasing", antiAliasing);
      j.put("shadow_quality", shadowQuality);
      j.put("max_fps", maxFps);
      j.put("disable_reflections", disableReflections);
      j.put("disable_ssao", disableSsao);
      j.put("disable_gi", disableGi);
      j.put("disable_bokeh", disableBokeh);
      j.put("disable_volumetric_fog", disableVolumetricFog);
      j.put("disable_glow", disableGlow);
      j.put("disable_debanding", disableDebanding);
      j.put("disable_occlusion_culling", disableOcclusionCulling);
      j.put("mali_safe_mode", maliSafeMode);
      j.put("show_perf_hud", showPerfHud);
      j.put("active_driver_id", activeDriverId == null ? "" : activeDriverId);
      j.put("adreno_turbo", adrenoTurbo);
      j.put("auto_clear_shaders_on_driver_change", autoClearShadersOnDriverChange);
      PckPatcher.atomicWrite(
          new File(filesDir, JSON_NAME), j.toString(2).getBytes(StandardCharsets.UTF_8));
    } catch (JSONException ex) {
      throw new IOException("Cannot encode port settings.", ex);
    }
    PckPatcher.atomicWrite(
        new File(filesDir, CFG_NAME), toGodotConfig().getBytes(StandardCharsets.UTF_8));
    syncEngineOverride(filesDir);
  }

  /**
   * Synchronizes Godot's res://override.cfg next to UntilThen.pck so Godot.usesVulkan()
   * cleanly creates GodotGLRenderView when OpenGL ES 3 (gl_compatibility) is selected.
   */
  public void syncEngineOverride(File filesDir) throws IOException {
    File overrideFile = new File(filesDir, OVERRIDE_CFG_NAME);
    if (RENDERER_COMPATIBILITY.equals(renderer)) {
      String content =
          "[rendering]\n"
              + "renderer/rendering_method=\"gl_compatibility\"\n"
              + "renderer/rendering_method.mobile=\"gl_compatibility\"\n";
      PckPatcher.atomicWrite(overrideFile, content.getBytes(StandardCharsets.UTF_8));
    } else if (overrideFile.exists()) {
      overrideFile.delete();
    }
  }

  public String toGodotConfig() {
    StringBuilder sb = new StringBuilder();
    sb.append("[graphics]\n");
    sb.append("preset=\"").append(preset).append("\"\n");
    sb.append("renderer=\"").append(renderer).append("\"\n");
    sb.append("render_scale=").append(String.format(Locale.US, "%.2f", renderScale / 100.0)).append("\n");
    sb.append("scaling_mode=\"").append(scalingMode).append("\"\n");
    sb.append("anti_aliasing=\"").append(antiAliasing).append("\"\n");
    sb.append("shadow_quality=\"").append(shadowQuality).append("\"\n");
    sb.append("max_fps=").append(maxFps).append("\n");
    sb.append("disable_reflections=").append(disableReflections).append("\n");
    sb.append("disable_ssao=").append(disableSsao).append("\n");
    sb.append("disable_gi=").append(disableGi).append("\n");
    sb.append("disable_bokeh=").append(disableBokeh).append("\n");
    sb.append("disable_volumetric_fog=").append(disableVolumetricFog).append("\n");
    sb.append("disable_glow=").append(disableGlow).append("\n");
    sb.append("disable_debanding=").append(disableDebanding).append("\n");
    sb.append("disable_occlusion_culling=").append(disableOcclusionCulling).append("\n");
    sb.append("mali_safe_mode=\"").append(maliSafeMode).append("\"\n");
    sb.append("\n[hud]\n");
    sb.append("show_perf_hud=").append(showPerfHud).append("\n");
    return sb.toString();
  }

  public String summaryLine() {
    String presetLabel;
    if (PRESET_LOW.equals(preset)) presetLabel = "Low";
    else if (PRESET_BALANCED.equals(preset)) presetLabel = "Balanced";
    else if (PRESET_HIGH.equals(preset)) presetLabel = "High";
    else if (PRESET_PC.equals(preset)) presetLabel = "PC";
    else presetLabel = "Custom";
    String rLabel = RENDERER_COMPATIBILITY.equals(renderer)
        ? "GLES3"
        : (RENDERER_FORWARD_PLUS.equals(renderer) ? "Forward+" : "Mobile");
    String fps = maxFps > 0 ? (" · " + maxFps + " FPS") : "";
    return presetLabel + " · " + rLabel + " · " + renderScale + "%" + fps;
  }

  public static long shaderCacheBytes(File filesDir) {
    return dirSize(new File(filesDir, "shader_cache")) + dirSize(new File(filesDir, "vulkan"));
  }

  public static void clearShaderCache(File filesDir) {
    deleteRecursive(new File(filesDir, "shader_cache"));
    deleteRecursive(new File(filesDir, "vulkan"));
  }

  private static long dirSize(File f) {
    if (f == null || !f.exists()) return 0;
    if (f.isFile()) return f.length();
    long sum = 0;
    File[] children = f.listFiles();
    if (children != null) for (File c : children) sum += dirSize(c);
    return sum;
  }

  public static void deleteRecursive(File f) {
    if (f == null || !f.exists()) return;
    if (f.isDirectory()) {
      File[] children = f.listFiles();
      if (children != null) for (File c : children) deleteRecursive(c);
    }
    f.delete();
  }

  private static String validPreset(String v) {
    if (PRESET_LOW.equals(v) || PRESET_BALANCED.equals(v) || PRESET_HIGH.equals(v)
        || PRESET_PC.equals(v) || PRESET_CUSTOM.equals(v)) return v;
    return PRESET_BALANCED;
  }

  private static String validRenderer(String v) {
    if (RENDERER_COMPATIBILITY.equals(v)) return RENDERER_COMPATIBILITY;
    if (RENDERER_FORWARD_PLUS.equals(v)) return RENDERER_FORWARD_PLUS;
    return RENDERER_MOBILE;
  }

  private static String validMaliSafe(String v) {
    if (MALI_ON.equals(v) || MALI_OFF.equals(v)) return v;
    return MALI_AUTO;
  }

  private static String validScaling(String v) {
    return SCALE_FSR.equals(v) ? SCALE_FSR : SCALE_BILINEAR;
  }

  private static String validAa(String v) {
    if (AA_FXAA.equals(v) || AA_MSAA_2X.equals(v) || AA_MSAA_4X.equals(v)) return v;
    return AA_OFF;
  }

  private static String validShadow(String v) {
    if (SHADOW_OFF.equals(v) || SHADOW_LOW.equals(v) || SHADOW_HIGH.equals(v)
        || SHADOW_ULTRA.equals(v)) return v;
    return SHADOW_MEDIUM;
  }

  private static int clampScale(int v) {
    if (v < 50) return 50;
    if (v > 100) return 100;
    return v;
  }

  private static int clampFps(int v) {
    if (v <= 0) return 0;
    if (v < 24) return 30;
    if (v > 240) return 240;
    return v;
  }
}
