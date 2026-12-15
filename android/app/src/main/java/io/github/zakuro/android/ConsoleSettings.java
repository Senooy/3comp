package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The console's own settings, as a 3DS keeps them in System Settings: the same for every game, and read by each as it
 * starts (settings.rs Console, zakuro-core cfg.rs).
 */
final class ConsoleSettings {
    static final String DEFAULT_NAME = "3comp";
    /** A 3DS's user name, in UTF-16 units. */
    static final int MAX_NAME_LENGTH = 10;
    /** By the 3DS's language number. */
    static final String[] LANGUAGES = {"Japanese", "English", "French", "German", "Italian", "Spanish", "Chinese (Simplified)",
            "Korean", "Dutch", "Portuguese", "Russian", "Chinese (Traditional)"};
    private static final int ENGLISH = 1;
    /** By the 3DS's sound output number. */
    static final String[] SOUND_OUTPUTS = {"Mono", "Stereo", "Surround"};
    private static final int STEREO = 1;
    static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September",
            "October", "November", "December"};
    private static final int[] DAYS = {31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    /** The country that follows each game's region. */
    static final int AUTOMATIC_COUNTRY = 0;

    /** A country as the 3DS numbers it. */
    static final class Country {
        final int id;
        final String name;
        Country(int id, String code) { this.id = id; name = new Locale("", code).getDisplayCountry(Locale.ENGLISH); }
    }
    // the 3DS's country numbers run on from the first of each region (cfg.rs COUNTRY_CODES)
    static final List<Country> AMERICAS = countries(8,
            "AIAGARAWBSBBBZBOBRVGCAKYCLCOCRDMDOECSVGFGDGPGTGYHTHNJMMQMXMSANNIPAPYPEKNLCVCSRTTTCUSUYVIVE");
    static final List<Country> EUROPE_AND_AUSTRALIA = countries(64,
            "ALAUATBEBABWBGHRCYCZDKEEFIFRDEGRHUISIEITLVLSLILTLUMKMTMEMZNANLNZNOPLPTRORURSSKSIZAESSZSECHTRGBZMZWAZMRMLNETDSDERDJSOADGIGGIMJEMC");

    private static final String NAME_PREF = "console_name", MONTH_PREF = "console_birth_month", DAY_PREF = "console_birth_day",
            COUNTRY_PREF = "console_country", LANGUAGE_PREF = "console_language", SOUND_PREF = "console_sound_output", MII_PREF = "console_mii";

    private ConsoleSettings() { }

    /** In the order of their names. */
    private static List<Country> countries(int first, String codes) {
        List<Country> out = new ArrayList<>();
        for (int i = 0; i < codes.length(); i += 2) out.add(new Country(first + i / 2, codes.substring(i, i + 2)));
        java.text.Collator names = java.text.Collator.getInstance(Locale.ENGLISH);
        out.sort((a, b) -> names.compare(a.name, b.name));
        return out;
    }

    static String name(Context c) { return Exalt.prefs(c).getString(NAME_PREF, DEFAULT_NAME); }
    /** A blank name is the default one. */
    static void setName(Context c, String name) {
        String trimmed = name.trim();
        save(Exalt.prefs(c).edit().putString(NAME_PREF, trimmed.isEmpty() ? DEFAULT_NAME : trimmed));
    }

    /** 1 to 12. */
    static int birthMonth(Context c) { return Exalt.prefs(c).getInt(MONTH_PREF, 1); }
    /** 1 to 31. */
    static int birthDay(Context c) { return Exalt.prefs(c).getInt(DAY_PREF, 1); }
    static int daysIn(int month) { return DAYS[month - 1]; }
    static void setBirthday(Context c, int month, int day) { save(Exalt.prefs(c).edit().putInt(MONTH_PREF, month).putInt(DAY_PREF, day)); }

    static int country(Context c) { return Exalt.prefs(c).getInt(COUNTRY_PREF, AUTOMATIC_COUNTRY); }
    static String countryName(int id) {
        for (List<Country> region : List.of(AMERICAS, EUROPE_AND_AUSTRALIA))
            for (Country country : region) if (country.id == id) return country.name;
        return "Automatic";
    }
    static void setCountry(Context c, int id) { save(Exalt.prefs(c).edit().putInt(COUNTRY_PREF, id)); }

    static int language(Context c) { return Exalt.prefs(c).getInt(LANGUAGE_PREF, ENGLISH); }
    static void setLanguage(Context c, int language) { save(Exalt.prefs(c).edit().putInt(LANGUAGE_PREF, language)); }

    static int soundOutput(Context c) { return Exalt.prefs(c).getInt(SOUND_PREF, STEREO); }
    static void setSoundOutput(Context c, int output) { save(Exalt.prefs(c).edit().putInt(SOUND_PREF, output)); }

    /** The imported Mii the player plays as (Miis.Mii.id); empty for the console's own, named as the console is. */
    static String mii(Context c) { return Exalt.prefs(c).getString(MII_PREF, ""); }
    static void setMii(Context c, String id) { save(Exalt.prefs(c).edit().putString(MII_PREF, id)); }

    /** Written before this returns: the game reads them in a process of its own. */
    private static void save(SharedPreferences.Editor edit) {
        if (!edit.commit()) throw new IllegalStateException("Could not save the console's settings");
    }

    /** As the native side reads them (settings.rs Console). */
    static JSONObject json(Context c) throws JSONException {
        return new JSONObject().put("username", name(c)).put("birth_month", birthMonth(c)).put("birth_day", birthDay(c))
                .put("country", country(c)).put("language", language(c)).put("sound_output", soundOutput(c))
                .put("miis", Miis.folder(c).getPath()).put("mii", mii(c));
    }
}
