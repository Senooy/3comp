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
 * The models and textures Mii faces are drawn from, which belong to the 3DS's system: kept once, beside the imported
 * Miis, for every game. They come from the player's own games, as some carry a copy (mii_assets.rs), by themselves
 * once such a game is set up or from a file the player picks.
 */
final class MiiAssets {
    /** As a 3DS names the file (runtime.rs MII_RESOURCE). */
    private static final String FILE = "CFL_Res.dat";
    /** The installed games looked through since the app started. */
    private static final Set<String> LOOKED = new HashSet<>();

    private MiiAssets() { }

    static boolean present(Context c) { return new File(Miis.folder(c), FILE).isFile(); }

    /** Takes them from the first installed game that has them, and returns its id; null when none has or they are here. Not on the main thread. */
    static synchronized String fromInstalled(Context c) {
        if (present(c)) return null;
        for (String id : EmblemGames.installed(c)) {
            if (LOOKED.contains(id)) continue;
            try {
                File rom = new File(GameImport.active(c, id), "game/game.3ds");
                boolean found = take(c, ParcelFileDescriptor.open(rom, ParcelFileDescriptor.MODE_READ_ONLY));
                LOOKED.add(id);
                if (found) return id;
            } catch (IOException e) { Log.w("Miis", "Mii assets from " + id, e); } // its card may be out: looked at again later
        }
        return null;
    }

    /** Takes them from a game dump or the file itself, in the place of any from before; what to tell the player. Not on the main thread. */
    static synchronized String add(Context c, Uri uri) throws IOException {
        return take(c, ExaltSetup.open(c, uri, "game")) ? "Mii assets imported. Games show Mii faces the next time they start."
                : "This game doesn't come with Mii assets. Animal Crossing: New Leaf does.";
    }

    /** Whether the file had them. The descriptor is closed. */
    private static boolean take(Context c, ParcelFileDescriptor file) throws IOException {
        File folder = Miis.folder(c), part = new File(folder, FILE + ".part");
        try { Files.createDirectories(folder.toPath()); }
        catch (IOException e) { file.close(); throw e; }
        try {
            System.loadLibrary("zakuro_android");
            String problem = nativeExtract(file.detachFd(), part.getPath());
            if (problem == null) {
                Files.move(part.toPath(), new File(folder, FILE).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return true;
            }
            if (problem.isEmpty()) return false;
            throw new IOException(problem);
        } finally { Files.deleteIfExists(part.toPath()); }
    }

    /** Null when they were written to out, empty when the game has none, else what went wrong. Closes the file. */
    private static native String nativeExtract(int file, String out);
}
