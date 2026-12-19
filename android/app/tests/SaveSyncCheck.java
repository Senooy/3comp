package io.github.zakuro.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/**
 * Two devices, an emulator and one shared folder: SaveSync's decisions, that its files are where Azahar keeps them, and
 * that nobody's saves are ever lost.
 */
public final class SaveSyncCheck {
    private static final String KEY = "00040000001795AB", EXTRA = "000000000000179C"; // a header can name another ID than its title's
    private static final String PROFILE = "Nintendo 3DS/00000000000000000000000000000000/00000000000000000000000000000000";
    private static final String DATA = PROFILE + "/title/00040000/001795ab/data", EXTDATA = PROFILE + "/extdata/00000000/0000179C";
    private static int checks;
    private static void require(boolean value) { checks++; if (!value) throw new AssertionError("Check " + checks); }

    interface Work { void run() throws IOException; }
    private static String refused(Work work) throws IOException {
        try { work.run(); } catch (IOException expected) { checks++; return expected.getMessage(); }
        throw new AssertionError("Nothing was refused after check " + checks);
    }

    private static void put(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }
    private static String get(Path file) throws IOException {
        return Files.exists(file) ? new String(Files.readAllBytes(file), StandardCharsets.UTF_8) : null;
    }

    /** The shared folder, its IDs paths. failAfter: how many more writes work, or -1 for all. */
    private static final class Shared implements SaveSync.Folder {
        final Path dir;
        String id = "folder";
        int failAfter = -1, writes;
        boolean cutShort;
        final List<SaveSync.Outcome> copied = new ArrayList<>();
        Shared(Path dir) throws IOException { this.dir = Files.createDirectories(dir); }
        public String id() { return id; }
        public String root() { return dir.toString(); }
        public String name() { return dir.getFileName().toString(); }
        public void copying(SaveSync.Outcome direction) { copied.add(direction); }
        public List<ImportPlan.Entry> children(String folder) throws IOException {
            List<ImportPlan.Entry> kids = new ArrayList<>();
            try (DirectoryStream<Path> all = Files.newDirectoryStream(Paths.get(folder))) {
                for (Path kid : all) kids.add(new ImportPlan.Entry(kid.toString(), kid.getFileName().toString(), Files.isDirectory(kid), Files.size(kid)));
            }
            return kids;
        }
        public InputStream read(String file) throws IOException {
            byte[] all = Files.readAllBytes(Paths.get(file));
            return new ByteArrayInputStream(all, 0, cutShort ? all.length / 2 : all.length);
        }
        public long modified(String file) throws IOException { return Files.getLastModifiedTime(Paths.get(file)).toMillis(); }
        public String makeFolder(String parent, String name) throws IOException { return Files.createDirectory(Paths.get(parent, name)).toString(); }
        public void write(String parent, String name, File source) throws IOException {
            if (failAfter == 0) throw new IOException("folder unavailable");
            failAfter--; writes++;
            Files.copy(source.toPath(), Paths.get(parent, name), StandardCopyOption.REPLACE_EXISTING);
        }
        public void delete(String file) throws IOException { Files.delete(Paths.get(file)); }

        Path slot(String name) { return dir.resolve(DATA + "/00000001/" + name); }
    }

    private static final class Device {
        final File files;
        final String key;
        Device(Path root) throws IOException { this(root, KEY); }
        Device(Path root, String key) throws IOException { files = Files.createDirectories(root).toFile(); this.key = key; }
        Path user() { return files.toPath().resolve("savedata/" + key + "/user"); }
        Path slot(String name) { return user().resolve("savedata/" + GameKey.programId(key) + "/" + name); }
        Path extra(String name) { return user().resolve("extdata/" + EXTRA + "/" + name); }
        void play(String progress) throws IOException {
            put(slot("main"), progress);
            put(slot("").resolveSibling(GameKey.programId(key) + ".format"), "format record 16");
        }
        String progress() throws IOException { return get(slot("main")); }
        String previous(String name) throws IOException { return get(user().resolveSibling("user.previous").resolve(name)); }
        String previous() throws IOException { return previous("savedata/" + GameKey.programId(key) + "/main"); }
        SaveSync.Result result(Shared folder) throws IOException { return SaveSync.sync(files, key, EXTRA, folder); }
        SaveSync.Outcome sync(Shared folder) throws IOException { return result(folder).outcome; }
        void resolve(Shared folder, boolean useFolder) throws IOException { SaveSync.resolve(files, key, EXTRA, folder, useFolder); }
    }

