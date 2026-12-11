package com.polychroma.untilthen;

import java.io.File;

/** Local integration entry point; never uploads the supplied PCK. */
public final class PackCheck {
  public static void main(String[] args) throws Exception {
    long start = System.nanoTime();
    int changed =
        PatchApplier.install(
            new File(args[0]), new File(args[1]), args.length > 2 ? new File(args[2]) : null, null);
    System.out.println(
        "Installed " + changed + " entries in " + ((System.nanoTime() - start) / 1000000) + " ms");
  }
}
