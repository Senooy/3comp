package io.github.zakuro.android;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Keeps a game's in-game saves in step with a folder the player shares between devices (with Syncthing or the like) or
 * with an emulator. The folder holds the save files as they are, where Azahar and Citra keep them, so it can be their
 * own sdmc folder or a copy of it:
 *
 * <pre>
 * Nintendo 3DS/&lt;32 zeros&gt;/&lt;32 zeros&gt;/title/00040000/&lt;low&gt;/data/00000001/          the save's files
 *                                                             data/00000001.metadata  how it was formatted
 *                                   extdata/&lt;high&gt;/&lt;low&gt;/user/, metadata              the same of its extra data
 * </pre>
 *
 * A ROM hack's folders end in its short name ("00179800-vow"), which emulators pass over: its saves are not its base
 * game's. What both sides held at the last sync is kept in savedata/&lt;key&gt;/sync.base, a digest for each file, so which
 * side changed is told by content, never by clocks. When both changed, nothing is written until the player picks. The
 * caller holds the game's save lock, so no game here has the saves open.
 */
final class SaveSync {
    /** The shared folder. Files and folders in it go by the IDs children gives. */
    interface Folder {
        /** Tells folders apart: what was synced with one says nothing about another. */
        String id();
        String root();
        /** What the picked folder itself is called. */
        String name() throws IOException;
        List<ImportPlan.Entry> children(String folder) throws IOException;
        InputStream read(String file) throws IOException;
        long modified(String file) throws IOException;
        /** Makes a folder that isn't there yet and returns its ID. */
        String makeFolder(String parent, String name) throws IOException;
        /** Makes or replaces a file, never leaving part of one under its name. */
        void write(String parent, String name, File source) throws IOException;
        /** Deletes a file or an empty folder. */
        void delete(String id) throws IOException;
        /** Told before saves are copied: EXPORTED into this folder, IMPORTED out of it. */
        default void copying(Outcome direction) { }
    }

    enum Outcome { NOTHING, IMPORTED, EXPORTED, CONFLICT }

    static final class Result {
        final Outcome outcome;
        /** How many copies Syncthing set aside among these saves because two devices wrote a file at once. */
        final int conflictCopies;
        /** In a conflict, when the folder's saves were last written. */
        final long folderTime;
        private Result(Outcome outcome, int conflictCopies, long folderTime) {
            this.outcome = outcome; this.conflictCopies = conflictCopies; this.folderTime = folderTime;
        }
    }

    /** How the app's own unfinished files start; Syncthing sends no file named like its temporaries. */
    static final String UNFINISHED = ".syncthing.3comp-";
    private static final String BASE = "sync.base", RECORD = ".format";
    private static final String CONSOLE = "Nintendo 3DS", NO_ID = "00000000000000000000000000000000";
    /** Where title and extdata are below an emulator's sdmc folder: its console and card have no IDs. */
    private static final String[] PROFILE = {CONSOLE, NO_ID, NO_ID};

    /** A save or extra data archive: a folder of files and a record of how it was formatted. */
    private static final class Archive {
        /** The folder below user/ on this device. The record is beside it, with RECORD added. */
        final String here;
        /** The folders below the profile that lead to both in the shared folder, and what both are called there. */
        final String[] there;
        final String folder, record;
        private Archive(String here, String[] there, String folder, String record) {
            this.here = here; this.there = there; this.folder = folder; this.record = record;
        }
        static Archive save(String id, String hack) {
            return new Archive("savedata/" + id, new String[]{"title", half(id, 0), half(id, 8) + hack, "data"}, "00000001", "00000001.metadata");
        }
        static Archive extra(String id, String hack) {
            return new Archive("extdata/" + id, new String[]{"extdata", id.substring(0, 8), id.substring(8) + hack}, "user", "metadata");
        }
        // Azahar writes title folders in lower case and extdata ones in upper case; Linux tells them apart
        private static String half(String id, int at) { return id.substring(at, at + 8).toLowerCase(Locale.ROOT); }

