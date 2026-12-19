package io.github.zakuro.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/** Host checks of how a mod's folder becomes layers; the layouts are those of real mods, as downloaded. */
public final class ModLayoutCheck {
    private static final String US = "00040000000A0500", EU = "000400000009F100";

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static void file(File root, String path, String text) throws IOException {
        File f = new File(root, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes());
    }

    /** Awakening's US and EU cart codes, the region each runs as; ORAS's ends in A, as worldwide carts do. */
    private static final Map<String, String> PRODUCT = new HashMap<>();
    static { PRODUCT.put(US, "CTR-P-AFEE"); PRODUCT.put(EU, "CTR-P-AFEP"); }

    private static ModLayout.Result detect(File folder, String id) throws IOException {
        return detect(folder, id, PRODUCT.get(id));
    }

    private static ModLayout.Result detect(File folder, String id, String product) throws IOException {
        return detect(folder, id, product, null);
    }

    private static ModLayout.Result detect(File folder, String id, String product, List<String> game) throws IOException {
        return ModLayout.detect(new FolderSource(), new ImportPlan.Entry(folder.getPath(), folder.getName(), true, -1), "Pack", id, product,
                () -> game);
    }

    /** Some of the RomFS paths of Mario Kart 7, Awakening and Super Mario 3D Land, spelled as the games spell them. */
    private static final List<String> ROMFS = Arrays.asList("Common.szs", "Course/Gsfc_RainbowRoad.szs", "Course/Gctr_RainbowRoad.szs",
            "banner/US/banner.bnr", "banner/EU/banner.bnr", "map/unit/a.ctpk.lz", "GameData/GameData.bin.lz", "ObjectData/Mario.szs", "a/0/0/8");

    private static void refused(File folder, String id, String why) throws IOException {
        try { detect(folder, id, PRODUCT.get(id), ROMFS); throw new AssertionError(folder.getName() + " was accepted"); }
        catch (IOException expected) { check(expected.getMessage().contains(why), expected.getMessage()); }
    }

    private static Set<String> set(String... items) { return new TreeSet<>(Arrays.asList(items)); }