    private static Map<String, String> files(String... namesAndDigests) {
        Map<String, String> files = new TreeMap<>();
        for (int i = 0; i < namesAndDigests.length; i += 2) files.put(namesAndDigests[i], namesAndDigests[i + 1]);
        return files;
    }

    private static void decisions() {
        Map<String, String> a = files("x", "1", "y", "1"), b = files("x", "2", "y", "1"), c = files("x", "1", "y", "3");
        require(SaveSync.decide(null, null, null) == SaveSync.Outcome.NOTHING);
        require(SaveSync.decide(a, null, null) == SaveSync.Outcome.EXPORTED);
        require(SaveSync.decide(a, null, a) == SaveSync.Outcome.EXPORTED); // the folder's copy was removed
        require(SaveSync.decide(null, a, null) == SaveSync.Outcome.IMPORTED);
        require(SaveSync.decide(a, a, null) == SaveSync.Outcome.NOTHING);
        require(SaveSync.decide(a, b, a) == SaveSync.Outcome.IMPORTED);
        require(SaveSync.decide(b, a, a) == SaveSync.Outcome.EXPORTED);
        require(SaveSync.decide(null, a, a) == SaveSync.Outcome.NOTHING);
        require(SaveSync.decide(null, b, a) == SaveSync.Outcome.IMPORTED);
        require(SaveSync.decide(a, b, null) == SaveSync.Outcome.CONFLICT);
        require(SaveSync.decide(c, b, a) == SaveSync.Outcome.CONFLICT);
        // an export cut short: one file new, one still the old one
        Map<String, String> both = files("x", "2", "y", "3");
        require(SaveSync.decide(both, b, a) == SaveSync.Outcome.EXPORTED);
        require(SaveSync.decide(both, files("y", "3"), null) == SaveSync.Outcome.EXPORTED);
        // a slot deleted there while another moved on here
        require(SaveSync.decide(b, files("x", "1"), a) == SaveSync.Outcome.CONFLICT);
        // a slot made here, a slot deleted here
        require(SaveSync.decide(files("x", "1", "y", "1", "z", "1"), a, a) == SaveSync.Outcome.EXPORTED);
        require(SaveSync.decide(files("x", "1"), a, a) == SaveSync.Outcome.EXPORTED);
    }

    /** Between two devices of this app. */
    private static void devices(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared"));
        Device thor = new Device(root.resolve("thor")), duo = new Device(root.resolve("duo"));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING);
        require(SaveSync.lastSynced(thor.files, KEY, folder) == -1);
        try (DirectoryStream<Path> none = Files.newDirectoryStream(folder.dir)) { require(!none.iterator().hasNext()); }