        boolean holds(String path) { return path.startsWith(here + "/") || path.equals(here + RECORD); }
    }

    /** One side's copy of an archive, by paths below user/ on either side. */
    private static final class Copy {
        /** Each file's digest, the record's included. */
        final Map<String, String> files = new TreeMap<>();
        final TreeSet<String> folders = new TreeSet<>();
        /** In the shared folder: the IDs of both. */
        final Map<String, String> ids = new TreeMap<>();
        /** Whether any of it is a nonempty file. Else the archive was only formatted: games expect even an empty one to be there. */
        boolean saved;

        /** Folders with no file under them. Games miss them, and some ways to copy a tree drop them. */
        List<String> emptyFolders() {
            List<String> empty = new ArrayList<>();
            for (String folder : folders) {
                boolean used = false;
                for (String file : files.keySet()) used |= file.startsWith(folder + "/");
                if (!used) empty.add(folder);
            }
            return empty;
        }
    }

    private final File filesDir, dir;
    private final String key;
    private final Folder folder;
    private final List<Archive> archives = new ArrayList<>();
    /** The archives each side has. */
    private final Map<Archive, Copy> local = new LinkedHashMap<>(), remote = new LinkedHashMap<>();
    /** The digest of each file both sides held at the last sync, kept up as archives are copied. */
    private final Map<String, String> base;
    private int conflictCopies, entries;
    private long bytes;

    /** Reads both sides. extdata: the ID of the game's extra data, as its header names it, or null when not known. */
    private SaveSync(File filesDir, String key, String extdata, Folder folder) throws IOException {
        SaveArchive.recover(filesDir, key);
        this.filesDir = filesDir; this.key = key; this.folder = folder;
        dir = SaveArchive.directory(filesDir, key);
        base = readBase(dir, folder);
        String program = GameKey.programId(key), hack = hack(key);
        archives.add(Archive.save(program, hack));
        TreeSet<String> extras = new TreeSet<>();
        if (extdata != null) extras.add(extdata);
        // whatever the game made here too: a header may name none, or several
        String[] made = SaveArchive.saveFile(filesDir, key, "extdata").toFile().list();
        if (made != null) for (String name : made) if (name.matches("[0-9A-F]{16}")) extras.add(name);
        for (String id : extras) archives.add(Archive.extra(id, hack));
        String profile = profile(false);
        for (Archive archive : archives) {
            Copy here = here(archive), there = profile == null ? null : there(archive, profile);
            if (here != null) local.put(archive, here);
            if (there != null) remote.put(archive, there);
        }
    }

    // --- what to do ----------------------------------------------------------------------------------------------

    static Result sync(File filesDir, String key, String extdata, Folder folder) throws IOException {
        return new SaveSync(filesDir, key, extdata, folder).sync();
    }

    /**
     * The player's answer to a conflict. The copy not chosen becomes user.previous, so "Undo the last restore or
     * import" brings it back.
     */
    static void resolve(File filesDir, String key, String extdata, Folder folder, boolean useFolder) throws IOException {
        new SaveSync(filesDir, key, extdata, folder).resolve(useFolder);
    }

    /**
     * What to do with one archive, from the files here, in the folder, and in both at the last sync (null: none). An
     * archive missing on one side is not a deletion: an emulator that never made a game's extra data has none.
     */
    static Outcome decide(Map<String, String> local, Map<String, String> remote, Map<String, String> base) {
        if (Objects.equals(local, remote)) return Outcome.NOTHING;
        if (remote == null) return Outcome.EXPORTED;
        // saves deleted here are not brought back
        if (local == null) return remote.equals(base) ? Outcome.NOTHING : Outcome.IMPORTED;
        if (local.equals(base)) return Outcome.IMPORTED;
        return nothingNew(remote, local, base) ? Outcome.EXPORTED : Outcome.CONFLICT;
    }

