package io.github.zakuro.android;

/**
 * The name an installed game goes by: what its import pointer, saves, settings, layers and picker cart are kept under.
 * It is the game's title ID (16 uppercase hex digits), or for a ROM hack that runs under its base game's title ID,
 * that ID, a dash and the hack's short name ("0004000000179800-vow"), so the hack and its base game are two installs
 * with nothing shared.
 *
 * <p>What the running game or a 3DS format names by the title ID alone takes programId: the folders the runtime makes
 * from the game file's own ID inside an install (data/mods, data/states, user/savedata), update and DLC IDs, cache
 * files, and whatever is looked up by the game a file is.
 */
final class GameKey {
    private GameKey() { }

    private static final int ID_LENGTH = 16;
    /** A key, as a regular expression: other patterns are built from it. */
    static final String PATTERN = "[0-9A-F]{16}(-[a-z0-9]{1,24})?";
    /** The file in imports/ that points at a game's installed version, or the copy kept while it is replaced. */
    private static final String POINTER = PATTERN + "\\.active(\\.bak)?";

    static boolean valid(String key) { return key != null && key.matches(PATTERN); }

    /** The title ID of the game the key's install runs. */
    static String programId(String key) { return key.substring(0, ID_LENGTH); }

    /** Whether the key is a ROM hack's, a second install under its base game's title ID. */
    static boolean hack(String key) { return key.length() > ID_LENGTH; }

    /** The key of a ROM hack of the game with this title ID. */
    static String hack(String titleId, String shortName) {
        String key = titleId + "-" + shortName;
        if (!valid(key) || !hack(key)) throw new IllegalArgumentException("Not a ROM hack's key: " + key);
        return key;
    }

    /** The key an imports/ file is the pointer of, or null when it is not a pointer. */
    static String ofPointer(String fileName) {
        return fileName.matches(POINTER) ? fileName.substring(0, fileName.indexOf(".active")) : null;
    }
}