    /** Mods with none of the layout folders, as GameBanana has them: loose game files and code patches under other names. */
    private static void looseMods(File base) throws Exception {
        // SNES Rainbow Road HD (GameBanana mod 345615): one track file and nothing else
        File road = new File(base, "snes_rainbow_road_hd");
        file(road, "Gsfc_RainbowRoad.szs", "t");
        ModLayout.Result r = detect(road, US, PRODUCT.get(US), ROMFS);
        check(r.layers.size() == 1 && files(r.layers.get(0)).equals(set("romfs/Course/Gsfc_RainbowRoad.szs")), "loose track " + files(r.layers.get(0)));
        check(r.notes.toString().contains("Course/Gsfc_RainbowRoad.szs"), "where it went is said: " + r.notes);
        // without the game's files nothing is guessed, and the refusal says what is there
        check(detect(road, US) == null, "a loose file with no game to look in is no mod");
        ImportPlan.Entry entry = new ImportPlan.Entry(road.getPath(), road.getName(), true, -1);
        String why = ModLayout.refusal(new FolderSource(), entry, "archive", US, false);
        check(why.contains("Gsfc_RainbowRoad.szs") && why.contains("set up"), why);
        check(ModLayout.refusal(new FolderSource(), entry, "archive", US, true).contains("could be placed"), "a set-up game");

        // the game's folders without a romfs folder above them, a wrapper, a new file among them, notes and macOS files
        File bare = new File(base, "bare");
        file(bare, "Sprites v2/map/unit/a.ctpk.lz", "a"); file(bare, "Sprites v2/map/unit/new.ctpk.lz", "n");
        file(bare, "Sprites v2/GameData/GameData.bin.lz", "g"); file(bare, "Sprites v2/GameData/extra.bin.lz", "e");
        file(bare, "Sprites v2/README.txt", "r"); file(bare, "__MACOSX/._x", "x");
        r = detect(bare, US, PRODUCT.get(US), ROMFS);
        check(files(r.layers.get(0)).equals(set("romfs/map/unit/a.ctpk.lz", "romfs/map/unit/new.ctpk.lz", "romfs/GameData/GameData.bin.lz", "romfs/GameData/extra.bin.lz")),
                "bare folders " + files(r.layers.get(0)));
        check(r.notes.toString().contains("README.txt") && !r.notes.toString().contains("__MACOSX"), r.notes.toString());
        // a patch with a read-me needs none of the game's own names: setup takes it before the game is built
        File patch = new File(base, "patch");
        file(patch, "60fps.ips", "p"); file(patch, "README.txt", "r");
        r = ModLayout.detect(new FolderSource(), new ImportPlan.Entry(patch.getPath(), patch.getName(), true, -1), "Pack", US, PRODUCT.get(US),
                () -> { throw new AssertionError("the game's files were asked for"); });
        check(r.layers.size() == 1 && r.notes.toString().contains("README.txt"), "a patch with a read-me " + r.notes);
        // only new files, two of the game's folders deep
        File added = new File(base, "added");
        file(added, "map/unit/new.ctpk.lz", "n");
        check(files(detect(added, US, PRODUCT.get(US), ROMFS).layers.get(0)).equals(set("romfs/map/unit/new.ctpk.lz")), "new files");
        // a folder of the mod's own, not the game's: the file is found by its name
        File own = new File(base, "own");
        file(own, "yoshi3dland/mario.szs", "m");
        check(files(detect(own, US, PRODUCT.get(US), ROMFS).layers.get(0)).equals(set("romfs/ObjectData/Mario.szs")), "by name, in the game's spelling");

        // a name the game has twice, and two files for one place, are not guessed
        File banner = new File(base, "banner");
        file(banner, "banner.bnr", "b");
        refused(banner, US, "could be any of 2 files");
        File versions = new File(base, "versions");
        file(versions, "Red/Gsfc_RainbowRoad.szs", "r"); file(versions, "Blue/Gsfc_RainbowRoad.szs", "b");
        refused(versions, US, "versions to choose from");
        // a save and a bare archive number name no place
        File save = new File(base, "save");
        file(save, "main", "s"); file(save, "8", "g"); file(save, "Custom.chpack", "c");
        check(detect(save, US, PRODUCT.get(US), ROMFS) == null, "a save and a character pack are no mod");
        // another game's title folder is left out
        File elsewhere = new File(base, "elsewhere");
        file(elsewhere, EU + "/Gsfc_RainbowRoad.szs", "r");
        check(detect(elsewhere, US, PRODUCT.get(US), ROMFS) == null, "another game's folder");

        // a texture pack with a file the game also has stays a texture pack
        File textures = new File(base, "hd");
        file(textures, "HD/tex1_64x64_0123456789ABCDEF_1.png", "p"); file(textures, "Common.szs", "s");
        check(detect(textures, US, PRODUCT.get(US), ROMFS) == null, "a texture pack is not a loose mod");

        // Continuous Player Phase Music (GameBanana mod 732496): two versions of one patch, never both on
        File music = new File(base, "continuous_player_music");
        file(music, "Continuous_Player_Music With Combat.ips", "c"); file(music, "Continuous_Player_Music.ips", "p");
        r = detect(music, US);
        check(r.layers.size() == 2 && r.layers.get(0).choice && r.layers.get(1).choice, "two choices: " + names(r));
        check(files(layer(r, "Continuous_Player_Music")).equals(set("ips/Continuous_Player_Music.ips")) && layer(r, "Continuous_Player_Music").changesCode(), "a choice's patch");
        check(r.notes.toString().contains("switched off"), r.notes.toString());
        // one patch is the mod
        File one = new File(base, "one_patch");
        file(one, "60fps/fps.ips", "f");
        r = detect(one, US);
        check(r.layers.size() == 1 && !r.layers.get(0).choice && files(r.layers.get(0)).equals(set("ips/fps.ips")), "one patch " + names(r));
        // what comes with a patch and can't be placed is named, with a set-up game or without
        File extra = new File(base, "extra");
        file(extra, "fps.ips", "f"); file(extra, "unknown.szs", "u");
        check(detect(extra, US).notes.toString().contains("unknown.szs"), "left out, game not set up");
        check(detect(extra, US, PRODUCT.get(US), ROMFS).notes.toString().contains("unknown.szs"), "left out, no such file");
        // the same name in two folders
        File twice = new File(base, "twice");
        file(twice, "Easy/fix.ips", "e"); file(twice, "Hard/fix.ips", "h");
        r = detect(twice, US);
        check(names(r).equals("[Easy fix, Hard fix]") || names(r).equals("[Hard fix, Easy fix]"), names(r));
        // patches named by region follow the region rule
        File regions = new File(base, "regions");
        file(regions, "patch/NA.ips", "na"); file(regions, "patch/EU.ips", "eu");
        r = detect(regions, EU);
        check(r.layers.size() == 1 && files(r.layers.get(0)).equals(set("code/code.ips")) && r.layers.get(0).files.get(0).source.name.equals("EU.ips"), "the EU patch");
        File japan = new File(base, "japan");
        file(japan, "JP.ips", "jp");
        refused(japan, US, "(NA)");
    }

