package io.github.zakuro.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Host-side checks of the GameBanana lookup (ModSearch), the parts that need no device and no org.json: fitting
 * GameBanana's game names to 3DS games', the searches tried, which mods look like HD packs, and that a download's name
 * and the site's text stay plain. Reading GameBanana's answers needs Android's org.json, which android.jar only stubs.
 * From GhostNoodl's fork of 3comp.
 */
public final class ModSearchCheck {
    static int checks;

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        names();
        System.out.println("ModSearch: " + checks + " checks passed");
    }

    static ModSearch.Site site(int id, String name) { return new ModSearch.Site(id, name); }

    static void names() {
        require(ModSearch.plain("Pokémon  Omega Ruby™").equals("Pokemon Omega Ruby"), "accents and marks go: " + ModSearch.plain("Pokémon  Omega Ruby™"));
        List<ModSearch.Site> pokemon = new ArrayList<>();
        Collections.addAll(pokemon, site(7790, "Pokemon Ruby and Sapphire"), site(5877, "Pokemon Omega Ruby and Alpha Sapphire"), site(19666, "Pokemon masters EX"), site(6437, "Mental Omega"));
        require(ModSearch.best("Pokémon Omega Ruby", pokemon).id == 5877, "Omega Ruby's page");
        require(ModSearch.best("Pokémon Alpha Sapphire", pokemon).id == 5877, "Alpha Sapphire shares it");
        List<ModSearch.Site> kart = new ArrayList<>();
        Collections.addAll(kart, site(5709, "Mario Kart 8"), site(6084, "Mario Party 7"), site(5718, "Mario Kart DS"), site(5955, "Mario Kart 7"));
        require(ModSearch.best("Mario Kart 7", kart).id == 5955, "the exact name wins");
        kart.remove(3);
        require(ModSearch.best("Mario Kart 7", kart) == null, "another game of the series is not taken for it");
        List<ModSearch.Site> emblem = new ArrayList<>();
        Collections.addAll(emblem, site(8601, "Fire Emblem Warriors"), site(17832, "Fire Emblem Engage"), site(6285, "Fire Emblem Fates"));
        require(ModSearch.best("Fire Emblem Echoes: Shadows of Valentia", emblem) == null, "nor a longer name's start");
        require(ModSearch.best("Fire Emblem Fates", emblem).id == 6285, "Fates");
        List<String> queries = ModSearch.queries("Fire Emblem Echoes: Shadows of Valentia");
        require(queries.get(0).equals("Fire Emblem Echoes: Shadows of Valentia") && queries.get(1).equals("Fire Emblem Echoes"), "searches get shorter: " + queries);
        require(queries.get(queries.size() - 1).split(" ").length >= 2, "down to two words");
        require(ModSearch.looksHd("Amateur Awakening HD") && ModSearch.looksHd("FE Echoes: SoV HD Texture Pack") && ModSearch.looksHd("4K upscale"), "HD packs by name");
        require(!ModSearch.looksHd("Sully Hair Edit") && !ModSearch.looksHd("Shadow dragon") && !ModSearch.looksHd("Chrom's method"), "other mods are not");
        require(ModSearch.fileName("../../evil/pack name (v2).zip").equals("pack name (v2).zip"), "a download's name is only a name: " + ModSearch.fileName("../../evil/pack name (v2).zip"));
        require(ModSearch.fileName("..").equals("download") && ModSearch.fileName("a\\b\\c.7z").equals("c.7z") && !ModSearch.fileName(".hidden.zip").startsWith("."), "no dots or folders");
        require(ModSearch.shown("two\nlines\u0007 here", 40).equals("two lines here") && ModSearch.shown("abcdefghij", 5).length() <= 5, "site text is one bounded line");
        require(ModSearch.size(24_000).equals("24 KB") && ModSearch.size(10).equals("1 KB") && ModSearch.size(0).equals("0 KB") && ModSearch.size(3L << 20).equals("3.0 MB"), "small files in KB: " + ModSearch.size(24_000));
    }
}