    /** Whether each of the folder's files is as it was or as it is here: unchanged, or an export that was cut short. */
    private static boolean nothingNew(Map<String, String> remote, Map<String, String> local, Map<String, String> base) {
        for (Map.Entry<String, String> file : remote.entrySet())
            if (!file.getValue().equals(local.get(file.getKey())) && (base == null || !file.getValue().equals(base.get(file.getKey())))) return false;
        // a file gone from the folder that is as it was here was deleted there
        if (base != null) for (String path : base.keySet())
            if (!remote.containsKey(path) && base.get(path).equals(local.get(path))) return false;
        return true;
    }

    private Outcome decide(Archive archive) {
        Outcome outcome = decide(compared(local, archive), compared(remote, archive), baseOf(archive));
        // this device can do without a record, an emulator can't
        return outcome == Outcome.NOTHING && loneRecord(archive) && local.get(archive).files.containsKey(archive.here + RECORD) ? Outcome.EXPORTED : outcome;
    }

    private Result sync() throws IOException {
        List<Archive> in = new ArrayList<>(), out = new ArrayList<>();
        boolean conflict = false, replacesHere = false, replacesThere = false;
        for (Archive archive : archives) {
            Copy here = local.get(archive), there = remote.get(archive);
            switch (decide(archive)) {
                case IMPORTED: in.add(archive); replacesHere |= files(here) != null; break;
                // a record the folder misses is added beside the save there, which stays
                case EXPORTED: out.add(archive); replacesThere |= files(there) != null && !Objects.equals(compared(local, archive), compared(remote, archive)); break;
                case CONFLICT: conflict = true; break;
                default:
                    if (files(here) != null || files(there) != null) break;
                    // an empty archive only goes where there is none
                    if (here == null && there != null) in.add(archive);
                    if (here != null && there == null) out.add(archive);
            }
        }
        // the save moved on here and its extra data there (or the other way round): they belong together, so neither wins
        if (conflict || (replacesHere && replacesThere)) return new Result(Outcome.CONFLICT, conflictCopies, folderTime());
        apply(in, out);
        return new Result(!in.isEmpty() ? Outcome.IMPORTED : !out.isEmpty() ? Outcome.EXPORTED : Outcome.NOTHING, conflictCopies, 0);
    }

    private void resolve(boolean useFolder) throws IOException {
        List<Archive> in = new ArrayList<>(), out = new ArrayList<>(), differing = new ArrayList<>();
        for (Archive archive : archives) {
            Map<String, String> here = compared(local, archive), there = compared(remote, archive);
            if (Objects.equals(here, there)) continue;
            if (there != null) differing.add(archive);
            if (useFolder) (there != null ? in : out).add(archive);
            else if (here != null) out.add(archive);
        }
        if (!useFolder && !differing.isEmpty()) {
            for (Archive archive : differing) askSharersToo(archive);
            SaveArchive.keepAsPrevious(filesDir, key, user -> bring(differing, user));
            // an export cut short then goes on at the next sync, rather than asking again about a half-replaced copy
            for (Archive archive : differing) note(archive, remote.get(archive));
            writeBase(dir, folder, base);
        }
        apply(in, out);
    }

    /** Copies archives in and out, noting what both sides hold as soon as they do: a later step may fail. */
    private void apply(List<Archive> in, List<Archive> out) throws IOException {
        if (!in.isEmpty()) {
            folder.copying(Outcome.IMPORTED);
            boolean replaces = !new File(dir, "user").exists();
            List<String> paths = new ArrayList<>();
            for (Archive archive : in) {
                replaces |= files(local.get(archive)) != null;
                // the record first: it means nothing until its folder is there
                paths.add(archive.here + RECORD);
                paths.add(archive.here);
            }
            if (replaces) SaveArchive.replace(filesDir, key, user -> bring(in, user));
            else SaveArchive.add(filesDir, key, paths, user -> bring(in, user));
            for (Archive archive : in) note(archive, remote.get(archive));
            writeBase(dir, folder, base);
        }
        if (!out.isEmpty()) {
            folder.copying(Outcome.EXPORTED);
            String profile = profile(true);
            for (Archive archive : out) {
                send(archive, profile);
                note(archive, local.get(archive));
                writeBase(dir, folder, base);
            }
        }
        // the file's time is when saves last moved, or were first found the same: finding them so again is neither
        boolean found = false;
        for (Archive archive : archives) {
            Copy here = local.get(archive), there = remote.get(archive);
            if (here != null && there != null && !in.contains(archive) && !out.contains(archive)
                    && Objects.equals(compared(local, archive), compared(remote, archive))) found |= note(archive, here);
        }
        if (found) writeBase(dir, folder, base);
    }

