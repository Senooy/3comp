package io.github.zakuro.android;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** The files of a game's RomFS, read from its dump by the native side (crates/zakuro-android/src/romfs_list.rs). */
final class GameRomfs {
    static { System.loadLibrary("zakuro_android"); }
    private static native String nativePaths(String rom) throws IOException;

    /** Their paths, / separated. Call off the main thread. */
    static List<String> paths(File rom) throws IOException {
        return Arrays.asList(nativePaths(rom.getPath()).split("\n"));
    }

    private GameRomfs() { }
}