    private static Set<String> files(ModLayout.Layer layer) {
        Set<String> out = new TreeSet<>();
        for (ModLayout.Item item : layer.files) out.add(item.destination);
        return out;
    }

    private static ModLayout.Layer layer(ModLayout.Result r, String name) {
        for (ModLayout.Layer l : r.layers) if (l.name.equals(name)) return l;
        throw new AssertionError("no layer " + name + " in " + names(r));
    }

    private static String names(ModLayout.Result r) { List<String> n = new ArrayList<>(); for (ModLayout.Layer l : r.layers) n.add(l.name); return n.toString(); }

    private static void stageDirtyLayers(File base) throws Exception {
        File layers = new File(base, "dirty-layers"), target = new File(base, "dirty-target");
        file(layers, "First/code/code.bin", "first");
        file(layers, "Second/code/code.bin", "second");
        file(layers, "Second/romfs/second.bin", "changed");
        try {
            Exalt.stageLayers(layers, Arrays.asList(new Exalt.Layer("First", true), new Exalt.Layer("Second", true)), target, true);
            throw new AssertionError("conflicting code replacements were staged");
        } catch (IOException expected) {
            check(expected.getMessage().contains("both replace"), expected.getMessage());
        }
        check(Exalt.layersDirty(layers), "staging failure leaves a marker on disk");
        Exalt.stageLayers(layers, Collections.singletonList(new Exalt.Layer("Second", true)), target, true);
        check(new File(target, "romfs/second.bin").isFile(), "the chosen layer is staged");
        check(!Exalt.layersDirty(layers), "successful staging clears the marker");
    }

    private static void movieReplacement(File base) throws Exception {
        long mb = 1L << 20;
        Exalt.checkMovieEncodeSpace(1536 * mb, 0, true);
        Exalt.checkMovieEncodeSpace(1280 * mb, 512 * mb, false);
        long[][] tooSmall = {{1536 * mb - 1, 0}, {1280 * mb - 1, 512 * mb}, {1280 * mb, 512 * mb - 1}};
        for (long[] free : tooSmall) {
            try {
                Exalt.checkMovieEncodeSpace(free[0], free[1], free[1] == 0);
                throw new AssertionError("insufficient encode space was accepted");
            } catch (IOException expected) {
                check(expected.getMessage().contains(free[0] == 1280 * mb ? "app storage" : "destination"), expected.getMessage());
            }
        }

        File parent = new File(base, "movie-replacement");
        File live = new File(parent, "movies"), parked = new File(parent, "movies.exalt-old");
        File stage = new File(parent, "movies.exalt-new");
        file(live, "movies.json", "old");
        file(stage, "movies.json", "new");

        Files.move(live.toPath(), parked.toPath());
        Exalt.recoverMovies(parent);
        check(Files.readString(new File(live, "movies.json").toPath()).equals("old"), "restored the parked set");

        Files.move(live.toPath(), parked.toPath());
        Files.move(stage.toPath(), live.toPath());
        Exalt.recoverMovies(parent);
        Exalt.recoverMovies(parent);
        check(!parked.exists() && Files.readString(new File(live, "movies.json").toPath()).equals("new"),
                "kept the promoted set and removed the parked one");

        file(stage, "movies.json", "replacement");
        Exalt.replaceMovies(parent, stage);
        check(!stage.exists() && !parked.exists() && Files.readString(new File(live, "movies.json").toPath()).equals("replacement"),
                "normal import promoted the replacement and removed the previous set");
    }

