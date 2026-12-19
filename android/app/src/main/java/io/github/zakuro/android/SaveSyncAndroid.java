package io.github.zakuro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.text.format.DateUtils;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SyncFailedException;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * SaveSync on the device: the "Sync folder" setting (off until one is picked), the folder as picked with the system's
 * folder picker, and when saves are synced: before a game starts, as it closes, and when the picker is shown
 * (every game's when it opens, the chosen one's for its badge).
 */
final class SaveSyncAndroid {
    private SaveSyncAndroid() { }

    private static final String TAG = "Zakuro", SETTING = "save-sync-folder";
    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    /**
     * One sync at a time in this process; LAUNCHES lets the picker's catch-up let go of the saves a starting game is
     * about to open. Only worker threads take SYNCING: the picker's UI must never wait behind a sync.
     */
    private static final Object SYNCING = new Object();
    private static final AtomicInteger LAUNCHES = new AtomicInteger();

    /**
     * Held while one process syncs: a game still closing writes the folder from its own process while the picker syncs
     * others, and games can share extra data. Taken under SYNCING; a game's save lock is only ever tried, so the two
     * can't wait for each other.
     */
    private static FileChannel onlySync(Context c) throws IOException {
        FileChannel channel = FileChannel.open(new File(c.getFilesDir(), "save-sync.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try { channel.lock(); }
        catch (IOException | RuntimeException e) { channel.close(); throw e; }
        return channel;
    }

    // --- the setting ---------------------------------------------------------------------------------------------

    /** A file, not a preference: the game runs in a process of its own, which must not see a stale copy. */
    private static File setting(Context c) { return new File(c.getFilesDir(), SETTING); }

    /** The picked folder, or null when save sync is off. */
    static Uri folder(Context c) {
        try {
            File file = setting(c);
            return file.isFile() ? Uri.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)) : null;
        } catch (IOException e) {
            Log.w(TAG, "Reading the save sync folder", e);
            return null;
        }
    }

    static Intent pick() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(ACCESS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }

