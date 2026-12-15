package io.github.zakuro.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Host-side checks of removing a game (GameRemoval.delete, shaderCaches): only what is named goes, the saves and card
 * files behind links stay, and a removal cut short can run again. Run with the platform android.jar on the classpath.
 * Where the host can't make symbolic links, the checks that need them say so and are skipped.
 */
public final class GameRemovalCheck {
    private static final String ID = "000400000011C400", OTHER = "000400000011C500";

    static void require(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static File write(File root, String path) throws IOException {
        File f = new File(root, path);
        GameImport.mkdir(f.getParentFile());
        Files.write(f.toPath(), new byte[100]);
        return f;
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("game-removal").toFile();
        try {
            File files = new File(root, "files"), card = new File(root, "card");
            File save = write(files, "savedata/" + ID + "/user/main");
            write(files, "imports/a/game/game.3ds");
            write(files, "imports/a/code/title.so");
            write(files, "imports/a/data/states/" + ID + "/1.state");
            write(files, "exalt/mods/" + ID + "/Mod/romfs/x");
            File layerCopy = write(files, "exalt/mods/" + ID + ".emblem-copying/Mod/romfs/x");
            File pipelines = write(files, "cache/zakuro/pipelines/" + ID + ".bin"), keys = write(files, "cache/zakuro/pipelines/" + ID + ".keys");
            File programs = write(files, "cache/zakuro/programs/" + ID + ".bin");
            List<File> others = Arrays.asList(write(files, "imports/b/game/game.3ds"), write(files, "exalt/mods/" + OTHER + "/Mod/romfs/x"),
                    write(files, "cache/zakuro/pipelines/" + OTHER + ".bin"), write(card, OTHER + "/game/game.3ds"));

            List<File> caches = GameRemoval.shaderCaches(files, ID);
            require(caches.size() == 3 && caches.containsAll(Arrays.asList(pipelines, keys, programs)), "the game's own shader caches: " + caches);
            require(GameRemoval.shaderCaches(new File(root, "none"), ID).isEmpty(), "no cache folder, no caches");

            File version = new File(files, "imports/a"), dlc = write(card, ID + "/dlc/dlc.cia");
            boolean links = true;
            try {
                Files.createSymbolicLink(new File(version, "data/user").toPath(), save.getParentFile().toPath());
                Files.createSymbolicLink(new File(version, "dlc").toPath(), dlc.getParentFile().toPath());
            } catch (IOException | UnsupportedOperationException e) {
                links = false;
                System.out.println("This host can't make symbolic links: those checks are skipped.");
            }
            require(!StorageDialog.holdsSaves(version), "linked saves aren't in the version");

            List<File> gone = new ArrayList<>(GameStorage.withMoveCopies(new File(files, "exalt/mods/" + ID)));
            gone.addAll(caches);
            gone.add(version);
            long freed = GameRemoval.delete(gone);
            require(freed == 800, "the size of what went, links not counted: " + freed);
            for (File f : gone) require(!f.exists(), f + " is gone");
            require(!layerCopy.exists(), "what an interrupted move left is gone");
            require(save.isFile(), "the in-game save stays");
            if (links) require(dlc.isFile(), "a linked folder is not followed");
            for (File f : others) require(f.isFile(), "another game's " + f + " stays");

            // cut short and run again: what is gone already is passed over
            GameImport.mkdir(version);
            require(GameRemoval.delete(gone) == 0 && !version.exists(), "a second run finishes the first");

            write(files, "imports/c/data/user/main");
            require(StorageDialog.holdsSaves(new File(files, "imports/c")), "saves in the version's own folder are found");
        } finally { GameImport.remove(root); }
        System.out.println("Game removal checks passed.");
    }
}
