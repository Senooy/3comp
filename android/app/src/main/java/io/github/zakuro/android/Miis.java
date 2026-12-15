package io.github.zakuro.android;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The Miis the player imported, any number of them, for every game: one .ffsd file each, named after its contents so
 * that the same Mii is only there once. A game gets them as it starts (mii_selector.rs ImportedMiis).
 */
final class Miis {
    /** How many Miis a 3DS has room for, the console's own included (mii_selector.rs DATABASE_PLACES). */
    static final int CONSOLE_ROOM = 100;
    private static final String SUFFIX = ".ffsd";

    // a Mii file, .cfsd or .ffsd (they differ only in the console the Mii says it is from): the 3DS's own Mii data, then two bytes of padding and a big endian checksum of all before it
    private static final int SIZE = 0x60, CHECKSUM = 0x5E, FORMAT_VERSION = 3;
    private static final int NAME = 0x1A, NAME_SIZE = 20;

    static final class Mii {
        /** Its file's name, which tells it apart from the others. */
        final String id;
        final String name;
        Mii(String id, String name) { this.id = id; this.name = name; }
    }

    private Miis() { }

    static File folder(Context c) { return new File(c.getFilesDir(), "miis"); }

    /** In the order of their names. */
    static List<Mii> list(File folder) throws IOException {
        List<Mii> out = new ArrayList<>();
        File[] files = folder.listFiles((dir, name) -> name.endsWith(SUFFIX));
        if (files == null) return out;
        for (File file : files) out.add(new Mii(file.getName(), name(Files.readAllBytes(file.toPath()))));
        java.text.Collator names = java.text.Collator.getInstance();
        out.sort((a, b) -> { int order = names.compare(a.name, b.name); return order != 0 ? order : a.id.compareTo(b.id); });
        return out;
    }

    static void remove(File folder, String id) throws IOException { Files.delete(new File(folder, id).toPath()); }
    static void removeAll(File folder) throws IOException { for (Mii mii : list(folder)) remove(folder, mii.id); }

    /** What an import did. */
    static final class Added {
        int miis, known, refused;

        String summary() {
            List<String> out = new ArrayList<>();
            if (miis > 0) out.add(miis == 1 ? "1 Mii imported." : miis + " Miis imported.");
            if (known > 0) out.add(known == 1 ? "1 was already here." : known + " were already here.");
            if (refused > 0) out.add((refused == 1 ? "1 file isn't" : refused + " files aren't") + " a 3DS Mii (.cfsd or .ffsd).");
            return String.join(" ", out);
        }
    }

    /** Imports the files the player picked. Slow with many: not on the main thread. */
    static Added add(Context c, List<Uri> files) throws IOException {
        ContentResolver resolver = c.getContentResolver();
        Added added = new Added();
        for (Uri file : files) {
            try (InputStream in = resolver.openInputStream(file)) {
                if (in == null) throw new IOException("Could not open " + file);
                add(folder(c), in, added);
            }
        }
        return added;
    }

    static void add(File folder, InputStream in, Added added) throws IOException {
        byte[] data = read(in);
        if (isMii(data)) {
            File file = new File(folder, id(data));
            if (file.isFile()) { added.known++; return; }
            write(file, data);
            added.miis++;
        } else added.refused++;
    }

    /** The file, or as much of it as shows that it is too big to be a Mii. */
    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[SIZE + 1];
        for (int n; out.size() <= SIZE && (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Whole or not at all: a game may start, or the app end, at any time. */
    private static void write(File file, byte[] data) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        File partial = new File(file.getPath() + ".part");
        Files.write(partial.toPath(), data);
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static boolean isMii(byte[] data) {
        return data.length == SIZE && data[0] == FORMAT_VERSION
                && crc16(data, CHECKSUM) == ((data[CHECKSUM] & 0xFF) << 8 | data[CHECKSUM + 1] & 0xFF);
    }

    /** CRC-16/XMODEM, what Mii data is checked with. */
    private static int crc16(byte[] data, int length) {
        int crc = 0;
        for (int i = 0; i < length; i++) {
            crc ^= (data[i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) crc = ((crc & 0x8000) != 0 ? crc << 1 ^ 0x1021 : crc << 1) & 0xFFFF;
        }
        return crc;
    }

    private static String name(byte[] mii) {
        if (mii.length != SIZE) return "?";
        String name = new String(mii, NAME, NAME_SIZE, StandardCharsets.UTF_16LE);
        int end = name.indexOf('\0');
        return end < 0 ? name : name.substring(0, end);
    }

    private static String id(byte[] data) {
        byte[] hash;
        try { hash = MessageDigest.getInstance("SHA-256").digest(data); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); } // every Android has it
        StringBuilder out = new StringBuilder();
        for (byte b : Arrays.copyOf(hash, 8)) out.append(String.format("%02x", b));
        return out + SUFFIX;
    }
}
