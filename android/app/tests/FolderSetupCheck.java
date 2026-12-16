package io.github.zakuro.android;

/**
 * Host-side checks of setting up a folder of games, the parts that need no device: which files a folder scan reads and
 * whose update or DLC a title is (LibraryScan), the games a run has left (BatchQueue), and the working page's clock
 * (BatchSetup). From GhostNoodl's fork of 3comp.
 */
public final class FolderSetupCheck {
    static int checks;

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        scan();
        queue();
        clock();
        System.out.println("FolderSetup: " + checks + " checks passed");
    }

    static void scan() {
        require(LibraryScan.candidate("Mario Kart 7.3ds") && LibraryScan.candidate("game.CCI") && LibraryScan.candidate("a.cia") && LibraryScan.candidate("b.cxi"), "game files are read");
        require(!LibraryScan.candidate("readme.txt") && !LibraryScan.candidate("pack.zip") && !LibraryScan.candidate("3ds"), "other files are not");
        String refused = "This file is not a game (0004000E0011C500, CTR-P-ECLA): 3comp sets up 3DS games, not updates, DLC, demos or system titles.";
        String update = LibraryScan.otherTitle(refused, "update.cia");
        require("0004000E0011C500".equals(update) && LibraryScan.isUpdate(update) && !LibraryScan.isDlc(update), "an update is known by the reason setup gives");
        require(EmblemGames.ALPHA_SAPPHIRE.id.equals(LibraryScan.gameOfUpdate(update)), "an update's game");
        // ExaltSetup.updateId, the other way (that class loads the native library, so it is not called here)
        require(("0004000E" + LibraryScan.gameOfUpdate(update).substring(8)).equals(update), "and back, as setup names a game's update");
        String named = LibraryScan.otherTitle("The game file can't be read: encrypted.", "Fire Emblem Awakening Update v1.1 (0004000e000a0500).cia");
        require("0004000E000A0500".equals(named), "an encrypted update is known by the title in its name: " + named);
        require(LibraryScan.otherTitle("The game file can't be read.", "something.cia") == null, "an unreadable file with no title is left out");
        require(LibraryScan.otherTitle(null, "00040000000A0500.cia") == null, "a game's own title in a name says nothing");
        String dlc = "0004008C000A0500";
        require(LibraryScan.isDlc(dlc) && LibraryScan.dlcMayBe(dlc, EmblemGames.AWAKENING.id) && !LibraryScan.dlcMayBe(dlc, EmblemGames.FATES.id), "DLC is tried first with the game of its unique ID");
        require(LibraryScan.better("a.3ds", 10, "a.cia", 99) && !LibraryScan.better("a.cia", 99, "a.3ds", 10), "a cartridge dump is kept before a .cia");
        require(LibraryScan.better("a.3ds", 20, "b.3ds", 10) && !LibraryScan.better("a.3ds", 10, "b.3ds", 10), "then the larger; the first found stays on a tie");
    }

    static void queue() {
        BatchQueue.Saved s = new BatchQueue.Saved();
        s.folder = "content://com.android.externalstorage.documents/tree/1234-5678%3AROMs%2Fn3ds";
        s.updates = true; s.toCard = true; s.shaders = true;
        s.games.add(new BatchQueue.Game("00040000000A0500", "CTR-P-AFEE", "Fire Emblem Awakening",
                new BatchQueue.File("content://x/document/a.3ds", "a.3ds", "", 1234567890123L),
                new BatchQueue.File("content://x/document/u.cia", "u\tpdate.cia", "updates", -1), null));
        s.games.add(new BatchQueue.Game("0004000000030800", "CTR-P-AMKE", "Mario Kart 7", new BatchQueue.File("content://x/document/b.cia", "b.cia", "sub/dir", 5), null,
                new BatchQueue.File("content://x/document/d.cia", "d.cia", "sub", 9)));
        String text = BatchQueue.encode(s);
        BatchQueue.Saved back = BatchQueue.decode(text);
        require(back != null && back.games.size() == 2, "the games left are read back");
        require(back.folder.equals(s.folder) && back.updates && !back.dlc && back.toCard && back.shaders, "with the run's choices");
        BatchQueue.Game a = back.games.get(0), b = back.games.get(1);
        require(a.id.equals("00040000000A0500") && a.code.equals("CTR-P-AFEE") && a.name.equals("Fire Emblem Awakening"), "a game's identity");
        require(a.rom.uri.equals("content://x/document/a.3ds") && a.rom.size == 1234567890123L && a.rom.folder.isEmpty(), "its file");
        require(a.update != null && a.update.name.equals("u pdate.cia") && a.update.size == -1 && a.dlc == null, "its update, a tab in a name made a space, and no DLC");
        require(b.update == null && b.dlc != null && b.dlc.folder.equals("sub") && b.rom.folder.equals("sub/dir"), "the second game's files");
        require(BatchQueue.encode(back).equals(text), "written the same again");
        String one = BatchQueue.without(text, "00040000000A0500");
        require(one != null && BatchQueue.decode(one).games.size() == 1 && BatchQueue.decode(one).games.get(0).id.equals("0004000000030800"), "a finished game is taken out");
        require(BatchQueue.decode(one).toCard, "the choices stay");
        require(BatchQueue.without(one, "0004000000030800") == null, "the last one out leaves nothing");
        require(BatchQueue.without(text, "0004000000055D00").equals(text), "a game not in it changes nothing");
        require(BatchQueue.decode(null) == null && BatchQueue.decode("") == null && BatchQueue.decode("junk") == null && BatchQueue.decode("q0\ta\t1\t1\t1\t1\n") == null, "nothing kept, or unreadable: no run left");
        require(BatchQueue.decode(text + "not a game line\n").games.size() == 2, "a damaged line is left out");
        // only games as they are: a ROM hack's key (GameKey) is not a game a folder sets up
        require(BatchQueue.decode(text.replace("0004000000030800\t", "0004000000030800-vow\t")).games.size() == 1, "a ROM hack's key is left out");
        require(BatchQueue.names(back, 4).equals("Fire Emblem Awakening, Mario Kart 7") && BatchQueue.names(back, 1).equals("Fire Emblem Awakening and 1 more"), "the names shown");
    }

    static void clock() {
        require(BatchSetup.clockWords(1000, 0, 0, 0).isEmpty(), "no run, no clock");
        require(BatchSetup.clockWords(95_000, 5_000, 0, 0).equals("Working for 1 min 30 s"), "the run's time");
        String early = BatchSetup.clockWords(4_000_000, 1000, 3_970_000, 3_990_000);
        require(early.equals("Working for 1 h 6 min  ·  this game for 30 s"), "a step that just changed isn't counted: " + early);
        String slow = BatchSetup.clockWords(4_000_000, 1000, 2_000_000, 2_800_000);
        require(slow.startsWith("Working for 1 h 6 min  ·  this game for 33 min 20 s  ·  this step for 20 min 0 s") && slow.contains("Still working"), "a slow step says it is still working: " + slow);
    }
}