    /** Puts in base that both sides hold this copy of an archive. Returns whether that is news. */
    private boolean note(Archive archive, Copy held) {
        Map<String, String> before = new TreeMap<>(base);
        base.keySet().removeIf(archive::holds);
        base.putAll(held.files);
        return !before.equals(base);
    }

    /**
     * Before this game's copy of extra data replaces the folder's: other installs here that use the same extra data (as
     * the Fates versions do) each have a copy of their own, and one that was in step with the folder would be replaced
     * unasked at its next sync. So what is known of their last sync is dropped, and they ask too.
     */
    private void askSharersToo(Archive archive) throws IOException {
        if (!archive.here.startsWith("extdata/")) return;
        String[] keys = new File(filesDir, "savedata").list();
        if (keys == null) return;
        for (String other : keys) {
            if (other.equals(key) || !GameKey.valid(other) || !hack(other).equals(hack(key))) continue;
            File at = SaveArchive.directory(filesDir, other);
            if (readBase(at, folder).keySet().stream().noneMatch(archive::holds)) continue;
            try (SaveArchive.Guard ignored = SaveArchive.lock(filesDir, other)) {
                Map<String, String> known = readBase(at, folder);
                known.keySet().removeIf(archive::holds);
                writeBase(at, folder, known);
            }
        }
    }

    /** The short name a ROM hack's key ends in, its hyphen included, or "". */
    private static String hack(String key) { return key.substring(GameKey.programId(key).length()); }

    /** A copy's files, or null when it holds no save. */
    private static Map<String, String> files(Copy copy) { return copy == null || !copy.saved ? null : copy.files; }

    /** Whether both sides have the save but only one a record of its format: that alone is no change to the save. */
    private boolean loneRecord(Archive archive) {
        Map<String, String> here = files(local.get(archive)), there = files(remote.get(archive));
        String record = archive.here + RECORD;
        return here != null && there != null && here.containsKey(record) != there.containsKey(record);
    }

    /** One side's files as they are compared, or null when it holds no save. */
    private Map<String, String> compared(Map<Archive, Copy> side, Archive archive) {
        Map<String, String> files = files(side.get(archive));
        if (!loneRecord(archive)) return files;
        files = new TreeMap<>(files);
        files.remove(archive.here + RECORD);
        return files;
    }

    /** What both sides held of an archive at the last sync, as it is compared, or null when nothing. */
    private Map<String, String> baseOf(Archive archive) {
        Map<String, String> held = new TreeMap<>();
        for (Map.Entry<String, String> file : base.entrySet()) if (archive.holds(file.getKey())) held.put(file.getKey(), file.getValue());
        if (loneRecord(archive)) held.remove(archive.here + RECORD);
        return held.isEmpty() ? null : held;
    }

    private long folderTime() throws IOException {
        long newest = 0;
        for (Copy copy : remote.values()) for (String path : copy.files.keySet()) newest = Math.max(newest, folder.modified(copy.ids.get(path)));
        return newest;
    }

    // --- this device's side --------------------------------------------------------------------------------------

