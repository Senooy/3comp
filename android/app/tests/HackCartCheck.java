package io.github.zakuro.android;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.TreeSet;

/**
 * Host-side checks of a ROM hack's cart (GameKey): a hack set up from its base game's file under that game's title ID
 * is a second install with its own pointer, saves and settings, while what the running game names by its title ID
 * (mods, states, the save folder inside its saves) keeps that ID. Run with the platform android.jar on the classpath.
 */
public final class HackCartCheck {
    static int checks;
    private static final String FATES = "0004000000179800", VOW = "0004000000179800-vow";
    private static final String FATES_VERSION = "11111111-1111-4111-8111-111111111111", VOW_VERSION = "22222222-2222-4222-8222-222222222222";

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    private interface Action { void run() throws Exception; }

    static String refused(Action action, String what) throws Exception {
        try { action.run(); } catch (IOException | IllegalArgumentException e) { checks++; return String.valueOf(e.getMessage()); }
        throw new AssertionError(what + " was accepted");
    }

    private static void write(File file, String text) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws IOException { return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8); }

    private static void keys() throws Exception {
        require(GameKey.valid(FATES) && GameKey.valid(VOW), "both keys are valid");
        for (String bad : new String[]{null, "", "000400000017980", FATES + "-", FATES + "-VOW", FATES + "-v/w", FATES + "-" + "a".repeat(25), "../" + FATES, "00040000000a0500"})
            require(!GameKey.valid(bad), "the key " + bad + " is refused");
        require(GameKey.programId(VOW).equals(FATES) && GameKey.programId(FATES).equals(FATES), "a key's title ID is its first sixteen digits");
        require(GameKey.hack(VOW) && !GameKey.hack(FATES), "only the key with a short name is a hack's");
        require(GameKey.hack(FATES, "vow").equals(VOW), "a hack's key is made from its base game's title ID");
        refused(() -> GameKey.hack(FATES, "V.O.W"), "a hack's short name with capitals and dots");
        require(VOW.equals(GameKey.ofPointer(VOW + ".active")) && VOW.equals(GameKey.ofPointer(VOW + ".active.bak")), "a hack's pointer gives its whole key");
        require(FATES.equals(GameKey.ofPointer(FATES + ".active")), "a game's pointer gives its title ID");
        require(GameKey.ofPointer(VOW + ".setup") == null && GameKey.ofPointer("x.active") == null, "other files are no pointers");
    }

    private static void entries() throws Exception {
        EmblemGames.Entry fates = EmblemGames.FATES, vow = EmblemGames.FATES_VOW;
        require(vow.id.equals(VOW) && EmblemGames.entry(VOW) == vow && EmblemGames.entry(FATES) == fates, "each cart has its own entry");
        require(EmblemGames.base(vow) == fates && EmblemGames.base(fates) == null, "the hack's base game is Fates");
        require(EmblemGames.hacksOf(fates).equals(Collections.singletonList(vow)) && EmblemGames.hacksOf(vow).isEmpty(), "Fates has the one hack");
        // the hack's code is where Combat 60 fps is made, so its first setup must switch none on
        require(vow.combat.length == 0 && "16:9".equals(vow.wide), "the hack has 16:9 and no combat speed");
        EmblemGames.Entry file = EmblemGames.identified(FATES, "CTR-P-BFZE", "");
        require(file == fates, "the hack's game file is identified as Fates");
        require(EmblemGames.setUpAs(file, null) == fates && EmblemGames.setUpAs(file, VOW) == vow, "the file is set up as the cart asked for");
        String why = refused(() -> EmblemGames.setUpAs(EmblemGames.ECHOES, VOW), "another game's file as the hack");
        require(why.contains(vow.name) && why.contains(fates.name) && why.contains(EmblemGames.ECHOES.name), "the refusal names the three: " + why);
        refused(() -> EmblemGames.setUpAs(file, FATES + "-nohack"), "a hack 3comp doesn't know");
        refused(() -> EmblemGames.setUpAs(file, FATES), "a game's own key as a hack");
        EmblemGames.checkSetup(file, VOW);
        checks++;
        refused(() -> EmblemGames.checkSetup(EmblemGames.ECHOES, VOW), "another game's file for the hack set up again");
        orasHack(EmblemGames.OMEGA_RUBY, EmblemGames.RUTILE_RUBY, "000400000011C400-rutileruby", EmblemGames.ALPHA_SAPPHIRE);
        orasHack(EmblemGames.OMEGA_RUBY, EmblemGames.RUTHLESS_RUBY, "000400000011C400-ruthlessruby", EmblemGames.ALPHA_SAPPHIRE);
        orasHack(EmblemGames.ALPHA_SAPPHIRE, EmblemGames.STAR_SAPPHIRE, "000400000011C500-starsapphire", EmblemGames.OMEGA_RUBY);
        require(EmblemGames.hacksOf(EmblemGames.OMEGA_RUBY).equals(Arrays.asList(EmblemGames.RUTILE_RUBY, EmblemGames.RUTHLESS_RUBY)), "Omega Ruby's hacks, in the list's order");
        require(EmblemGames.hacksOf(EmblemGames.ALPHA_SAPPHIRE).equals(Collections.singletonList(EmblemGames.STAR_SAPPHIRE)), "Alpha Sapphire's one hack");
        gen7Hack(EmblemGames.ULTRA_SUN, EmblemGames.SUPERNOVA_SUN, "00040000001B5000-supernovasun", EmblemGames.ULTRA_MOON, true);
        gen7Hack(EmblemGames.ULTRA_SUN, EmblemGames.PHOTONIC_SUN, "00040000001B5000-photonicsun", EmblemGames.ULTRA_MOON, true);
        require(EmblemGames.hacksOf(EmblemGames.ULTRA_SUN).equals(Arrays.asList(EmblemGames.SUPERNOVA_SUN, EmblemGames.PHOTONIC_SUN)), "Ultra Sun has its two hacks");
        // Ultra Moon's one-screen layout is not made for its update, which Penumbra Moon always has
        gen7Hack(EmblemGames.ULTRA_MOON, EmblemGames.PENUMBRA_MOON, "00040000001B5100-penumbramoon", EmblemGames.ULTRA_SUN, false);
        require(EmblemGames.requiredUpdate(EmblemGames.RUTILE_RUBY) == 0 && EmblemGames.requiredUpdate(EmblemGames.entry(VOW)) == 0,
                "the other hacks are made from the game as it was released");
        ExaltSetup.Request request = new ExaltSetup.Request();
        require(request.hackKey() == null, "a setup is of the game as it is unless said");
        request.expected = VOW;
        require(VOW.equals(request.hackKey()), "the hack set up again stays the hack");
        request.expected = FATES;
        require(request.hackKey() == null, "Fates set up again stays Fates");
        request.expected = null; request.hack = VOW;
        require(VOW.equals(request.hackKey()), "the hack chosen for a first setup");
    }

    /** A hack that leaves the code ORAS's rows hook alone: its own cart, made from its own version only, with all its base game's rows. */
    private static void orasHack(EmblemGames.Entry game, EmblemGames.Entry hack, String key, EmblemGames.Entry otherVersion) throws Exception {
        require(hack.id.equals(key) && EmblemGames.entry(key) == hack && EmblemGames.entry(game.id) == game, hack.name + " and " + game.name + " each have their entry");
        require(EmblemGames.base(hack) == game && EmblemGames.hacksOf(game).contains(hack), hack.name + " is a hack of " + game.name);
        require(EmblemGames.setUpAs(game, key) == hack, game.name + "'s file is set up as " + hack.name);
        refused(() -> EmblemGames.setUpAs(otherVersion, key), otherVersion.name + "'s file as " + hack.name);
        require(game.wide.equals(hack.wide) && hack.pokemon && hack.oras && EmblemGames.oneScreen(hack), hack.name + " has its base game's rows");
    }

    /** A hack made for Ultra Sun's or Ultra Moon's v1.2 update: its own cart, its base game's rows, Gen 7's, and that update. */
    private static void gen7Hack(EmblemGames.Entry game, EmblemGames.Entry hack, String key, EmblemGames.Entry otherVersion, boolean oneScreen) throws Exception {
        require(hack.id.equals(key) && EmblemGames.entry(key) == hack && EmblemGames.entry(game.id) == game, hack.name + " and " + game.name + " each have their entry");
        require(EmblemGames.base(hack) == game && EmblemGames.hacksOf(game).contains(hack), hack.name + " is a hack of " + game.name);
        require(EmblemGames.setUpAs(game, key) == hack, game.name + "'s file is set up as " + hack.name);
        refused(() -> EmblemGames.setUpAs(otherVersion, key), otherVersion.name + "'s file as " + hack.name);
        require(game.wide.equals(hack.wide) && hack.pokemon && !hack.oras && EmblemGames.isGen7(key) && EmblemGames.oneScreen(hack) == oneScreen,
                hack.name + " has its base game's rows and Gen 7's");
        require(EmblemGames.requiredUpdate(hack) == 2 && EmblemGames.requiredUpdate(game) == 0 && "1.2".equals(EmblemGames.supportedUpdate(hack)),
                hack.name + " needs " + game.name + "'s v1.2 update (remaster 2), and " + game.name + " needs none");
        String why = EmblemGames.needsUpdate(hack);
        require(why.contains(hack.name) && why.contains(game.name) && why.contains("1.2"), "the setup says which update: " + why);
    }

    /** Both carts installed side by side, as GameImport.activate leaves them. */
    private static void install(File files) throws IOException {
        for (String[] cart : new String[][]{{FATES, FATES_VERSION}, {VOW, VOW_VERSION}}) {
            File version = new File(files, "imports/" + cart[1]);
            write(new File(version, "game/game.3ds"), "game");
            write(new File(version, "code/title.so"), "code of " + cart[0]);
            write(new File(files, "imports/" + cart[0] + ".active"), cart[1]);
            write(new File(files, "code-cache/" + cart[0] + "/objects"), "objects");
        }
    }

    private static void folders(File files) throws Exception {
        require(GameImport.importedIds(files).equals(new TreeSet<>(Arrays.asList(FATES, VOW))), "both carts are listed by their whole keys: " + GameImport.importedIds(files));
        File version = new File(files, "imports/" + VOW_VERSION);
        // the runtime reads these by the game file's own title ID
        require(GameImport.modsDir(version, VOW).equals(new File(version, "data/mods/" + FATES)), "the hack's mods folder is named by the title ID");
        write(new File(GameImport.modsDir(version, VOW), "exheader.bin"), "x");
        require(GameImport.hasMods(version, VOW) && !GameImport.hasMods(new File(files, "imports/" + FATES_VERSION), FATES), "the hack's code patches are its own");
        require(new StateFiles(new File(version, "data"), VOW).of(1, "state").equals(new File(version, "data/states/" + FATES + "/1.state")), "the hack's states are named by the title ID");
        java.util.Map<String, String> listed = new java.util.TreeMap<>();
        for (StorageDialog.Item item : StorageDialog.candidates(files)) listed.put(files.getCanonicalFile().toPath().relativize(item.file.toPath()).toString().replace('\\', '/'), item.label);
        require(!listed.containsKey("imports/" + VOW_VERSION) && !listed.containsKey("imports/" + FATES_VERSION), "neither cart's version is offered as an old import: " + listed);
        require(("Kept build files: " + EmblemGames.FATES_VOW.name).equals(listed.get("code-cache/" + VOW)), "the hack's build files are listed as its own: " + listed);
        require(("Kept build files: " + EmblemGames.FATES.name).equals(listed.get("code-cache/" + FATES)), "Fates' build files are listed: " + listed);
        require(GameSettings.from(Collections.emptyMap(), VOW).id.equals(VOW), "the hack has settings of its own");
        refused(() -> GameSettings.from(Collections.emptyMap(), FATES + "-VOW"), "settings for a bad key");
    }

    private static void saves(File files) throws Exception {
        // the saves' own folder is the cart's; the folder the game makes inside it has its title ID
        for (String cart : new String[]{FATES, VOW})
            try (SaveArchive.Guard held = SaveArchive.lock(files, cart)) { write(new File(files, "savedata/" + cart + "/user/savedata/" + FATES + "/Chapter0"), "save of " + cart); }
        require(SaveArchive.slots(files, VOW).equals(Collections.singletonList("Chapter0")) && SaveArchive.slots(files, FATES).equals(Collections.singletonList("Chapter0")), "each cart lists its own save slot");
        File fatesSave = new File(files, "savedata/" + FATES + "/user/savedata/" + FATES + "/Chapter0"), vowSave = new File(files, "savedata/" + VOW + "/user/savedata/" + FATES + "/Chapter0");
        SaveArchive.restoreFile(files, VOW, "Chapter0", new ByteArrayInputStream("save of the hack, later".getBytes(StandardCharsets.UTF_8)));
        require(read(vowSave).equals("save of the hack, later") && read(fatesSave).equals("save of " + FATES), "a save written to the hack leaves Fates' as it was");
        ByteArrayOutputStream exported = new ByteArrayOutputStream();
        SaveArchive.exportZip(files, VOW, exported);
        String why = refused(() -> SaveArchive.restoreZip(files, FATES, new ByteArrayInputStream(exported.toByteArray())), "the hack's save backup restored into Fates");
        require(why.contains("different game") && read(fatesSave).equals("save of " + FATES), "Fates' save is as it was: " + why);
        SaveArchive.restoreZip(files, VOW, new ByteArrayInputStream(exported.toByteArray()));
        require(read(vowSave).equals("save of the hack, later"), "the hack's backup restores into the hack");
    }

    public static void main(String[] args) throws Exception {
        keys();
        entries();
        File files = Files.createTempDirectory("hack-cart-check").toFile();
        try {
            install(files);
            folders(files);
            saves(files);
        } finally { GameImport.remove(files); }
        System.out.println("HackCart: " + checks + " checks passed");
    }
}
