package io.github.zakuro.android;

import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A game's cheats (Action Replay and Gateway codes, with Luma's extensions): the bundled cheats database's for its title
 * ID, and for its update's when one is installed, merged by name with the game's own cheat file, data/cheats/&lt;title
 * id&gt;.txt in Citra's format, which the game reads when it starts. The native side (crates/zakuro-android/src/
 * cheat_list.rs) reads and writes that file; the database is never changed. Every call reads files: call it off the
 * main thread where a list is long.
 */
final class Cheats {
    static { System.loadLibrary("zakuro_android"); }

    private static native String nativeList(String data, String db, String programId, boolean update);
    private static native String nativeSet(String data, String db, String programId, boolean update, String name, boolean on);
    private static native String nativeAdd(String data, String db, String programId, boolean update, String name, String code);
    private static native String nativeImport(String data, String db, String programId, boolean update, String file);
    private static native String nativeRemove(String data, String db, String programId, boolean update, String name);

    /** The database in the APK, by title ID: {"&lt;title id&gt;": {"&lt;name&gt;": ["XXXXXXXX YYYYYYYY", ...]}}. */
    private static final String DATABASE_ASSET = "cheats/3ds.json";
    /** The most a cheat file to import may hold; a cheat file is text, far smaller. */
    private static final int MOST_IMPORT_BYTES = 4 << 20;

    private Cheats() { }

    /** What the cheats screens say under the list. */
    static final String NOTE = "Cheats change the game's memory while it runs: Action Replay and Gateway codes, and Luma's. The list "
            + "holds the cheats database's codes for this game; a code is made for one release and version of it, and one made "
            + "for another can crash the game or harm a save, so back up your saves first. Codes turned off leave what they "
            + "changed. Import reads a Citra cheat file ([Name] above each code) or a Luma cheats.txt. Changes take effect "
            + "when the game next starts.";

    /** One cheat of the list. */
    static final class Cheat {
        final String name;
        final boolean on;
        /** The player's own (added or imported), not the database's: only these can be removed. */
        final boolean mine;
        /** Why it can't run (a code 3comp doesn't run), or null. */
        final String unsupported;

        Cheat(JSONObject row) {
            name = row.optString("name");
            on = row.optBoolean("on");
            mine = row.optBoolean("mine");
            unsupported = row.isNull("unsupported") ? null : row.optString("unsupported");
        }
    }

    /** The game's cheats, the player's own first, then the database's. */
    static List<Cheat> list(Context c, String id) throws Exception {
        Game game = game(c, id);
        JSONArray rows = answer(nativeList(game.data, game.db, game.programId, game.update)).getJSONArray("cheats");
        List<Cheat> out = new ArrayList<>(rows.length());
        for (int i = 0; i < rows.length(); i++) out.add(new Cheat(rows.getJSONObject(i)));
        return out;
    }

    static void set(Context c, String id, String name, boolean on) throws Exception {
        Game game = game(c, id);
        answer(nativeSet(game.data, game.db, game.programId, game.update, name, on));
    }

    /** The player's own cheat: a name and its code, one "XXXXXXXX YYYYYYYY" line each. It is on. */
    static void add(Context c, String id, String name, String code) throws Exception {
        Game game = game(c, id);
        answer(nativeAdd(game.data, game.db, game.programId, game.update, name, code));
    }

    /** Adds the cheats of a file in Citra's or Luma's format, off; returns what was added. */
    static String importFrom(Context c, String id, Uri file) throws Exception {
        String text;
        try (InputStream in = c.getContentResolver().openInputStream(file)) {
            if (in == null) throw new IOException("The file can't be opened.");
            text = new String(read(in, MOST_IMPORT_BYTES), StandardCharsets.UTF_8);
        }
        Game game = game(c, id);
        return answer(nativeImport(game.data, game.db, game.programId, game.update, text)).getString("said");
    }

    static void remove(Context c, String id, String name) throws Exception {
        Game game = game(c, id);
        answer(nativeRemove(game.data, game.db, game.programId, game.update, name));
    }

    /** What the native side needs to find a game's cheats. */
    private static final class Game {
        final String data, db, programId;
        final boolean update;
        Game(String data, String db, String programId, boolean update) { this.data = data; this.db = db; this.programId = programId; this.update = update; }
    }

    private static Game game(Context c, String id) throws IOException {
        // the folder the game starts with (GameLaunch's "data"), where the runtime reads its cheat file
        File data = new File(GameImport.active(c, id), "data");
        return new Game(data.getAbsolutePath(), database(c).getAbsolutePath(), GameKey.programId(id), ExaltSetup.installedUpdate(c, id) != null);
    }

    /** The native side's answer: its JSON, or what went wrong, thrown. */
    private static JSONObject answer(String json) throws Exception {
        if (json == null) throw new IOException("The cheats could not be read.");
        JSONObject answer = new JSONObject(json);
        if (answer.has("error")) throw new IOException(answer.getString("error"));
        return answer;
    }

    /**
     * The database as a file the native side can read: the APK's copy, written to the app's files once per app version
     * (an update may bring a newer database), the copies of other versions removed.
     */
    private static synchronized File database(Context c) throws IOException {
        File folder = new File(c.getFilesDir(), "cheats");
        long version;
        try { version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode(); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new IOException("This app's version can't be read", e); }
        File copy = new File(folder, "3ds-" + version + ".json");
        if (copy.isFile()) return copy;
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Could not make " + folder);
        File temporary = new File(folder, copy.getName() + ".tmp");
        try (InputStream in = c.getAssets().open(DATABASE_ASSET); java.io.FileOutputStream out = new java.io.FileOutputStream(temporary)) {
            byte[] buffer = new byte[64 << 10];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            out.getFD().sync();
        }
        if (!temporary.renameTo(copy)) throw new IOException("Could not write " + copy);
        File[] old = folder.listFiles((dir, name) -> name.startsWith("3ds-") && !name.equals(copy.getName()));
        if (old != null) for (File f : old) if (!f.delete()) android.util.Log.w("EmblemDS", "Could not remove the old cheats database " + f);
        return copy;
    }

    private static byte[] read(InputStream in, int most) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 << 10];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > most) throw new IOException("That file is too big for a cheat file (more than " + (most >> 20) + " MB).");
        }
        return out.toByteArray();
    }
}
