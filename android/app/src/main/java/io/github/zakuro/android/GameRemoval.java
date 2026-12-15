package io.github.zakuro.android;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Removes a set-up game: its files on internal storage and on the microSD card, its save states, and what 3comp made
 * from them (compiled code, pictures, shader caches). Its in-game saves and their backups (files/savedata/ID) and its
 * settings stay, so setting the game up again goes on from them.
 */
final class GameRemoval {
    private static final String TAG = "EmblemDS";

    private GameRemoval() { }

    /** Deletes the game and says how much space that freed. The game must not be running. Blocking: a worker thread. */
    static String remove(Context c, String id) throws IOException {
        String name = EmblemGames.entry(id).name;
        boolean cardOut = GameStorage.place(c, id) == GameStorage.Place.CARD_MISSING;
        // no setup or rebuild meanwhile: one of this game would install it again
        ExaltSetup.Workspace job = ExaltSetup.Workspace.begin(new File(c.getFilesDir(), "setup"));
        long freed;
        try (SaveArchive.Guard saves = SaveArchive.lock(c.getFilesDir(), id)) {
            // so there is one version to delete. What can't be put right (its card is out, a damaged record) is no
            // reason to keep the game
            try { GameImport.recover(c, id); }
            catch (IOException e) { Log.w(TAG, "Recovering " + id + " before its removal", e); }
            File version = GameImport.pointed(c, id);
            if (StorageDialog.holdsSaves(version)) throw new IOException("This game's saves are in its own folder (" + version + "), so it can't be removed.");
            // cut short from here on, the game is still listed, as one to set up again or remove
            EmblemGames.setSetupUnfinished(c, id, true);
            freed = delete(files(c, id, version));
            synchronized (GameImport.POINTER_LOCK) {
                File pointer = GameImport.pointer(c, id);
                new AtomicFile(pointer).delete();
                if (EmblemGames.installed(c).contains(id)) throw new IOException("Could not delete " + pointer + ".");
            }
            EmblemGames.setSetupUnfinished(c, id, false);
            EmblemGames.setLaunchFailed(c, id, false);
        } finally { job.end(); }
        return String.format(Locale.ROOT, "%s removed: %.1f GB freed. Its in-game saves are kept.", name, freed / 1e9)
                + (cardOut ? " Its files on the microSD card that isn't in are still there." : "");
    }

    /** Everything that goes, the version last: its links say where the card's folder is. */
    private static List<File> files(Context c, String id, File version) {
        Set<File> files = new LinkedHashSet<>();
        File linked = GameStorage.cardFolder(version), card = GameStorage.card(c);
        // only ever the game's own folder, whatever the link says
        if (linked != null && linked.getName().equals(id)) files.add(linked);
        if (card != null) files.add(new File(card, id));
        files.addAll(GameStorage.withMoveCopies(Exalt.layers(c, id)));
        files.add(ExaltSetup.codeCache(c, id));
        files.add(CartArt.folder(c, id));
        files.add(Backdrop.folder(c, id));
        // named by the title ID, so a ROM hack's cart and its base game share them (GameKey): kept while the other is set up
        String program = GameKey.programId(id);
        boolean shared = EmblemGames.installed(c).stream().anyMatch(other -> !other.equals(id) && GameKey.programId(other).equals(program));
        if (!shared) files.addAll(shaderCaches(c.getFilesDir(), program));
        files.add(version);
        return new ArrayList<>(files);
    }

    /** The game's shader caches: ID.bin, ID.keys and so on (zakuro-gpu's pipeline_cache, under precompile.rs's set_cache_home). */
    static List<File> shaderCaches(File filesDir, String id) {
        List<File> found = new ArrayList<>();
        for (String kind : new String[]{"pipelines", "programs"}) {
            File[] files = new File(filesDir, "cache/zakuro/" + kind).listFiles((dir, name) -> name.startsWith(id + "."));
            if (files != null) java.util.Collections.addAll(found, files);
        }
        return found;
    }

    /** Deletes those of the files and folders that exist (links go, what they point to stays) and gives their size in bytes. */
    static long delete(List<File> files) throws IOException {
        long size = 0;
        for (File f : files) {
            if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            size += StorageDialog.treeSize(f);
            StorageDialog.deleteTree(f);
        }
        return size;
    }
}
