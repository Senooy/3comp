package io.github.zakuro.android;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;

/**
 * The models and textures Mii faces are drawn from and the shared font, which belong to the 3DS's system: kept once,
 * beside the imported Miis, for every game. The Mii ones come from the player's own games, as some carry a copy
 * (mii_assets.rs), by themselves once such a game is set up, or from a file the player picks; the font and the Mii
 * ones also from the system archives an emulator keeps, or a console's font file.
 */
final class MiiAssets {
    /** As a 3DS names the file (runtime.rs MII_RESOURCE). */
    private static final String FILE = "CFL_Res.dat";
    /** The shared font as a block a game maps (runtime.rs SHARED_FONT). */
    private static final String FONT = "shared_font.bin";
    /** The installed games looked through since the app started. */
    private static final Set<String> LOOKED = new HashSet<>();

    private MiiAssets() { }

    static boolean present(Context c) { return new File(Miis.folder(c), FILE).isFile(); }

    /** What is imported, for the settings list. */
    static String summary(Context c) {
        boolean font = new File(Miis.folder(c), FONT).isFile();
        return present(c) ? (font ? "Mii and font imported" : "Mii imported") : font ? "Font imported" : "None";
    }

    /** Takes them from the first installed game that has them, and returns its id; null when none has or they are here. Not on the main thread. */
    static synchronized String fromInstalled(Context c) {
        if (present(c)) return null;
        for (String id : EmblemGames.installed(c)) {
            if (LOOKED.contains(id)) continue;
            try {
                File rom = new File(GameImport.active(c, id), "game/game.3ds");
                boolean found = take(c, ParcelFileDescriptor.open(rom, ParcelFileDescriptor.MODE_READ_ONLY), FILE);
                LOOKED.add(id);
                if (found) return id;
            } catch (IOException e) { Log.w("Miis", "Mii assets from " + id, e); } // its card may be out: looked at again later
        }
        return null;
    }

    /** Takes the shared font or the Mii assets from a system archive, a font file or a game dump, in the place of any from before; what to tell the player. Not on the main thread. */
    static synchronized String add(Context c, Uri uri) throws IOException {
        if (take(c, ExaltSetup.open(c, uri, "game"), FONT)) return "Shared font imported. Games use it the next time they start.";
        return take(c, ExaltSetup.open(c, uri, "game"), FILE) ? "Mii assets imported. Games show Mii faces the next time they start."
                : "This file has no shared font or Mii assets. Pick the system archives (.app) of the shared font and the Mii data from an emulator's nand folder, or a game that has Mii assets, as Animal Crossing: New Leaf does.";
    }

    /** Whether the file had what is kept as name. The descriptor is closed. */
    private static boolean take(Context c, ParcelFileDescriptor file, String name) throws IOException {
        File folder = Miis.folder(c), part = new File(folder, name + ".part");
        try { Files.createDirectories(folder.toPath()); }
        catch (IOException e) { file.close(); throw e; }
        try {
            System.loadLibrary("zakuro_android");
            String problem = name.equals(FONT) ? nativeExtractFont(file.detachFd(), part.getPath()) : nativeExtract(file.detachFd(), part.getPath());
            if (problem == null) {
                Files.move(part.toPath(), new File(folder, name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return true;
            }
            if (problem.isEmpty()) return false;
            throw new IOException(problem);
        } finally { Files.deleteIfExists(part.toPath()); }
    }

    /** Null when they were written to out, empty when the game has none, else what went wrong. Closes the file. */
    private static native String nativeExtract(int file, String out);

    /** The same for the shared font. */
    private static native String nativeExtractFont(int file, String out);
}
