package com.godot.game;

import android.os.Bundle;
import com.polychroma.untilthen.DriverManager;
import com.polychroma.untilthen.PortSettings;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.godotengine.godot.FullScreenGodotApp;

/** Custom Godot host activity that applies Vulkan drivers and renderer flags before engine init. */
public class PortHost extends FullScreenGodotApp {
  private PortSettings portSettings;

  @Override
  public void onCreate(Bundle savedInstanceState) {
    File filesDir = getFilesDir();
    portSettings = PortSettings.load(filesDir);
    try {
      if (!new File(filesDir, PortSettings.CFG_NAME).isFile()) {
        portSettings.save(filesDir);
      } else {
        portSettings.syncEngineOverride(filesDir);
      }
    } catch (Exception ignored) {
    }
    if (PortSettings.RENDERER_COMPATIBILITY.equals(portSettings.renderer)) {
      DriverManager.recordCompatibilityMode(filesDir);
    } else {
      DriverManager.applyForEngine(this, portSettings);
    }
    setTheme(0x7f0c0001);
    super.onCreate(savedInstanceState);
  }

  @Override
  public List<String> getCommandLine() {
    List<String> args = new ArrayList<>();
    PortSettings s = portSettings != null ? portSettings : PortSettings.load(getFilesDir());
    if (PortSettings.RENDERER_COMPATIBILITY.equals(s.renderer)) {
      args.add("--rendering-method");
      args.add(PortSettings.RENDERER_COMPATIBILITY);
      args.add("--rendering-driver");
      args.add("opengl3");
    } else {
      args.add("--rendering-method");
      args.add(
          PortSettings.RENDERER_FORWARD_PLUS.equals(s.renderer)
              ? PortSettings.RENDERER_FORWARD_PLUS
              : PortSettings.RENDERER_MOBILE);
    }
    return args;
  }
}