    /** Keeps the picked folder across restarts; null turns save sync off. */
    static void setFolder(Context c, Uri tree) throws IOException {
        Uri old = folder(c);
        if (tree == null) Files.deleteIfExists(setting(c).toPath());
        else {
            c.getContentResolver().takePersistableUriPermission(tree, ACCESS);
            Files.write(setting(c).toPath(), tree.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (old != null && !old.equals(tree)) {
            try { c.getContentResolver().releasePersistableUriPermission(old, ACCESS); }
            catch (SecurityException e) { Log.w(TAG, "The old sync folder's permission was already gone", e); }
        }
    }

    /** The folder as the settings page names it. */
    static String label(Context c) {
        Uri tree = folder(c);
        if (tree == null) return "Off";
        String id = DocumentsContract.getTreeDocumentId(tree);
        // "primary:Documents/saves" reads as its path; a card's root has none, so keeps its id
        return id.endsWith(":") ? id : id.substring(id.indexOf(':') + 1);
    }

    // --- when saves are synced -----------------------------------------------------------------------------------

    /**
     * Before a game starts: brings in the folder's newer saves, or asks which to keep when both changed. Blocks, so not
     * on the UI thread. A failure is told, and the game then starts with this device's saves.
     */
    static void beforeLaunch(Activity activity, String key) {
        Uri tree = folder(activity);
        if (tree == null) return;
        Context c = activity.getApplicationContext();
        SaveSync.Folder folder = new TreeFolder(c.getContentResolver(), tree);
        String extdata = extdata(c, key);
        try {
            SaveSync.Result result;
            long here = 0;
            LAUNCHES.incrementAndGet();
            synchronized (SYNCING) {
                try (FileChannel only = onlySync(c); SaveArchive.Guard ignored = SaveArchive.lock(c.getFilesDir(), key)) {
                    result = SaveSync.sync(c.getFilesDir(), key, extdata, folder);
                    if (result.outcome == SaveSync.Outcome.CONFLICT) here = newest(new File(SaveArchive.directory(c.getFilesDir(), key), "user"));
                }
            }
            if (result.outcome == SaveSync.Outcome.IMPORTED) say(activity, "Newer saves brought in from the sync folder.");
            int copies = result.conflictCopies;
            if (copies > 0) say(activity, "The sync folder holds " + copies + " conflict " + (copies == 1 ? "copy" : "copies") + " of this game's saves.");
            if (result.outcome != SaveSync.Outcome.CONFLICT) return;
            Boolean useFolder = ask(activity, key, here, result.folderTime);
            if (useFolder == null) return;
            synchronized (SYNCING) {
                try (FileChannel only = onlySync(c); SaveArchive.Guard ignored = SaveArchive.lock(c.getFilesDir(), key)) {
                    SaveSync.resolve(c.getFilesDir(), key, extdata, folder, useFolder);
                }
            }
        } catch (IOException | RuntimeException e) {
            // a game still running holds its saves and is only coming back to the front
            if (SaveArchive.IN_USE.equals(e.getMessage())) return;
            Log.w(TAG, "Syncing the saves of " + key, e);
            showAndWait(activity, () -> unsyncedNote(activity, e.getMessage()));
        }
    }

    /**
     * As the game closes, its save lock still held. On the UI thread, so that it ends before the lock is let go. A
     * closing game has no way to tell the player (Android drops its toasts), so a problem waits: the picker's catch-up
     * and the game's next start meet it again.
     */
    static void afterExit(Context c, String key) {
        Uri tree = folder(c);
        if (tree == null) return;
        try (FileChannel only = onlySync(c)) {
            SaveSync.sync(c.getFilesDir(), key, extdata(c, key), new TreeFolder(c.getContentResolver(), tree));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Syncing the saves of " + key, e);
        }
    }

    /**
     * Syncs every game's saves in the background: what a killed game left unexported, and what arrived meanwhile.
     * What could not be synced is listed to the player; a conflict's question waits for the game's next start.
     */
    static void catchUp(Activity activity) {
        Context c = activity.getApplicationContext();
        Uri tree = folder(c);
        if (tree == null) return;
        int seen = LAUNCHES.get();
        new Thread(() -> {
            SaveSync.Folder folder = new TreeFolder(c.getContentResolver(), tree);
            String[] keys = new File(c.getFilesDir(), "savedata").list();
            if (keys == null) return;
            Map<String, String> unsynced = new LinkedHashMap<>();
            for (String key : keys) {
                if (!GameKey.valid(key)) continue;
                try {
                    SaveSync.Outcome outcome = syncForPicker(c, key, folder, seen);
                    if (outcome == null) return;
                    if (outcome == SaveSync.Outcome.CONFLICT)
                        unsynced.put(key, "They differ here and in the sync folder. Start the game to choose which to keep.");
                } catch (IOException | RuntimeException e) {
                    if (SaveArchive.IN_USE.equals(e.getMessage())) continue;
                    Log.w(TAG, "Syncing the saves of " + key, e);
                    unsynced.put(key, e.getMessage());
                }
            }
            // a game started meanwhile tells its own
            if (!unsynced.isEmpty() && LAUNCHES.get() == seen) report(activity, unsynced);
        }, "save-sync").start();
    }

    /** One game's sync from the picker; null when a game has been started since seen, which has the saves to itself. */
    private static SaveSync.Outcome syncForPicker(Context c, String key, SaveSync.Folder folder, int seen) throws IOException {
        synchronized (SYNCING) {
            if (LAUNCHES.get() != seen) return null;
            try (FileChannel only = onlySync(c); SaveArchive.Guard ignored = SaveArchive.lock(c.getFilesDir(), key)) {
                return SaveSync.sync(c.getFilesDir(), key, extdata(c, key), folder).outcome;
            }
        }
    }

    /**
     * The ID of the extra data the game's header names, or null when it has none or its game file can't be read (removed,
     * or on a card that is out): then only extra data the game already made here is synced.
     */
    private static String extdata(Context c, String key) {
        try (SeekableByteChannel rom = Files.newByteChannel(new File(GameImport.pointed(c, key), "game/game.3ds").toPath())) {
            return ImportPlan.extdata(rom);
        } catch (IOException e) {
            Log.w(TAG, "Reading which extra data " + key + " has: " + e);
            return null;
        }
    }

    // --- the badge ------------------------------------------------------------------------------------------------

    /** What the picker's badge says of a game's saves. */
    static final class Status {
        private final String words;
        /** When this device's saves and the folder's became the same, or -1 when the badge says something else. */
        private final long syncedAt;
        /** The saves were held, as a game that is still closing holds them: worth asking again shortly. */
        final boolean busy;

        private Status(String words, long syncedAt, boolean busy) { this.words = words; this.syncedAt = syncedAt; this.busy = busy; }
        private Status(String words) { this(words, -1, false); }

        /** Whether this device and the folder hold the same saves. */
        boolean synced() { return syncedAt >= 0; }

        /** Worked out on each showing: how long ago moves on while the picker stays open. */
        String text() { return synced() ? "Synced " + ago(syncedAt) : words; }
    }

    static final Status SYNCING_NOW = new Status("Syncing\u2026");

    /**
     * Syncs one game's saves on a worker and reports on the UI thread what its badge says: the copy under way, then
     * the result, or null when a game was starting and nothing was looked at. Nothing is asked here; a conflict's
     * question waits for the game's next start.
     */
    static void status(Activity activity, String key, Consumer<Status> report) {
        Context c = activity.getApplicationContext();
        Uri tree = folder(c);
        if (tree == null) return;
        int seen = LAUNCHES.get();
        Consumer<Status> tell = status -> activity.runOnUiThread(() -> report.accept(status));
        new Thread(() -> {
            SaveSync.Folder folder = new TreeFolder(c.getContentResolver(), tree) {
                @Override public void copying(SaveSync.Outcome direction) {
                    tell.accept(new Status(direction == SaveSync.Outcome.EXPORTED ? "Uploading\u2026" : "Downloading\u2026"));
                }
            };
            try {
                SaveSync.Outcome outcome = syncForPicker(c, key, folder, seen);
                if (outcome == null) { tell.accept(null); return; }
                if (outcome == SaveSync.Outcome.CONFLICT) tell.accept(new Status("Conflict"));
                else {
                    long at = SaveSync.lastSynced(c.getFilesDir(), key, folder);
                    tell.accept(at < 0 ? new Status("No saves yet") : new Status(null, at, false));
                }
            } catch (IOException | RuntimeException e) {
                if (SaveArchive.IN_USE.equals(e.getMessage())) { tell.accept(new Status("In use", -1, true)); return; }
                Log.w(TAG, "Syncing the saves of " + key, e);
                tell.accept(new Status("Sync failed"));
            }
        }, "save-sync").start();
    }

    private static String ago(long at) {
        long now = System.currentTimeMillis();
        if (now - at < DateUtils.MINUTE_IN_MILLIS) return "just now";
        return DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString();
    }

    // --- what the player is asked and told ------------------------------------------------------------------------

    /** Games named one by one; a folder that went away fails for every one of them. */
    private static final int NAMED = 3;

    private static void report(Activity activity, Map<String, String> unsynced) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            StringBuilder text = new StringBuilder();
            int listed = 0;
            for (Map.Entry<String, String> one : unsynced.entrySet()) {
                if (listed++ == NAMED) break;
                text.append(name(one.getKey())).append(": ").append(one.getValue()).append("\n\n");
            }
            if (unsynced.size() > NAMED) text.append("And ").append(unsynced.size() - NAMED).append(" more games.");
            open(unsyncedNote(activity, text.toString().trim()));
        });
    }

    /** A dialog, not a toast: Android cuts a toast off after two lines. */
    private static AlertDialog unsyncedNote(Activity activity, String text) {
        return Palette.question(activity, false).setTitle("Saves not synced").setMessage(text)
                .setNegativeButton("OK", null).create();
    }

    private static void open(AlertDialog dialog) {
        dialog.show();
        Palette.confirmKeys(dialog);
    }

    private static String name(String key) {
        EmblemGames.Entry game = EmblemGames.entry(key);
        return game != null ? game.name : key;
    }

    /** True for the folder's saves, false for this device's, null for not now. */
    private static Boolean ask(Activity activity, String key, long here, long there) {
        AtomicReference<Boolean> answer = new AtomicReference<>();
        showAndWait(activity, () -> {
            java.text.DateFormat when = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
            // "Not now" is the negative button: the one focused, and what B does
            return Palette.question(activity, true)
                    .setTitle("Which saves for " + name(key) + "?")
                    .setMessage("They changed both on this device and in the sync folder.\n\nThis device: " + when.format(new Date(here))
                            + "\nSync folder: " + when.format(new Date(there))
                            + "\n\nThe other copy is kept: \"Undo the last restore or import\" brings it back. "
                            + "Not now plays this device's saves and syncs nothing.")
                    .setPositiveButton("Keep this device's", (d, w) -> answer.set(false))
                    .setNeutralButton("Use the folder's", (d, w) -> answer.set(true))
                    .setNegativeButton("Not now", null)
                    .create();
        });
        return answer.get();
    }

    /** From a worker thread: opens the dialog on the UI thread and returns once it is closed, or cannot be. */
    private static void showAndWait(Activity activity, Supplier<AlertDialog> make) {
        CountDownLatch closed = new CountDownLatch(1);
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) { closed.countDown(); return; }
            AlertDialog dialog = make.get();
            dialog.setOnDismissListener(d -> closed.countDown());
            open(dialog);
        });
        try {
            // a destroyed activity's dialog never reports that it closed
            while (!closed.await(500, TimeUnit.MILLISECONDS)) if (activity.isDestroyed()) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long newest(File file) {
        long newest = file.isFile() ? file.lastModified() : 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) newest = Math.max(newest, newest(child));
        return newest;
    }

    private static void say(Activity activity, String text) {
        activity.runOnUiThread(() -> Toast.makeText(activity.getApplicationContext(), text, Toast.LENGTH_LONG).show());
    }

    // --- the folder ----------------------------------------------------------------------------------------------

    private static class TreeFolder implements SaveSync.Folder {
        private final ContentResolver resolver;
        private final Uri tree;
        private final GameImport.DocumentsSource source;

        TreeFolder(ContentResolver resolver, Uri tree) {
            this.resolver = resolver;
            this.tree = tree;
            source = new GameImport.DocumentsSource(resolver, tree);
        }

        @Override public String id() { return tree.toString(); }

        @Override public String root() { return DocumentsContract.getTreeDocumentId(tree); }

        @Override public String name() throws IOException {
            try (Cursor cursor = about(root(), DocumentsContract.Document.COLUMN_DISPLAY_NAME)) {
                return cursor.isNull(0) ? "" : cursor.getString(0);
            }
        }

        @Override public List<ImportPlan.Entry> children(String folder) throws IOException { return source.children(folder); }

        @Override public InputStream read(String file) throws IOException { return source.read(file); }

        @Override public long modified(String file) throws IOException {
            try (Cursor cursor = about(file, DocumentsContract.Document.COLUMN_LAST_MODIFIED)) { return cursor.getLong(0); }
        }

        /** One column of a file or folder, the cursor on it. */
        private Cursor about(String id, String column) throws IOException {
            Cursor cursor = resolver.query(document(id), new String[]{column}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) return cursor;
            if (cursor != null) cursor.close();
            throw new IOException("Cannot read the sync folder");
        }

        @Override public String makeFolder(String parent, String name) throws IOException {
            create(parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
            return made(parent, name);
        }

        @Override public void write(String parent, String name, File from) throws IOException {
            // the "3comp-" keeps it apart from the temporary Syncthing itself makes while it receives the same file
            String temporary = SaveSync.UNFINISHED + name + ".tmp";
            String old = find(parent, temporary);
            if (old != null) delete(old);
            Uri made = create(parent, "application/octet-stream", temporary);
            try (InputStream in = new FileInputStream(from); ParcelFileDescriptor to = resolver.openFileDescriptor(made, "wt")) {
                if (to == null) throw new IOException("Cannot write to the sync folder");
                try (FileOutputStream out = new FileOutputStream(to.getFileDescriptor())) {
                    byte[] buffer = new byte[32768];
                    for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                    // on storage before the old file goes: a file cut short by a power loss would pass for a newer save
                    try { out.getFD().sync(); }
                    catch (SyncFailedException e) { Log.i(TAG, "This sync folder takes saves through a pipe, which has nothing to flush"); }
                }
            }
            // the old file is set aside, not deleted, until the new one has its name: some providers can't rename
            String aside = SaveSync.UNFINISHED + name + ".old.tmp", left = find(parent, aside);
            if (left != null) delete(left);
            old = find(parent, name);
            if (old != null) {
                rename(old, aside);
                old = made(parent, aside);
            }
            try {
                rename(made(parent, temporary), name);
                made(parent, name);
            } catch (IOException | RuntimeException e) {
                if (old != null) try { rename(old, name); } catch (IOException | RuntimeException failed) { e.addSuppressed(failed); }
                throw e;
            }
            if (old != null) delete(old);
        }

        private void rename(String id, String name) throws IOException {
            DocumentsContract.renameDocument(resolver, document(id), name);
        }

        @Override public void delete(String id) throws IOException {
            if (!DocumentsContract.deleteDocument(resolver, document(id))) throw new IOException("Cannot delete or replace a file in the sync folder");
        }

        private Uri document(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }

        private Uri create(String parent, String type, String name) throws IOException {
            Uri made = DocumentsContract.createDocument(resolver, document(parent), type, name);
            if (made == null) throw new IOException("Cannot write to the sync folder");
            return made;
        }

        /** The ID of what was just made: a provider may have given it another name than it was asked for. */
        private String made(String parent, String name) throws IOException {
            String id = find(parent, name);
            if (id == null) throw new IOException("Cannot name " + name + " in the sync folder");
            return id;
        }

        private String find(String parent, String name) throws IOException {
            for (ImportPlan.Entry entry : source.children(parent)) if (entry.name.equals(name)) return entry.id;
            return null;
        }
    }
}