    /** A mod's (or HD movies') files are copied only when their sizes fit the free space, and no file may give more than its size. */
    private static void copyBudget(File base) throws Exception {
        File source = new File(base, "budget-source"), stage = new File(base, "budget-stage");
        file(source, "ten.bin", "0123456789"); check(stage.mkdirs(), "stage");
        String path = new File(source, "ten.bin").getPath();
        long[] done = Exalt.copyAll(new FolderSource(), Collections.singletonList(copy(path, -1, new File(stage, "unknown.bin"))), stage, null);
        check(done[0] == 10 && done[1] == 1 && new File(stage, "unknown.bin").length() == 10, "a size the source does not give is taken from its file");
        Object[][] refused = {{1L << 50, "free space"}, {5L, "grew"}, {20L, "cut short"}};
        for (Object[] bad : refused) {
            File out = new File(stage, "out-" + bad[0]);
            try {
                Exalt.copyAll(new FolderSource(), Collections.singletonList(copy(path, (Long) bad[0], out)), stage, null);
                throw new AssertionError("copy with size " + bad[0] + " was accepted");
            } catch (IOException expected) { check(expected.getMessage().contains((String) bad[1]), expected.getMessage()); }
            if ((Long) bad[0] > 20) check(!out.exists(), "nothing written when the space is short");
        }
    }
    /**
     * HD movies are refused at import unless the player can use their index safely. (Parsing movies.json is org.json's,
     * a stub on the host: these check the rules the parsed index must meet.)
     */
    private static void movieIndex(File base) throws Exception {
        File dir = new File(base, "movies"); check(dir.mkdirs(), "movies folder");
        Files.write(new File(dir, "MovieOP.thumbs").toPath(), new byte[5 * Exalt.MOVIE_THUMB]);
        Files.write(new File(dir, "MovieOP.h264").toPath(), new byte[100]);
        units(dir, 0 << 1 | 1, 40 << 1, 100 << 1);
        int[] canvas = {2048, 1024}, picture = {1600, 960};
        movies(dir, canvas, picture, null, movie("MovieOP", 5, 3));
        movies(dir, new int[]{512, 256}, new int[]{400, 240}, null, movie("MovieOP", 5, 0));
        Files.write(new File(dir, "B_s13_F.thumbs").toPath(), new byte[Exalt.MOVIE_THUMB]);
        movies(dir, canvas, picture, null, movie("MovieOP", 5, 3), movie("B_s13_F", 1, 1));

        movies(dir, canvas, new int[]{1600, 961}, "not a frame's size", movie("MovieOP", 5, 3));
        movies(dir, new int[]{512 * 9, 256 * 9}, new int[]{400 * 9, 240 * 9}, "not a frame's size", movie("MovieOP", 5, 3));
        movies(dir, canvas, picture, "no movies");
        for (String name : new String[]{"", "..", "../MovieOP", "a/b", "a\\b", "Movie.OP", "CON", "Movie OP"})
            movies(dir, canvas, picture, "is named", movie(name, 5, 3));
        movies(dir, canvas, picture, "listed twice", movie("MovieOP", 5, 3), movie("movieop", 5, 3));
        movies(dir, canvas, picture, ".thumbs is missing", movie("Movie01", 5, 3));
        movies(dir, canvas, picture, ".thumbs is missing or not", movie("MovieOP", 6, 3));
        movies(dir, canvas, picture, "frames", movie("MovieOP", 0, 0));
        movies(dir, canvas, picture, "more than its 3 pairs", movie("MovieOP", 5, 4));
        // all thumbnails are held in memory by the player: their total is bounded from the declared counts, files unread
        long half = Exalt.MOVIE_THUMBS_BYTES / Exalt.MOVIE_THUMB / 2 + 1;
        movies(dir, canvas, picture, "in all", movie("Movie01", half, 0), movie("Movie02", half, 0));
        // the review's crash: an index claiming a unit past the end of the video
        units(dir, 0 << 1 | 1, 40 << 1, 1000 << 1);
        movies(dir, canvas, picture, "not at the video's 100 bytes", movie("MovieOP", 5, 3));
        units(dir, 0 << 1, 40 << 1, 100 << 1);
        movies(dir, canvas, picture, "key frame", movie("MovieOP", 5, 3));
        units(dir, 0 << 1 | 1, 60 << 1, 40 << 1, 100 << 1);
        movies(dir, canvas, picture, "out of order", movie("MovieOP", 5, 3));
        units(dir, 100 << 1 | 1);
        movies(dir, canvas, picture, "words", movie("MovieOP", 5, 3));
        units(dir, 0 << 1 | 1, 1, 2, 3, 100 << 1);
        movies(dir, canvas, picture, "words", movie("MovieOP", 5, 3));
        check(new File(dir, "MovieOP.h264").delete(), "delete video");
        movies(dir, canvas, picture, "both", movie("MovieOP", 5, 3));

        // checked before anything is parsed
        try { Exalt.checkMovies(new File(base, "no-movies")); throw new AssertionError("a folder without movies.json was accepted"); }
        catch (IOException expected) { check(expected.getMessage().contains("missing"), expected.getMessage()); }
        try (java.io.RandomAccessFile index = new java.io.RandomAccessFile(new File(dir, "movies.json"), "rw")) { index.setLength(Exalt.MOVIE_INDEX_BYTES + 1); }
        try { Exalt.checkMovies(dir); throw new AssertionError("an oversized movies.json was accepted"); }
        catch (IOException expected) { check(expected.getMessage().contains("larger than"), expected.getMessage()); }
        Files.delete(new File(dir, "movies.json").toPath());
    }
    private static Exalt.MovieEntry movie(String name, long frames, int hdPairs) { return new Exalt.MovieEntry(name, frames, hdPairs); }
    private static void units(File dir, long... words) throws IOException {
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(words.length * Exalt.MOVIE_UNIT).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (long word : words) out.putLong(word);
        Files.write(new File(dir, "MovieOP.units").toPath(), out.array());
    }
    /** Checks the index; refusal null means it must pass, else the message must hold it. */
    private static void movies(File dir, int[] canvas, int[] picture, String refusal, Exalt.MovieEntry... movies) throws IOException {
        try { Exalt.checkMovies(dir, canvas, picture, Arrays.asList(movies)); }
        catch (IOException e) {
            if (refusal != null && e.getMessage().contains(refusal)) return;
            throw new AssertionError("expected " + (refusal == null ? "success" : refusal) + ": " + e.getMessage(), e);
        }
        if (refusal != null) throw new AssertionError("accepted, expected " + refusal);
    }
    private static Exalt.Copy copy(String path, long size, File to) {
        return new Exalt.Copy(new ImportPlan.Entry(path, new File(path).getName(), false, size), to);
    }