        thor.play("thor 1");
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED);
        require("thor 1".equals(get(folder.slot("main"))));
        require("format record 16".equals(get(folder.dir.resolve(DATA + "/00000001.metadata"))));
        require(SaveSync.lastSynced(thor.files, KEY, folder) > 0);
        require(duo.sync(folder) == SaveSync.Outcome.IMPORTED);
        require("thor 1".equals(duo.progress()));
        require("format record 16".equals(get(duo.slot("").resolveSibling(KEY + ".format"))));

        // finding them the same again writes nothing and is no new sync
        File base = new File(thor.files, "savedata/" + KEY + "/sync.base");
        require(base.setLastModified(1_000_000));
        int writes = folder.writes;
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING && folder.writes == writes);
        require(SaveSync.lastSynced(thor.files, KEY, folder) == 1_000_000);

        // only the file that changed is written
        duo.play("duo 2");
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED && folder.writes == writes + 1);
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED);
        require("duo 2".equals(thor.progress()) && "thor 1".equals(thor.previous()));
        require(folder.copied.equals(Arrays.asList(SaveSync.Outcome.EXPORTED, SaveSync.Outcome.IMPORTED, SaveSync.Outcome.EXPORTED, SaveSync.Outcome.IMPORTED)));

        // both played: nothing moves until the player picks, and the other copy is kept
        thor.play("thor 3"); duo.play("duo 3");
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED);
        Files.setLastModifiedTime(folder.slot("main"), FileTime.fromMillis(2_000_000_000_000L));
        SaveSync.Result conflict = thor.result(folder);
        require(conflict.outcome == SaveSync.Outcome.CONFLICT && conflict.folderTime == 2_000_000_000_000L);
        require("thor 3".equals(thor.progress()) && "duo 3".equals(get(folder.slot("main"))));
        thor.resolve(folder, true);
        require("duo 3".equals(thor.progress()) && "thor 3".equals(thor.previous()));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING);
        thor.play("thor 4"); duo.play("duo 4");
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED && thor.sync(folder) == SaveSync.Outcome.CONFLICT);
        thor.resolve(folder, false);
        require("thor 4".equals(thor.progress()) && "duo 4".equals(thor.previous()) && "thor 4".equals(get(folder.slot("main"))));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING && duo.sync(folder) == SaveSync.Outcome.IMPORTED);

        // an export cut short is finished, not taken for another device's saves
        put(duo.slot("a"), "slot a"); put(duo.slot("b"), "slot b"); duo.play("duo 5");
        folder.failAfter = 2;
        refused(() -> duo.sync(folder));
        folder.failAfter = -1;
        require("slot b".equals(get(folder.slot("b"))) && "thor 4".equals(get(folder.slot("main"))));
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED && duo.sync(folder) == SaveSync.Outcome.NOTHING);
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED && "duo 5".equals(thor.progress()) && "slot a".equals(get(thor.slot("a"))));

        // a slot deleted on one is deleted on the other, its folder too
        put(thor.slot("deep/er/slot"), "c");
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED && duo.sync(folder) == SaveSync.Outcome.IMPORTED);
        require("c".equals(get(duo.slot("deep/er/slot"))));
        Files.delete(duo.slot("a"));
        SaveArchive.deleteTree(duo.slot("deep"));
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED);
        require(!Files.exists(folder.slot("a")) && !Files.exists(folder.slot("deep")));
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED && !Files.exists(thor.slot("a")) && !Files.exists(thor.slot("deep")));

        // saves deleted here are not brought back until the folder's move on, and never delete the folder's
        SaveArchive.deleteTree(thor.slot(""));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING && "duo 5".equals(get(folder.slot("main"))));
        duo.play("duo 6");
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED && thor.sync(folder) == SaveSync.Outcome.IMPORTED);

        // what was synced with one folder says nothing about another
        folder.id = "other";
        thor.play("thor 7");
        require(thor.sync(folder) == SaveSync.Outcome.CONFLICT);
        // nor does a record that can't be read
        folder.id = "folder";
        Files.write(new File(duo.files, "savedata/" + KEY + "/sync.base").toPath(), "folder\n0123".getBytes(StandardCharsets.UTF_8));
        duo.play("duo 8");
        require(duo.sync(folder) == SaveSync.Outcome.CONFLICT);
    }

    /** With an emulator's own folder, which holds other games and knows nothing of this app. */
    private static void emulator(Path root) throws IOException {
        Shared azahar = new Shared(root.resolve("azahar/sdmc"));
        put(azahar.slot("main"), "pc 1"); put(azahar.dir.resolve(DATA + "/00000001.metadata"), "pc save format");
        put(azahar.dir.resolve(EXTDATA + "/user/more"), "pc extra"); put(azahar.dir.resolve(EXTDATA + "/metadata"), "pc extra format");
        put(azahar.dir.resolve(EXTDATA + "/icon"), "icon"); put(azahar.dir.resolve(EXTDATA + "/boss/news"), "news");
        Path other = azahar.dir.resolve(PROFILE + "/title/00040000/001795ac/data/00000001/main"), installed = azahar.dir.resolve(PROFILE + "/title/00040000/001795ab/content/0.app");
        put(other, "another game"); put(installed, "the game");
        Device thor = new Device(root.resolve("phone"));
        require(thor.sync(azahar) == SaveSync.Outcome.IMPORTED);
        require("pc 1".equals(thor.progress()) && "pc extra".equals(get(thor.extra("more"))));
        require("pc extra format".equals(get(thor.user().resolve("extdata/" + EXTRA + ".format"))));

        thor.play("phone 2"); put(thor.extra("more"), "phone extra"); put(thor.extra("new"), "phone new");
        // the app's other folders are this device's own
        put(thor.user().resolve("extdata/shared/00000000F000000B/gamecoin.dat"), "coins"); put(thor.user().resolve("sdmc/log"), "log");
        require(thor.sync(azahar) == SaveSync.Outcome.EXPORTED);
        require("phone 2".equals(get(azahar.slot("main"))) && "phone extra".equals(get(azahar.dir.resolve(EXTDATA + "/user/more"))));
        require("phone new".equals(get(azahar.dir.resolve(EXTDATA + "/user/new"))));
        require("icon".equals(get(azahar.dir.resolve(EXTDATA + "/icon"))) && "news".equals(get(azahar.dir.resolve(EXTDATA + "/boss/news"))));
        require("another game".equals(get(other)) && "the game".equals(get(installed)));
        put(azahar.slot("main"), "pc 3");
        require(thor.sync(azahar) == SaveSync.Outcome.IMPORTED && "pc 3".equals(thor.progress()));
        require("coins".equals(get(thor.user().resolve("extdata/shared/00000000F000000B/gamecoin.dat"))) && "log".equals(get(thor.user().resolve("sdmc/log"))));

        // the save moved on there and the extra data here: they belong together
        put(azahar.slot("main"), "pc 4"); put(thor.extra("more"), "phone extra 4");
        require(thor.sync(azahar) == SaveSync.Outcome.CONFLICT);
        thor.resolve(azahar, true);
        require("pc 4".equals(thor.progress()) && "phone extra".equals(get(thor.extra("more"))));
        require("pc 3".equals(thor.previous()) && "phone extra 4".equals(thor.previous("extdata/" + EXTRA + "/more")));

        // the picked folder may be any from the emulator's own down to the one with title in it
        for (Path picked : new Path[]{azahar.dir.getParent(), azahar.dir.resolve("Nintendo 3DS"), azahar.dir.resolve(PROFILE).getParent(), azahar.dir.resolve(PROFILE)}) {
            Shared same = new Shared(picked);
            require(new Device(root.resolve("fresh-" + picked.getNameCount())).sync(same) == SaveSync.Outcome.IMPORTED);
        }

        // an empty folder of any name gets the whole layout, so it can be synced with an emulator's sdmc as it is
        for (String name : new String[]{"3comp-saves", "sdmc"}) {
            Shared any = new Shared(root.resolve("any/" + name));
            require(thor.sync(any) == SaveSync.Outcome.EXPORTED && "pc 4".equals(get(any.slot("main"))));
        }
        // one named as part of the layout is that part, and isn't given another inside it
        Shared console = new Shared(root.resolve("hand-made/Nintendo 3DS"));
        require(thor.sync(console) == SaveSync.Outcome.EXPORTED && "pc 4".equals(get(root.resolve("hand-made/" + DATA + "/00000001/main"))));
        for (String name : new String[]{"title", "extdata", "00000000000000000000000000000000"}) {
            Shared inner = new Shared(root.resolve("inner/" + name));
            require(refused(() -> thor.sync(inner)).contains("Nintendo 3DS") && inner.children(inner.root()).isEmpty());
        }

        // a folder made here is one "Import saves from Azahar" knows
        Shared made = new Shared(root.resolve("made"));
        require(thor.sync(made) == SaveSync.Outcome.EXPORTED);
        Device imported = new Device(root.resolve("imported"));
        SaveArchive.restoreAzahar(imported.files, KEY, new FolderSource(), made.root());
        require("pc 4".equals(imported.progress()) && "format record 16".equals(get(imported.slot("").resolveSibling(KEY + ".format"))));

        // an emulator that never made the extra data: ours stays, and joins the folder
        Shared plain = new Shared(root.resolve("plain"));
        put(plain.slot("main"), "pc 9");
        Device duo = new Device(root.resolve("extra-here"));
        put(duo.extra("more"), "duo extra");
        require(duo.sync(plain) == SaveSync.Outcome.IMPORTED && "pc 9".equals(duo.progress()) && "duo extra".equals(get(duo.extra("more"))));
        require("duo extra".equals(get(plain.dir.resolve(EXTDATA + "/user/more"))));
        require(duo.sync(plain) == SaveSync.Outcome.NOTHING);

        // extra data that was only formatted: games expect it beside their save, but it never stands against real extra data
        Shared blank = new Shared(root.resolve("blank"));
        Device formatted = new Device(root.resolve("formatted"));
        formatted.play("1"); Files.createDirectories(formatted.extra("")); put(formatted.extra("").resolveSibling(EXTRA + ".format"), "extra format");
        require(formatted.sync(blank) == SaveSync.Outcome.EXPORTED && formatted.sync(blank) == SaveSync.Outcome.NOTHING);
        require(Files.isDirectory(blank.dir.resolve(EXTDATA + "/user")) && "extra format".equals(get(blank.dir.resolve(EXTDATA + "/metadata"))));
        Device another = new Device(root.resolve("formatted-2"));
        require(another.sync(blank) == SaveSync.Outcome.IMPORTED && Files.isDirectory(another.extra("")) && another.sync(blank) == SaveSync.Outcome.NOTHING);
        put(blank.dir.resolve(EXTDATA + "/user/more"), "pc extra"); another.play("2");
        blank.id = "never seen";
        require(formatted.sync(blank) == SaveSync.Outcome.IMPORTED && "pc extra".equals(get(formatted.extra("more"))));

        // a format record this device lacks is no news, and is never deleted there
        put(plain.dir.resolve(DATA + "/00000001.metadata"), "pc save format");
        require(duo.sync(plain) == SaveSync.Outcome.NOTHING);
        put(duo.slot("main"), "duo 9");
        require(duo.sync(plain) == SaveSync.Outcome.EXPORTED);
        require("pc save format".equals(get(plain.dir.resolve(DATA + "/00000001.metadata"))) && duo.sync(plain) == SaveSync.Outcome.NOTHING);

        // numbered folders alone, with no save in them, don't say where they are
        Shared numbered = new Shared(root.resolve("numbered"));
        Files.createDirectories(numbered.dir.resolve("00000000000000000000000000000000"));
        duo.play("duo 10");
        require(refused(() -> duo.sync(numbered)).contains("Nintendo 3DS"));
        // an emulator's folder with no save in it yet
        Shared empty = new Shared(root.resolve("empty-azahar"));
        Files.createDirectories(empty.dir.resolve("sdmc/Nintendo 3DS"));
        require(duo.sync(empty) == SaveSync.Outcome.EXPORTED && "duo 10".equals(get(empty.dir.resolve("sdmc/" + DATA + "/00000001/main"))));
    }

    /** What else is found in a shared folder, and what must not be taken for saves. */
    private static void clutter(Path root) throws IOException {
        // a folder named in other letter cases is the same one: its save must not be replaced unasked
        Shared cased = new Shared(root.resolve("cased"));
        put(cased.dir.resolve(EXTDATA + "/User/more"), "theirs");
        Device other = new Device(root.resolve("other"));
        other.play("other 1"); put(other.extra("more"), "ours");
        require(other.sync(cased) == SaveSync.Outcome.CONFLICT);
        require("theirs".equals(get(cased.dir.resolve(EXTDATA + "/User/more"))));

        // a record the folder lost goes back beside the same save, while newer extra data comes in: nothing to ask
        Shared lost = new Shared(root.resolve("lost"));
        Device one = new Device(root.resolve("one"));
        one.play("one 1"); put(one.extra("more"), "extra 1");
        require(one.sync(lost) == SaveSync.Outcome.EXPORTED);
        Files.delete(lost.dir.resolve(DATA + "/00000001.metadata"));
        put(lost.dir.resolve(EXTDATA + "/user/more"), "extra 2");
        require(one.sync(lost) == SaveSync.Outcome.IMPORTED);
        require("extra 2".equals(get(one.extra("more"))) && Files.exists(lost.dir.resolve(DATA + "/00000001.metadata")));

        Shared folder = new Shared(root.resolve("cluttered"));
        Device thor = new Device(root.resolve("clutter-thor")), duo = new Device(root.resolve("clutter-duo"));
        thor.play("1");
        // empty folders, which games miss, and an empty file
        Files.createDirectories(thor.slot("replay/none")); put(thor.slot("zero"), "");
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED && duo.sync(folder) == SaveSync.Outcome.IMPORTED);
        require(Files.isDirectory(duo.slot("replay/none")) && "".equals(get(duo.slot("zero"))));
        // one the folder lost (some tools drop them) stays here
        SaveArchive.deleteTree(folder.slot("replay"));
        require(duo.sync(folder) == SaveSync.Outcome.NOTHING);
        put(folder.slot("main"), "2");
        require(duo.sync(folder) == SaveSync.Outcome.IMPORTED && Files.isDirectory(duo.slot("replay/none")));

        for (String name : new String[]{".DS_Store", "desktop.ini", "._main", ".syncthing.3comp-main.tmp"}) put(folder.slot(name), "junk");
        put(folder.slot("main.sync-conflict-20261216-101500-ABCDEFG"), "theirs");
        SaveSync.Result result = duo.result(folder);
        require(result.outcome == SaveSync.Outcome.NOTHING && result.conflictCopies == 1);
        duo.play("3");
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED && "theirs".equals(get(folder.slot("main.sync-conflict-20261216-101500-ABCDEFG"))));
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED && thor.slot("").toFile().list().length == 3);

        // Syncthing at work
        for (String name : new String[]{".syncthing.main.tmp", "~syncthing~main.tmp"}) {
            put(folder.slot("main"), "4"); put(folder.slot(name), "hal");
            require(refused(() -> thor.sync(folder)).contains("Syncthing") && "3".equals(thor.progress()));
            Files.delete(folder.slot(name));
        }
        // a file that ends early
        folder.cutShort = true;
        require(refused(() -> thor.sync(folder)).contains("cut short") && "3".equals(thor.progress()));
        folder.cutShort = false;
        put(folder.slot("main"), "four");
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED && "four".equals(thor.progress()));
    }

    /** A hack and its base game share a title ID, not their saves. */
    private static void hack(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared-hack"));
        Device game = new Device(root.resolve("hacked")), hack = new Device(root.resolve("hacked"), KEY + "-vow");
        game.play("base"); hack.play("hack"); put(hack.extra("more"), "hack extra");
        require(game.sync(folder) == SaveSync.Outcome.EXPORTED && hack.sync(folder) == SaveSync.Outcome.EXPORTED);
        require(game.sync(folder) == SaveSync.Outcome.NOTHING && hack.sync(folder) == SaveSync.Outcome.NOTHING);
        require("base".equals(get(folder.slot("main"))));
        require("hack".equals(get(folder.dir.resolve(PROFILE + "/title/00040000/001795ab-vow/data/00000001/main"))));
        require("hack extra".equals(get(folder.dir.resolve(PROFILE + "/extdata/00000000/0000179C-vow/user/more"))));
        require(new Device(root.resolve("hacked-2"), KEY + "-vow").sync(folder) == SaveSync.Outcome.IMPORTED);
    }

    /** Two installs here that use one extra data archive, as the Fates versions do, each with slots of its own in it. */
    private static void sharers(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared"));
        Device conquest = new Device(root.resolve("thor")), birthright = new Device(root.resolve("thor"), "0004000000179400");
        conquest.play("conquest"); put(conquest.extra("slots"), "conquest's");
        birthright.play("birthright"); put(birthright.extra("slots"), "birthright's");
        require(conquest.sync(folder) == SaveSync.Outcome.EXPORTED);
        require(birthright.sync(folder) == SaveSync.Outcome.CONFLICT);
        birthright.resolve(folder, false);
        Path slots = folder.dir.resolve(EXTDATA + "/user/slots");
        require("birthright's".equals(get(slots)));
        // never replaced unasked, though it had not changed since its last sync
        require(conquest.sync(folder) == SaveSync.Outcome.CONFLICT);
        require("conquest's".equals(get(conquest.extra("slots"))));
        conquest.resolve(folder, true);
        require("birthright's".equals(get(conquest.extra("slots"))) && "conquest".equals(conquest.progress()));
        require("conquest's".equals(conquest.previous("extdata/" + EXTRA + "/slots")));
        // in step from here on, they pass it on as a 3DS's one copy would
        require(birthright.sync(folder) == SaveSync.Outcome.NOTHING);
        put(birthright.extra("slots"), "both's");
        require(birthright.sync(folder) == SaveSync.Outcome.EXPORTED);
        require(conquest.sync(folder) == SaveSync.Outcome.IMPORTED);
        require("both's".equals(get(conquest.extra("slots"))));
    }

    /** Answers and syncs that stop halfway: the copy not chosen stays whole, and nothing is asked twice. */
    private static void interrupted(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared"));
        Device thor = new Device(root.resolve("thor")), duo = new Device(root.resolve("duo"));
        thor.play("thor"); put(thor.slot("second"), "thor too");
        duo.play("duo"); put(duo.slot("second"), "duo too");
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED);
        require(duo.sync(folder) == SaveSync.Outcome.CONFLICT);
        folder.failAfter = 1;
        refused(() -> duo.resolve(folder, false));
        folder.failAfter = -1;
        require(duo.sync(folder) == SaveSync.Outcome.EXPORTED);
        require("duo".equals(get(folder.slot("main"))) && "duo too".equals(get(folder.slot("second"))));
        require("thor".equals(duo.previous()) && "thor too".equals(duo.previous("savedata/" + KEY + "/second")));
        require(duo.sync(folder) == SaveSync.Outcome.NOTHING);

        // the save comes in, then this device's extra data can't go out
        put(thor.extra("slots"), "thor's");
        folder.failAfter = 0;
        refused(() -> thor.sync(folder));
        folder.failAfter = -1;
        require("duo".equals(thor.progress()));
        thor.play("thor 2");
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED);
        require("thor 2".equals(get(folder.slot("main"))) && "thor's".equals(get(folder.dir.resolve(EXTDATA + "/user/slots"))));
    }

    /** A record of the format on one side only is no change to a save. */
    private static void loneRecords(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared"));
        Device thor = new Device(root.resolve("thor"));
        Path record = folder.dir.resolve(DATA + "/00000001.metadata");
        put(folder.slot("main"), "emulator"); put(record, "its record");
        put(thor.slot("main"), "thor");
        require(thor.sync(folder) == SaveSync.Outcome.CONFLICT);
        thor.resolve(folder, false);
        require("thor".equals(get(folder.slot("main"))) && "its record".equals(get(record)));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING);
        require("emulator".equals(thor.previous()));
        // nor does extra data that was only formatted, coming in later, take the place of the copy not chosen
        Files.createDirectories(folder.dir.resolve(EXTDATA + "/user")); put(folder.dir.resolve(EXTDATA + "/metadata"), "extra format");
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED && Files.isDirectory(thor.extra("")));
        require("extra format".equals(get(thor.extra("").resolveSibling(EXTRA + ".format"))));
        require("emulator".equals(thor.previous()) && "thor".equals(thor.progress()));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING);
        // only here: the folder gets it, and an edit there still comes in
        thor.play("thor 2");
        Files.delete(record);
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED);
        require("format record 16".equals(get(record)) && "thor 2".equals(get(folder.slot("main"))));
        Files.delete(record);
        put(folder.slot("main"), "emulator 2");
        require(thor.sync(folder) == SaveSync.Outcome.IMPORTED);
        require("emulator 2".equals(thor.progress()));
        require(thor.sync(folder) == SaveSync.Outcome.EXPORTED && "format record 16".equals(get(record)));
        require(thor.sync(folder) == SaveSync.Outcome.NOTHING && "emulator 2".equals(thor.progress()));
    }

    /** Names that differ only in case can't both be kept everywhere. */
    private static void caseClash(Path root) throws IOException {
        Shared folder = new Shared(root.resolve("shared"));
        Device thor = new Device(root.resolve("thor"));
        put(folder.slot("Deep/slot"), "folder");
        put(thor.slot("deep/slot"), "thor");
        require(thor.sync(folder) == SaveSync.Outcome.CONFLICT);
        int writes = folder.writes;
        require(refused(() -> thor.resolve(folder, false)).contains("\"Deep\""));
        require(folder.writes == writes && "folder".equals(get(folder.slot("Deep/slot"))) && "thor".equals(get(thor.slot("deep/slot"))));
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("save-sync-check-");
        try {
            decisions();
            devices(root);
            emulator(root);
            clutter(root);
            hack(root);
            sharers(root.resolve("sharers"));
            interrupted(root.resolve("interrupted"));
            loneRecords(root.resolve("loneRecords"));
            caseClash(root.resolve("caseClash"));
        } finally {
            try (java.util.stream.Stream<Path> all = Files.walk(root)) {
                all.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
        System.out.println("SaveSyncCheck: " + checks + " checks passed");
    }
}
