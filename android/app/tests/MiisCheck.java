package io.github.zakuro.android;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Host checks of Mii import (Miis): what it takes, names, doubles, removal, and many of them. */
public final class MiisCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    /** A default Mii of the Wii U's and 3DS's kind, "Matt", with its checksum as the file has it. */
    private static final String MATT = "03000010000000000000000020000000000000000000000000" + "04de30c330c830000000000000000000000000000040408fa01e01"
            + "2c66831c0934451ca31608686f00822d5062b050" + "0000000000000000000000000000000000000000" + "00006c49";

    private static byte[] bytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static byte[] named(String name) {
        byte[] mii = bytes(MATT);
        mii[3] = 0x30; // from a 3DS, as in a .cfsd; Matt has a .ffsd's 0x10
        java.util.Arrays.fill(mii, 0x1A, 0x2E, (byte) 0);
        byte[] text = name.getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(text, 0, mii, 0x1A, text.length);
        int crc = 0;
        for (int i = 0; i < 0x5E; i++) {
            crc ^= (mii[i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) crc = ((crc & 0x8000) != 0 ? crc << 1 ^ 0x1021 : crc << 1) & 0xFFFF;
        }
        mii[0x5E] = (byte) (crc >> 8);
        mii[0x5F] = (byte) crc;
        return mii;
    }

    private static Miis.Added add(File folder, byte[]... files) throws Exception {
        Miis.Added added = new Miis.Added();
        for (byte[] file : files) Miis.add(folder, new ByteArrayInputStream(file), added);
        return added;
    }

    public static void main(String[] args) throws Exception {
        File folder = new File(Files.createTempDirectory("miis").toFile(), "miis");
        check(Miis.list(folder).isEmpty(), "no folder yet");

        byte[] broken = bytes(MATT);
        broken[0x30] ^= 1;
        Miis.Added added = add(folder, bytes(MATT), bytes(MATT), broken, new byte[0], new byte[0x60], "a picture".getBytes(), new byte[100_000]);
        check(added.miis == 1 && added.known == 1 && added.refused == 5, "first import: " + added.summary());
        check(added.summary().equals("1 Mii imported. 1 was already here. 5 files aren't a 3DS Mii (.cfsd or .ffsd)."), added.summary());
        List<Miis.Mii> list = Miis.list(folder);
        check(list.size() == 1 && list.get(0).name.equals("\u30de\u30c3\u30c8"), "Matt's name");

        // any number, a full ten letters in a name, in the order of their names
        byte[][] many = new byte[1000][];
        for (int i = 0; i < many.length; i++) many[i] = named(String.format("Player%04d", many.length - 1 - i));
        added = add(folder, many);
        check(added.miis == many.length, "many: " + added.summary());
        list = Miis.list(folder);
        check(list.size() == many.length + 1 && list.get(0).name.equals("Player0000") && list.get(999).name.equals("Player0999"), "many listed in order");
        Miis.remove(folder, list.get(0).id);
        check(Miis.list(folder).size() == many.length && Miis.list(folder).get(0).name.equals("Player0001"), "removed");

        Miis.removeAll(folder);
        check(folder.list().length == 0, "all removed, nothing left over");
        Files.delete(folder.toPath());
        Files.delete(folder.getParentFile().toPath());
        System.out.println("MiisCheck passed");
    }
}