    /** The paths of the files under dir, / separated, and the text of each. */
    private static Map<String, String> tree(File dir) throws IOException {
        Map<String, String> out = new TreeMap<>();
        if (!dir.exists()) return out;
        try (java.util.stream.Stream<java.nio.file.Path> walk = Files.walk(dir.toPath())) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) walk::iterator)
                if (Files.isRegularFile(p)) out.put(dir.toPath().relativize(p).toString().replace('\\', '/'), new String(Files.readAllBytes(p)));
        }
        return out;
    }

    /**
     * Apply swaps the mods folder all or nothing: two layers replacing the game's code.bin are refused before anything
     * changes, so the runtime never sees half of a set of mods (which it can't tell from a whole one).
     */
    private static void stageAllOrNothing(File base) throws Exception {
        File layers = new File(base, "stage-layers"), mods = new File(base, "stage-mods");
        file(layers, "A/romfs/a.bin", "a"); file(layers, "A/code/code.bin", "code A"); file(layers, "A/textures/t.png", "t");
        file(layers, "B/romfs/b.bin", "b"); file(layers, "B/ips/x.ips", "x"); file(layers, "B/code/code.ips", "ci");
        file(layers, "C/romfs/c.bin", "c"); file(layers, "C/code/code.bin", "code C");
        file(mods, "romfs/old.bin", "old"); file(mods, "ips/old.ips", "old"); file(mods, "code.bin", "old code"); file(mods, "textures/pack.png", "p");
        Exalt.Layer a = new Exalt.Layer("A", true), b = new Exalt.Layer("B", true), c = new Exalt.Layer("C", true);

        Exalt.stage(layers, Arrays.asList(a, b, new Exalt.Layer("C", false)), mods, true);
        Map<String, String> applied = tree(mods);
        Map<String, String> expected = new TreeMap<>();
        expected.put("romfs/a.bin", "a"); expected.put("romfs/b.bin", "b"); expected.put("code.bin", "code A");
        expected.put("ips/02-B-x.ips", "x"); expected.put("ips/02-B-code.ips", "ci");
        expected.put("textures/pack.png", "p"); expected.put("textures/" + Exalt.LAYER_TEXTURES + "/A/t.png", "t");
        check(applied.equals(expected), "applied: " + applied);

        try { Exalt.stage(layers, Arrays.asList(a, b, c), mods, true); throw new AssertionError("two code.bin layers were applied"); }
        catch (IOException expected2) { check(expected2.getMessage().contains("both replace"), expected2.getMessage()); }
        check(tree(mods).equals(applied), "a refused Apply changed the mods folder: " + tree(mods));
        String[] left = mods.list((dir, name) -> name.endsWith(".exalt-new") || name.endsWith(".exalt-old"));
        check(left != null && left.length == 0, "staging left behind: " + Arrays.toString(left));

        Exalt.stage(layers, Collections.emptyList(), mods, true);
        Map<String, String> none = new TreeMap<>(); none.put("textures/pack.png", "p");
        check(tree(mods).equals(none), "no layers on leaves the pack alone: " + tree(mods));
    }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("modlayout").toFile();
        stageAllOrNothing(base);

        // the 3DSFE mod loader's SD layout, several games in one archive
        File qol = new File(base, "qol/mods");
        for (String id : new String[]{US, EU}) {
            file(qol, id + "/ips/b_fix.ips", "b"); file(qol, id + "/ips/a_fix.IPS", "a"); file(qol, id + "/ips/readme.txt", "x");
            file(qol, id + "/modpacks/voice select/romfs/sound/v.bcwav", "v");
            file(qol, id + "/modpacks/lvup/romfs/m/common/c.bin", "c");
        }
        ModLayout.Result r = detect(qol, US);
        check(r.layers.size() == 3, "layers: " + names(r));
        check(files(layer(r, "Pack")).equals(new TreeSet<>(Arrays.asList("ips/a_fix.IPS", "ips/b_fix.ips"))), "patches: " + files(layer(r, "Pack")));
        check(files(layer(r, "voice select")).equals(Collections.singleton("romfs/sound/v.bcwav")), "voice select");
        check(layer(r, "Pack").changesCode() && !layer(r, "lvup").changesCode(), "which layers change code");

        // a Luma folder with a code patch per region, as Unofficial Gay Awakening ships it
        File uga = new File(base, "UGA_full");
        file(uga, "romfs/m/E/a.bin", "a"); file(uga, "romfs/data/p.bin", "p");
        file(uga, "code patches/NA.ips", "na"); file(uga, "code patches/EU.ips", "eu"); file(uga, "code patches/JP.ips", "jp");
        file(uga, "Optional Files/Village Lad/romfs/x.bin", "x"); file(uga, "citra only/RelianceList.bin.lz", "r"); file(uga, "README.txt", "r");
        r = detect(uga, US);
        check(r.layers.size() == 1 && r.layers.get(0).name.equals("UGA_full"), "uga layers " + names(r));
        check(files(r.layers.get(0)).contains("code/code.ips") && files(r.layers.get(0)).contains("romfs/m/E/a.bin"), "uga files " + files(r.layers.get(0)));
        for (ModLayout.Item item : r.layers.get(0).files) if (item.destination.equals("code/code.ips")) check(item.source.name.equals("NA.ips"), "the US patch, not " + item.source.name);
        check(r.notes.toString().contains("Optional Files"), "optional files are reported: " + r.notes);
        // this game is the US one: its region's patch is chosen by name, and a game without one is told
        r = detect(uga, EU);
        for (ModLayout.Item item : r.layers.get(0).files) if (item.destination.equals("code/code.ips")) check(item.source.name.equals("EU.ips"), "the EU patch for the EU game");
        File naOnly = new File(base, "na_only");
        file(naOnly, "romfs/a.bin", "a"); file(naOnly, "code patches/NA.ips", "na");
        // a mod without this region's code patch is refused: its files alone would be half the mod
        try { detect(naOnly, EU); throw new AssertionError("a mod without the EU code patch was accepted for the EU game"); }
        catch (IOException expected) { check(expected.getMessage().contains("(EU)"), expected.getMessage()); }
        // a worldwide cart (code ending in A, ORAS) runs as a US console's game, as the runtime tells it (cfg.rs)
        r = detect(uga, "000400000011C400", "CTR-P-ECRA");
        for (ModLayout.Item item : r.layers.get(0).files) if (item.destination.equals("code/code.ips")) check(item.source.name.equals("NA.ips"), "ORAS takes the NA patch, not " + item.source.name);
        check(files(r.layers.get(0)).contains("code/code.ips"), "ORAS gets a code patch");
        // a region not known is never guessed; a patch named for the title id needs no region
        try { detect(uga, "0004000000ABCD00", null); throw new AssertionError("a region patch was guessed for an unknown region"); }
        catch (IOException expected) { check(expected.getMessage().contains("region"), expected.getMessage()); }
        File byId = new File(base, "by_id");
        file(byId, "romfs/a.bin", "a"); file(byId, "code patches/0004000000ABCD00.ips", "id"); file(byId, "code patches/JP.ips", "jp");
        r = detect(byId, "0004000000ABCD00", null);
        for (ModLayout.Item item : r.layers.get(0).files) if (item.destination.equals("code/code.ips")) check(item.source.name.startsWith("0004"), "the title id's patch, not " + item.source.name);

        // Luma's own folder, the code patch in exefs, under luma/titles/<id>
        File luma = new File(base, "luma_pack");
        file(luma, "luma/titles/" + US + "/romfs/a.bin", "a"); file(luma, "luma/titles/" + US + "/exefs/code.ips", "c");
        file(luma, "luma/titles/" + EU + "/romfs/b.bin", "b");
        r = detect(luma, US);
        check(r.layers.size() == 1 && files(r.layers.get(0)).equals(new TreeSet<>(Arrays.asList("romfs/a.bin", "code/code.ips"))), "luma " + names(r));

        // a hack as Rutile Ruby ships: what it installs under luma/titles/<id>, and nearer the top a folder for PC tools
        // with only the code in it, which is not the hack
        final String omegaRuby = "000400000011C400", alphaSapphire = "000400000011C500";
        File rutile = new File(base, "Rutile_Ruby_679");
        file(rutile, "Extra_Files/ROM_Files/exefs/code.bin", "c"); file(rutile, "Extra_Files/ROM_Files/exefs/banner.bin", "b");
        file(rutile, "Extra_Files/Tools/pk3DS.exe", "t"); file(rutile, "Change Log.txt", "l");
        file(rutile, "luma/titles/" + omegaRuby.toLowerCase(Locale.ROOT) + "/code.bin", "c");
        file(rutile, "luma/titles/" + omegaRuby.toLowerCase(Locale.ROOT) + "/romfs/a/0/1/3", "g");
        r = detect(rutile, omegaRuby, "CTR-P-ECRA");
        check(r.layers.size() == 1 && r.layers.get(0).name.equals("Pack") && files(r.layers.get(0)).equals(new TreeSet<>(Arrays.asList("code/code.bin", "romfs/a/0/1/3"))),
                "rutile ruby " + names(r) + " " + files(r.layers.get(0)));
        // its PC folder has no title ID: the other game must not take the code from there
        try { detect(rutile, alphaSapphire, "CTR-P-ECLA"); throw new AssertionError("Omega Ruby's hack was accepted for Alpha Sapphire"); }
        catch (IOException expected) { check(expected.getMessage().contains("other games"), expected.getMessage()); }
        // a hack as Ruthless Ruby ships: its files in "Mod Files" beside notes and a folder of documents; the banner and
        // icon are not taken (a cart's art is its base game's)
        File ruthless = new File(base, "Pokemon_Ruthless_Ruby_Public_Release_v1.5");
        file(ruthless, "CREDITS.txt", "n"); file(ruthless, "Documentation/README.txt", "d");
        file(ruthless, "Mod Files/code.bin", "c"); file(ruthless, "Mod Files/banner.bin", "b"); file(ruthless, "Mod Files/icon.bin", "i");
        file(ruthless, "Mod Files/romfs/DllBattle.cro", "m"); file(ruthless, "Mod Files/romfs/a/0/1/3", "g");
        r = detect(ruthless, omegaRuby, "CTR-P-ECRA");
        check(r.layers.size() == 1 && files(r.layers.get(0)).equals(new TreeSet<>(Arrays.asList("code/code.bin", "romfs/DllBattle.cro", "romfs/a/0/1/3"))),
                "ruthless ruby " + names(r) + " " + files(r.layers.get(0)));
        // the real ones, unpacked, when ORAS_HACKS names the folder that holds both: the code and 15 RomFS files each
        String hacks = System.getenv("ORAS_HACKS");
        if (hacks != null) for (String[] hack : new String[][]{{"Rutile_Ruby", omegaRuby, "CTR-P-ECRA"}, {"Star_Sapphire", alphaSapphire, "CTR-P-ECLA"}}) {
            r = detect(new File(hacks, hack[0]), hack[1], hack[2]);
            check(r.layers.size() == 1 && r.layers.get(0).files.size() == 16 && files(r.layers.get(0)).contains("code/code.bin") && r.notes.isEmpty(),
                    "the unpacked " + hack[0] + ": " + names(r) + ", " + files(r.layers.get(0)) + ", notes " + r.notes);
            System.out.println("the unpacked " + hack[0] + " is one layer of 16 files");
        }

        // a hack as Supernova Sun ships: no code.bin, only RomFS files with a shop module (Shop.cro) under luma/titles/<ID>
        // (upper case), and a PC folder holding another Shop.cro and the banner, which is not the hack
        final String ultraSun = "00040000001B5000", ultraMoon = "00040000001B5100";
        File supernova = new File(base, "Supernova_Sun_Expanded");
        file(supernova, "Extra_Files/ROM_Files/romfs/Shop.cro", "s"); file(supernova, "Extra_Files/ROM_Files/exefs/banner.bin", "b");
        file(supernova, "Extra_Files/Tools/pk3DS.exe", "t"); file(supernova, "Documentation/Wild Encounters.txt", "w");
        file(supernova, "luma/titles/" + ultraSun + "/romfs/Shop.cro", "s");
        file(supernova, "luma/titles/" + ultraSun + "/romfs/a/0/1/3", "g");
        file(supernova, "luma/titles/" + ultraSun + "/romfs/m/title_us.moflex", "m");
        r = detect(supernova, ultraSun, "CTR-P-A2AA");
        check(r.layers.size() == 1 && r.layers.get(0).changesCode()
                        && files(r.layers.get(0)).equals(new TreeSet<>(Arrays.asList("romfs/Shop.cro", "romfs/a/0/1/3", "romfs/m/title_us.moflex"))),
                "supernova sun " + names(r) + " " + files(r.layers.get(0)));
        try { detect(supernova, ultraMoon, "CTR-P-A2BA"); throw new AssertionError("Ultra Sun's hack was accepted for Ultra Moon"); }
        catch (IOException expected) { check(expected.getMessage().contains("other games"), expected.getMessage()); }
        // the real ones, unpacked, when GEN7_HACKS names the folder that holds both: 23 RomFS files each, Shop.cro among them
        String gen7Hacks = System.getenv("GEN7_HACKS");
        if (gen7Hacks != null) for (String[] hack : new String[][]{{"Supernova_Sun_Expanded", ultraSun, "CTR-P-A2AA"}, {"Penumbra_Moon_Expanded", ultraMoon, "CTR-P-A2BA"}}) {
            r = detect(new File(gen7Hacks, hack[0]), hack[1], hack[2]);
            check(r.layers.size() == 1 && r.layers.get(0).files.size() == 23 && files(r.layers.get(0)).contains("romfs/Shop.cro") && r.layers.get(0).changesCode(),
                    "the unpacked " + hack[0] + ": " + names(r) + ", " + files(r.layers.get(0)) + ", notes " + r.notes);
            System.out.println("the unpacked " + hack[0] + " is one layer of 23 files, notes " + r.notes);
        }

        // only another game's mod is refused, saying so
        File other = new File(base, "other");
        file(other, EU + "/romfs/b.bin", "b");
        try { detect(other, US); throw new AssertionError("another game's mod was accepted"); }
        catch (IOException expected) { check(expected.getMessage().contains("other games"), expected.getMessage()); }

        // a texture pack is no mod
        File pack = new File(base, "pack");
        file(pack, "textures/a.png", "p");
        check(detect(pack, US) == null, "a texture pack is not a mod");

        // a hack as a Luma folder with its files at the top, Japanese file names in it, as Fates' V.O.W. Edition ships:
        // one layer with the code patch, the exheader that grows the code, and every RomFS file under its own name
        final String fates = "0004000000179800";
        File vow = new File(base, "VOW.v.23.5");
        file(vow, "romfs/face/face/DLCエポニーヌ_bu.arc", "f"); file(vow, "romfs/GameData/GameData.bin.lz", "g");
        file(vow, "code.ips", "PATCHEOF"); file(vow, "exheader.bin", "e");
        r = detect(vow, fates, "CTR-P-BFZE");
        check(r.layers.size() == 1 && r.layers.get(0).name.equals("VOW.v.23.5") && r.layers.get(0).changesCode(), "vow layers " + names(r));
        check(files(r.layers.get(0)).equals(new TreeSet<>(Arrays.asList("code/code.ips", "code/exheader.bin", "romfs/GameData/GameData.bin.lz", "romfs/face/face/DLCエポニーヌ_bu.arc"))), "vow files " + files(r.layers.get(0)));
        // the real one, unpacked, when VOW_FOLDER names it: 5,200 RomFS files and the two code files, nothing left out
        String unpacked = System.getenv("VOW_FOLDER");
        if (unpacked != null) {
            r = detect(new File(unpacked), fates, "CTR-P-BFZE");
            check(r.layers.size() == 1 && r.layers.get(0).files.size() == 5202 && r.notes.isEmpty(), "the unpacked hack: " + names(r) + ", " + r.layers.get(0).files.size() + " files, notes " + r.notes);
            check(files(r.layers.get(0)).containsAll(Arrays.asList("code/code.ips", "code/exheader.bin", "romfs/face/face/DLCエポニーヌ_bu.arc")), "the unpacked hack's code files and Japanese names");
            System.out.println("the unpacked V.O.W. Edition folder is one layer of 5202 files");
        }

        looseMods(base);
        copyBudget(base);
        stageDirtyLayers(base);
        movieReplacement(base);
        movieIndex(base);
        System.out.println("ModLayoutCheck passed");
    }
}