    /** This device's copy of an archive, or null when there is none. */
    private Copy here(Archive archive) throws IOException {
        Copy copy = new Copy();
        Path user = new File(dir, "user").toPath();
        List<Path> paths = SaveArchive.list(filesDir, key, archive.here);
        for (Path path : paths) {
            String name = user.relativize(path).toString().replace(File.separatorChar, '/');
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) { if (!name.equals(archive.here)) copy.folders.add(name); continue; }
            copy.files.put(name, digest(path));
            copy.saved |= Files.size(path) > 0;
        }
        for (Path record : SaveArchive.list(filesDir, key, archive.here + RECORD)) copy.files.put(archive.here + RECORD, digest(record));
        return paths.isEmpty() ? null : copy;
    }

    /** Makes the folder's copies of these archives the ones in user, a copy of this device's saves. */
    private void bring(List<Archive> in, Path user) throws IOException {
        for (Archive archive : in) {
            Copy here = local.get(archive), there = remote.get(archive);
            Path root = SaveArchive.below(user, archive.here);
            SaveArchive.deleteTree(root);
            Files.createDirectories(root);
            for (String path : there.folders) Files.createDirectories(SaveArchive.below(user, path));
            if (here != null) for (String path : here.emptyFolders()) if (!there.files.containsKey(path)) Files.createDirectories(SaveArchive.below(user, path));
            for (Map.Entry<String, String> file : there.files.entrySet()) {
                Path to = SaveArchive.below(user, file.getKey());
                Files.createDirectories(to.getParent());
                String copied;
                try (InputStream from = folder.read(there.ids.get(file.getKey())); FileOutputStream out = new FileOutputStream(to.toFile())) {
                    copied = digest(from, out, null);
                    out.getFD().sync();
                }
                if (!copied.equals(file.getValue())) throw new IOException(name(file.getKey()) + " in the sync folder changed while it was copied. Nothing was brought in.");
            }
        }
    }

    // --- the shared folder's side --------------------------------------------------------------------------------

    /**
     * The folder that holds title and extdata, or null when there is none and it is not to be made. The player may have
     * picked it, or any folder above it up to the emulator's own.
     */
    private String profile(boolean make) throws IOException {
        String at = folder.root();
        String picked = folder.name();
        int depth = picked.equalsIgnoreCase(CONSOLE) ? 1 : -1; // how many of PROFILE's folders lead here, or -1 when the picked folder doesn't tell
        // one from further in: what belongs around it can't be made from here
        boolean unnamed = picked.equals(NO_ID) || picked.equalsIgnoreCase("title") || picked.equalsIgnoreCase("extdata");
        while (true) {
            List<ImportPlan.Entry> kids = folder.children(at);
            if (child(kids, "title") != null || child(kids, "extdata") != null) return at;
            String console = depth <= 0 ? child(kids, CONSOLE) : null, card = depth < 0 && !unnamed ? child(kids, "sdmc") : null;
            String numbered = depth != 0 && depth < PROFILE.length ? child(kids, NO_ID) : null;
            if (console != null && !unnamed) { at = console; depth = 1; }
            else if (card != null) { at = card; depth = 0; }
            else if (numbered != null) { at = numbered; if (depth > 0) depth++; else unnamed = true; }
            else break;
        }
        if (unnamed) throw new IOException("No saves were found in the sync folder, and it doesn't tell where they go. Choose the folder that has \"" + CONSOLE + "\" in it.");
        if (depth == PROFILE.length) return at;
        if (!make) return null;
        for (int i = Math.max(depth, 0); i < PROFILE.length; i++) at = folder.makeFolder(at, PROFILE[i]);
        return at;
    }

    private static String child(List<ImportPlan.Entry> kids, String name) {
        for (ImportPlan.Entry kid : kids) if (kid.directory && kid.name.equalsIgnoreCase(name)) return kid.id;
        return null;
    }

    /** The shared folder's copy of an archive, or null when there is none. */
    private Copy there(Archive archive, String at) throws IOException {
        for (String name : archive.there) if ((at = child(folder.children(at), name)) == null) return null;
        Copy copy = new Copy();
        boolean found = false;
        for (ImportPlan.Entry kid : saves(at)) {
            if (kid.directory && kid.name.equalsIgnoreCase(archive.folder)) {
                if (found) throw new IOException("The sync folder lists " + kid.name + " twice.");
                found = true;
                walk(copy, kid.id, archive.here, 0);
            } else if (!kid.directory && kid.name.equalsIgnoreCase(archive.record)) add(copy, archive.here + RECORD, kid);
        }
        return found ? copy : null;
    }

    /** Adds what is in a folder to copy. */
    private void walk(Copy copy, String id, String path, int depth) throws IOException {
        if (depth > SaveArchive.MAX_DEPTH) throw new IOException("The sync folder's saves are nested too deep.");
        for (ImportPlan.Entry kid : saves(id)) {
            ImportPlan.safeName(kid.name);
            String name = path + "/" + kid.name;
            if (copy.ids.containsKey(name)) throw new IOException("The sync folder lists " + name(name) + " twice.");
            if (kid.directory) {
                copy.folders.add(name);
                copy.ids.put(name, kid.id);
                walk(copy, kid.id, name, depth + 1);
            } else copy.saved |= add(copy, name, kid) > 0;
        }
    }

    private long add(Copy copy, String path, ImportPlan.Entry file) throws IOException {
        long[] size = new long[1];
        String digest;
        try (InputStream in = folder.read(file.id)) { digest = digest(in, null, size); }
        // a cloud folder can end a file early without an error
        if (file.size >= 0 && size[0] != file.size)
            throw new IOException(name(path) + " in the sync folder was cut short or changed while it was read (" + size[0] + " of " + file.size + " bytes). Try again shortly.");
        if ((bytes += size[0]) > SaveArchive.MAX_BYTES) throw new IOException("The sync folder's saves are too large.");
        copy.files.put(path, digest);
        copy.ids.put(path, file.id);
        return size[0];
    }

    /** What is in a folder but for what other programs leave there; refuses one whose files are still arriving. */
    private List<ImportPlan.Entry> saves(String id) throws IOException {
        List<ImportPlan.Entry> saves = new ArrayList<>();
        for (ImportPlan.Entry kid : folder.children(id)) {
            if (++entries > SaveArchive.MAX_ENTRIES) throw new IOException("The sync folder holds too many save files.");
            if (kid.name.startsWith(UNFINISHED)) continue;
            // Syncthing's unfinished files, by the names it gives them on Linux and Android, and on Windows
            if ((kid.name.startsWith(".syncthing.") || kid.name.startsWith("~syncthing~")) && kid.name.endsWith(".tmp"))
                throw new IOException("Syncthing is still copying this game's saves to this device. Try again when it has finished.");
            if (kid.name.contains(".sync-conflict-")) { conflictCopies++; continue; }
            if (kid.name.startsWith("._") || LEFT_BEHIND.contains(kid.name.toLowerCase(Locale.ROOT))) continue;
            saves.add(kid);
        }
        return saves;
    }

    private static final List<String> LEFT_BEHIND = Arrays.asList(".ds_store", "desktop.ini", "thumbs.db", ".stfolder", ".stversions", ".stignore");

    /** Makes the shared folder's copy of an archive this device's, writing only the files that differ. */
    private void send(Archive archive, String at) throws IOException {
        Copy here = local.get(archive), there = remote.containsKey(archive) ? remote.get(archive) : new Copy();
        refuseCaseClash(here, there);
        for (String name : archive.there) at = folderIn(at, name);
        Map<String, String> folders = new TreeMap<>();
        folders.put(archive.here, folderIn(at, archive.folder));
        // sorted, so a folder comes before what is in it
        for (String path : here.folders) {
            String made = there.ids.get(path);
            folders.put(path, made != null ? made : folder.makeFolder(folders.get(parent(path)), path.substring(parent(path).length() + 1)));
        }
        for (Map.Entry<String, String> file : here.files.entrySet()) {
            String path = file.getKey();
            if (file.getValue().equals(there.files.get(path))) continue;
            File source = SaveArchive.saveFile(filesDir, key, path).toFile();
            if (path.equals(archive.here + RECORD)) folder.write(at, archive.record, source);
            else folder.write(folders.get(parent(path)), path.substring(parent(path).length() + 1), source);
        }
        // a missing record is no deletion: this device can do without one, an emulator can't
        for (String path : there.files.keySet())
            if (!here.files.containsKey(path) && !path.equals(archive.here + RECORD)) folder.delete(there.ids.get(path));
        // the deepest first, and never one that still holds something this class passes over
        for (String path : there.folders.descendingSet())
            if (!here.folders.contains(path) && folder.children(there.ids.get(path)).isEmpty()) folder.delete(there.ids.get(path));
    }

    /** Names that differ only in case are two files to a game, but one to Android's storage and to Windows. */
    private static void refuseCaseClash(Copy here, Copy there) throws IOException {
        Map<String, String> theirs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String path : there.ids.keySet()) theirs.put(path, path);
        List<String> ours = new ArrayList<>(here.folders);
        ours.addAll(here.files.keySet());
        for (String path : ours) {
            String other = theirs.get(path);
            if (other != null && !there.ids.containsKey(path))
                throw new IOException("The sync folder has " + name(other) + " where this device has " + name(path) + ". Rename it in the sync folder, then try again.");
        }
    }

    private String folderIn(String parent, String name) throws IOException {
        String found = child(folder.children(parent), name);
        return found != null ? found : folder.makeFolder(parent, name);
    }

    private static String parent(String path) { return path.substring(0, path.lastIndexOf('/')); }

    /** A file as messages name it. */
    private static String name(String path) { return "\"" + path.substring(path.lastIndexOf('/') + 1) + "\""; }

    // --- digests and the record of the last sync -------------------------------------------------------------------

    private static String digest(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) { return digest(in, null, null); }
    }

    /** The SHA-256 of what is left of in, also copied to out and counted in size where those are given. */
    private static String digest(InputStream in, OutputStream out, long[] size) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        byte[] buffer = new byte[32768];
        long count = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            if ((count += n) > SaveArchive.MAX_BYTES) throw new IOException("A save file is too large.");
            sha.update(buffer, 0, n);
            if (out != null) out.write(buffer, 0, n);
        }
        if (size != null) size[0] = count;
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return hex.toString();
    }

    /** When saves last moved to or from the folder (or were first found the same as its), or -1 when never. */
    static long lastSynced(File filesDir, String key, Folder folder) throws IOException {
        File dir = SaveArchive.directory(filesDir, key);
        return readBase(dir, folder).isEmpty() ? -1 : new File(dir, BASE).lastModified();
    }

    /**
     * The folder's ID on the first line, then a line for each file: its digest, a space and its path. Empty when that is
     * not what is there: then nothing is known of the last sync, and saves that differ are asked about.
     */
    private static Map<String, String> readBase(File dir, Folder folder) throws IOException {
        Map<String, String> files = new TreeMap<>();
        File file = new File(dir, BASE);
        if (!file.isFile()) return files;
        String[] lines = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n");
        if (!lines[0].equals(folder.id())) return files;
        for (int i = 1; i < lines.length; i++) {
            int space = lines[i].indexOf(' ');
            if (space < 0) return new TreeMap<>();
            files.put(lines[i].substring(space + 1), lines[i].substring(0, space));
        }
        return files;
    }

    private static void writeBase(File dir, Folder folder, Map<String, String> files) throws IOException {
        StringBuilder text = new StringBuilder(folder.id());
        for (Map.Entry<String, String> file : files.entrySet()) text.append('\n').append(file.getValue()).append(' ').append(file.getKey());
        File next = new File(dir, BASE + ".part");
        Files.write(next.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(next.toPath(), new File(dir, BASE).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
