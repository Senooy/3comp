package io.github.zakuro.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a mod's folder holds, as the layers ExaltDS keeps (Exalt.pick copies them). Read-only; nothing is written here.
 *
 * <p>The folder conventions understood:
 * <ul>
 *   <li>Luma3DS / Citra: {@code romfs}, {@code romfs_ext}, {@code exefs/code.ips|code.bps|code.bin} (or those beside
 *       romfs) and {@code exheader.bin}, in the folder itself or in {@code luma/titles/<id>} or {@code load/mods/<id>};</li>
 *   <li>the 3DSFE mod loader's SD layout {@code mods/<id>}: {@code romfs}, {@code ips/*.ips} (code patches, each
 *       applied in the order of its name) and {@code modpacks/<mod>/romfs}, each modpack its own layer;</li>
 *   <li>a {@code code patches} folder holding one IPS file per region ({@code NA.ips}, {@code EU.ips}, {@code JP.ips}),
 *       which mods ship for the player to rename to {@code code.ips}: the one for this game's region is that file.</li>
 * </ul>
 * {@code dlc} and {@code global} (Fates and Echoes only) are reported, not imported.
 *
 * <p>A mod with none of these folders ships loose files (most Mario Kart 7 tracks are one {@code .szs}): each is placed
 * where the game's own RomFS has a file or folder for it, and code patches under other names are taken as they are.
 */
final class ModLayout {
    /** A file of a layer: where it comes from and its path in the layer's folder. */
    static final class Item {
        final ImportPlan.Entry source; final String destination;
        Item(ImportPlan.Entry source, String destination) { this.source = source; this.destination = destination; }
    }
    /** A mod switched on or off as one. */
    static final class Layer {
        final String name; final List<Item> files = new ArrayList<>();
        /** One of several code patches, often versions of one change: it comes in switched off for the player to choose. */
        boolean choice;
        Layer(String name) { this.name = name; }
        boolean changesCode() {
            for (Item item : files) if (item.destination.startsWith("code/") || item.destination.startsWith("ips/") || isModule(item.destination)) return true;
            return false;
        }
    }
    static final class Result {
        final List<Layer> layers = new ArrayList<>();
        /** Things in the folder that were left out, in words for the player. */
        final List<String> notes = new ArrayList<>();
    }
    /** The files of the installed game's RomFS, which place a mod's loose files. */
    interface GameFiles {
        /** Their paths, / separated; null when the game is not set up, so nothing is known. */
        List<String> paths() throws IOException;
    }

    /**
     * The names mods use in file names for the region the game runs as, from its product code (CTR-P-AFEE). This is
     * the runtime's rule (zakuro-core cfg.rs, region_for_product_code), which tells the game its console region: J
     * Japan, P Europe, anything else the Americas (worldwide carts such as Pokémon's end in A). Null with no code: the
     * region is then unknown, and no patch is guessed.
     */
    static String[] regionNames(String product) {
        String code = product == null ? "" : product.trim();
        if (code.isEmpty()) return null;
        switch (code.charAt(code.length() - 1)) {
            case 'J': return new String[]{"jp", "jpn"};
            case 'P': return new String[]{"eu", "pal", "eur"};
            default: return new String[]{"na", "us", "usa"};
        }
    }
    private static final int MAX_DEPTH = 16, MAX_FILES = 200000;

    private ModLayout() { }

    static boolean isModule(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".cro") || lower.endsWith("/static.crs");
    }

    private static boolean isTitleFolder(String name) { return name.matches("(?i)[0-9a-f]{16}"); }

    private static boolean isCodeFile(String lower) {
        return lower.equals("code.ips") || lower.equals("code.bps") || lower.equals("code.bin") || lower.equals("exheader.bin");
    }

    private static boolean marker(ImportPlan.Entry entry) {
        String lower = entry.name.toLowerCase(Locale.ROOT);
        if (!entry.directory) return isCodeFile(lower);
        return lower.equals("romfs") || lower.equals("romfs_ext") || lower.equals("exefs") || lower.equals("modpacks")
                || lower.equals("ips") || lower.equals("code patches") || lower.equals("dlc") || lower.equals("global");
    }

    private static ImportPlan.Entry child(ImportPlan.Source source, ImportPlan.Entry folder, String name, boolean directory) throws IOException {
        for (ImportPlan.Entry entry : source.children(folder.id))
            if (entry.directory == directory && entry.name.equalsIgnoreCase(name)) return entry;
        return null;
    }

    /**
     * The folder that holds the mod when the user picked it or one above it: the picked folder itself when it holds mod
     * files, else the shallowest folders below that do. Where one of those has a {@code luma/titles} folder, only that is
     * looked in: it is what the mod installs, and the folders beside it are for PC tools (Rutile Ruby's
     * Extra_Files/ROM_Files). A folder named for another game's title id is skipped; when several remain, the one named
     * for this game, else none is chosen (it is ambiguous).
     */
    static ImportPlan.Entry findRoot(ImportPlan.Source source, ImportPlan.Entry picked, String titleId, List<String> notes) throws IOException {
        List<ImportPlan.Entry> level = new ArrayList<>(); level.add(picked);
        boolean other = false; int visited = 0;
        for (int depth = 0; depth <= 6 && !level.isEmpty(); depth++) {
            List<ImportPlan.Entry> found = new ArrayList<>(), next = new ArrayList<>();
            for (ImportPlan.Entry folder : level) {
                if (++visited > 5000) throw new IOException("Folder nesting or cycle limit");
                List<ImportPlan.Entry> entries = source.children(folder.id);
                if (entries == null) throw new IOException("Cannot read the folder");
                boolean marked = false;
                for (ImportPlan.Entry entry : entries) { ImportPlan.safeName(entry.name); if (marker(entry)) marked = true; }
                if (marked) {
                    if (isTitleFolder(folder.name) && !folder.name.equalsIgnoreCase(titleId)) other = true;
                    else found.add(folder);
                } else {
                    ImportPlan.Entry titles = lumaTitles(source, entries);
                    if (titles != null) next.add(titles);
                    else for (ImportPlan.Entry entry : entries) if (entry.directory) next.add(entry);
                }
            }
            if (found.size() > 1) {
                List<ImportPlan.Entry> named = new ArrayList<>();
                for (ImportPlan.Entry folder : found) if (folder.name.equalsIgnoreCase(titleId)) named.add(folder);
                if (named.size() == 1) return named.get(0);
                throw new IOException("Several mods found in this folder (" + names(found) + "). Import them one at a time.");
            }
            if (found.size() == 1) return found.get(0);
            level = next;
        }
        if (other) throw new IOException("This only has mods for other games, not game " + titleId + ".");
        return null;
    }

    /** The {@code luma/titles} folder among these entries of a folder, or null. */
    private static ImportPlan.Entry lumaTitles(ImportPlan.Source source, List<ImportPlan.Entry> entries) throws IOException {
        for (ImportPlan.Entry entry : entries)
            if (entry.directory && entry.name.equalsIgnoreCase("luma")) return child(source, entry, "titles", true);
        return null;
    }

    private static String names(List<ImportPlan.Entry> folders) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < folders.size() && i < 4; i++) out.append(i == 0 ? "" : ", ").append(folders.get(i).name);
        return folders.size() > 4 ? out + ", …" : out.toString();
    }

    /**
     * The layers of the mod in the folder: the folder's own files (named packName unless the folder has a name of its
     * own, as a mod's folder usually does), and one per modpack. Null when it holds nothing of a mod.
     */
    static Result detect(ImportPlan.Source source, ImportPlan.Entry picked, String packName, String titleId, String product, GameFiles game) throws IOException {
        Result result = new Result();
        if (picked.name.equalsIgnoreCase("romfs") || picked.name.equalsIgnoreCase("romfs_ext")) {
            // a folder that is itself the romfs
            Layer layer = new Layer(packName);
            walk(source, picked, picked.name.toLowerCase(Locale.ROOT) + "/", layer, new int[1], 0);
            if (!layer.files.isEmpty()) result.layers.add(layer);
            return result.layers.isEmpty() ? null : result;
        }
        ImportPlan.Entry root = findRoot(source, picked, titleId, result.notes);
        if (root == null) return loose(source, picked, packName, titleId, product, game, result);
        String own = isTitleFolder(root.name) || root.name.isEmpty() ? packName : root.name;
        Layer base = new Layer(own);
        int[] count = new int[1];
        Set<String> left = new HashSet<>();
        for (ImportPlan.Entry entry : source.children(root.id)) {
            String lower = entry.name.toLowerCase(Locale.ROOT);
            if (entry.directory) {
                switch (lower) {
                    case "romfs": case "romfs_ext": walk(source, entry, lower + "/", base, count, 0); break;
                    case "exefs": codeFolder(source, entry, base); break;
                    case "ips": ipsFolder(source, entry, base); break;
                    case "textures": walk(source, entry, "textures/", base, count, 0); break;
                    case "code patches": regionPatch(source, entry, titleId, product, base); break;
                    case "modpacks": modpacks(source, entry, packName, titleId, result); break;
                    case "dlc": case "global": if (!source.children(entry.id).isEmpty()) result.notes.add("“" + entry.name + "” was not imported: " + Glass.APP_NAME + " does not load it from a mod yet."); break;
                    default: if (!source.children(entry.id).isEmpty()) left.add(entry.name);
                }
            } else if (isCodeFile(lower)) base.files.add(new Item(entry, "code/" + lower));
        }
        if (!left.isEmpty()) result.notes.add("Not imported: " + String.join(", ", left) + ".");
        if (!base.files.isEmpty()) result.layers.add(0, base);
        return checked(result);
    }

    /** The result with its layers' names checked (the same name twice would overwrite one layer), or null without layers. */
    private static Result checked(Result result) throws IOException {
        if (result.layers.isEmpty()) return null;
        Set<String> used = new HashSet<>();
        for (Layer layer : result.layers) if (!used.add(layer.name.toLowerCase(Locale.ROOT))) throw new IOException("Two parts of this mod are both called “" + layer.name + "”.");
        return result;
    }

    /** A loose file of a mod: its path in the picked folder, split, and the file. */
    private static final class Loose {
        final String path; final String[] parts; final ImportPlan.Entry source;
        Loose(Item item) { path = item.destination; parts = path.split("/"); source = item.source; }
        /** Its path from part {@code from} up to, not including, part {@code to}. */
        String span(int from, int to) { return String.join("/", java.util.Arrays.asList(parts).subList(from, to)); }
    }

    /** The game's RomFS by lower-case path, folder and file name. */
    private static final class Index {
        final Map<String, String> files = new HashMap<>(), folders = new HashMap<>();
        final Map<String, List<String>> named = new HashMap<>();
        Index(List<String> paths) {
            for (String path : paths) {
                files.put(path.toLowerCase(Locale.ROOT), path);
                named.computeIfAbsent(path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT), n -> new ArrayList<>()).add(path);
                for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1))
                    folders.put(path.substring(0, slash).toLowerCase(Locale.ROOT), path.substring(0, slash));
            }
        }
    }

    /** What mod pages put beside a mod's files: never matched to the game by name alone. */
    private static final Set<String> DOCUMENTS = new HashSet<>(java.util.Arrays.asList("txt", "md", "pdf", "url", "html", "jpg", "jpeg", "gif", "webp"));

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** The files below picked that may be a mod's: not what macOS adds, nor what is in another game's title folder. */
    private static List<Loose> looseFiles(ImportPlan.Source source, ImportPlan.Entry picked, String titleId) throws IOException {
        Layer all = new Layer("");
        walk(source, picked, "", all, new int[1], 0);
        List<Loose> out = new ArrayList<>();
        next: for (Item item : all.files) {
            Loose file = new Loose(item);
            for (int i = 0; i < file.parts.length; i++) {
                String part = file.parts[i];
                if (part.equals("__MACOSX") || part.startsWith("._") || part.equals(".DS_Store")) continue next;
                if (i < file.parts.length - 1 && isTitleFolder(part) && !part.equalsIgnoreCase(titleId)) continue next;
            }
            out.add(file);
        }
        return out;
    }

    /** Whether there is a picture named as Citra dumps textures (tex1_…), as texture packs name theirs. */
    private static boolean holdsDumpedTexture(ImportPlan.Source source, ImportPlan.Entry folder, int depth) throws IOException {
        for (ImportPlan.Entry entry : source.children(folder.id)) {
            String lower = entry.name.toLowerCase(Locale.ROOT);
            if (!entry.directory && lower.startsWith("tex1_") && lower.endsWith(".png")) return true;
            if (entry.directory && depth < MAX_DEPTH && holdsDumpedTexture(source, entry, depth + 1)) return true;
        }
        return false;
    }

    private static Result loose(ImportPlan.Source source, ImportPlan.Entry picked, String packName, String titleId, String product, GameFiles game, Result result) throws IOException {
        // a texture pack is left to its importer, which has its own rules for names and notes beside the pictures
        if (holdsDumpedTexture(source, picked, 0)) return null;
        List<Loose> patches = new ArrayList<>(), others = new ArrayList<>();
        for (Loose file : looseFiles(source, picked, titleId)) {
            String type = extension(file.source.name);
            if (type.equals("ips")) patches.add(file);
            else if (!type.equals("png")) others.add(file);
        }
        Layer base = new Layer(isTitleFolder(picked.name) || picked.name.isEmpty() ? packName : picked.name);
        // a patch's read-me has no place in the game, so it is no reason to need the game's own file names
        boolean placeable = others.stream().anyMatch(file -> file.parts.length > 1 || !DOCUMENTS.contains(extension(file.source.name)));
        List<String> paths = game == null || !placeable ? null : game.paths();
        if (paths != null) placeInRomfs(new Index(paths), others, base, result.notes);
        else if (!others.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Loose file : others) names.add(file.path);
            result.notes.add("Not imported: " + list(names) + ".");
        }
        List<Loose> choices = regionPatches(source, picked, patches, titleId, product, base);
        if (choices.size() == 1 && base.files.stream().noneMatch(item -> item.destination.startsWith("code/")))
            base.files.add(new Item(choices.get(0).source, "ips/" + choices.get(0).source.name));
        else addChoices(choices, result);
        if (!base.files.isEmpty()) result.layers.add(0, base);
        return checked(result);
    }

    /**
     * Each file goes where the game has it: the longest end of its path that is a path of the game's; else a new file
     * in a folder of the game's (two folders deep, or below a folder another file showed to be the romfs); else the one
     * file of the game with its name. A name several files have, or two files for one place, refuse the whole mod.
     */
    private static void placeInRomfs(Index index, List<Loose> files, Layer layer, List<String> notes) throws IOException {
        Map<Loose, String> placed = new LinkedHashMap<>();
        Set<String> romfsRoots = new HashSet<>();
        for (Loose file : files)
            for (int from = 0; from < file.parts.length - 1; from++) {
                String found = index.files.get(file.span(from, file.parts.length).toLowerCase(Locale.ROOT));
                if (found == null) continue;
                placed.put(file, found);
                romfsRoots.add(file.span(0, from));
                break;
            }
        List<String> left = new ArrayList<>();
        String ambiguous = null;
        for (Loose file : files) {
            if (placed.containsKey(file)) continue;
            String name = file.source.name, type = extension(name);
            // saves and archives of the game's own are bare numbers or words: too little to go by
            if (type.isEmpty() || DOCUMENTS.contains(type)) { left.add(file.path); continue; }
            String found = newFile(index, file, romfsRoots);
            List<String> same = index.named.get(name.toLowerCase(Locale.ROOT));
            if (found == null && same != null && same.size() == 1) found = same.get(0);
            if (found != null) placed.put(file, found);
            else {
                left.add(file.path);
                if (same != null && ambiguous == null) ambiguous = "“" + file.path + "” could be any of " + same.size() + " files of the game ("
                        + String.join(", ", same.subList(0, Math.min(3, same.size()))) + (same.size() > 3 ? ", …" : "")
                        + "), and the mod does not say which. It needs a romfs folder laid out as the game's.";
            }
        }
        if (ambiguous != null) throw new IOException(ambiguous);
        if (!left.isEmpty()) notes.add("Not imported: " + list(left) + ".");
        if (placed.isEmpty()) return;
        Map<String, String> taken = new HashMap<>();
        for (Map.Entry<Loose, String> place : placed.entrySet()) {
            String other = taken.put(place.getValue().toLowerCase(Locale.ROOT), place.getKey().path);
            if (other != null) throw new IOException("“" + other + "” and “" + place.getKey().path + "” are both for the game's " + place.getValue()
                    + ", so they look like versions to choose from. Import the folder of the one you want.");
            layer.files.add(new Item(place.getKey().source, "romfs/" + place.getValue()));
        }
        notes.add("Placed by the game's own file names: " + list(new ArrayList<>(placed.values())) + ".");
    }

    private static String newFile(Index index, Loose file, Set<String> romfsRoots) {
        int last = file.parts.length - 1;
        for (int from = 0; from < last; from++) {
            String folder = index.folders.get(file.span(from, last).toLowerCase(Locale.ROOT));
            if (folder != null && (last - from > 1 || romfsRoots.contains(file.span(0, from)))) return folder + "/" + file.source.name;
        }
        return null;
    }

    /**
     * Takes the patches named for a region (NA.ips, EU.ips, …) or for this title: the one for this game becomes the
     * layer's code.ips, by regionPatch's rule. Returns the patches under other names.
     */
    private static List<Loose> regionPatches(ImportPlan.Source source, ImportPlan.Entry picked, List<Loose> patches, String titleId, String product, Layer layer) throws IOException {
        Set<String> regional = new HashSet<>();
        regional.add(titleId.toLowerCase(Locale.ROOT));
        for (String code : new String[]{"J", "P", "E"}) regional.addAll(java.util.Arrays.asList(regionNames(code)));
        Map<String, List<Loose>> folders = new LinkedHashMap<>();
        List<Loose> others = new ArrayList<>();
        for (Loose file : patches) {
            String stem = file.source.name.substring(0, file.source.name.length() - 4).toLowerCase(Locale.ROOT);
            if (regional.contains(stem)) folders.computeIfAbsent(file.span(0, file.parts.length - 1), f -> new ArrayList<>()).add(file);
            else others.add(file);
        }
        if (folders.size() > 1) throw new IOException("This has code patches by region in several folders (" + list(new ArrayList<>(folders.keySet()))
                + "), so they look like versions to choose from. Import the folder of the one you want.");
        for (List<Loose> folder : folders.values()) {
            ImportPlan.Entry at = picked;
            String[] parts = folder.get(0).parts;
            for (int i = 0; i < parts.length - 1; i++) at = child(source, at, parts[i], true);
            regionPatch(source, at, titleId, product, layer);
        }
        return others;
    }

    /** Several patches: a layer each, switched off, so versions of one change are never applied together. */
    private static void addChoices(List<Loose> patches, Result result) {
        if (patches.isEmpty()) return;
        Map<String, Integer> names = new HashMap<>();
        for (Loose file : patches) names.merge(file.source.name.toLowerCase(Locale.ROOT), 1, Integer::sum);
        for (Loose file : patches) {
            String name = file.source.name, stem = name.substring(0, name.length() - 4);
            // the same name in two folders: the folder tells them apart
            if (names.get(name.toLowerCase(Locale.ROOT)) > 1 && file.parts.length > 1) stem = file.parts[file.parts.length - 2] + " " + stem;
            Layer layer = new Layer(stem);
            layer.choice = true;
            layer.files.add(new Item(file.source, "ips/" + name));
            result.layers.add(layer);
        }
        result.notes.add("The code patches came in switched off, because they may be versions of one change: switch on the ones you want in Mods.");
    }

    private static String list(List<String> names) {
        return String.join(", ", names.subList(0, Math.min(4, names.size()))) + (names.size() > 4 ? " and " + (names.size() - 4) + " more" : "");
    }

    /** Why a folder that is neither a mod nor a texture pack is refused: what it holds, and what would make it a mod. */
    static String refusal(ImportPlan.Source source, ImportPlan.Entry picked, String what, String titleId, boolean setUp) throws IOException {
        List<String> names = new ArrayList<>();
        for (Loose file : looseFiles(source, picked, titleId)) names.add(file.path);
        return "This " + what + " holds neither a mod (romfs, ips or modpacks folders, or a code patch) nor PNG pictures (a texture pack). "
                + (names.isEmpty() ? "It holds no files for this game."
                : "It holds " + list(names) + (setUp ? ", and none of them could be placed among the game's files." : ". Loose game files can be placed only once the game is set up."));
    }

    private static void modpacks(ImportPlan.Source source, ImportPlan.Entry folder, String packName, String titleId, Result result) throws IOException {
        List<ImportPlan.Entry> packs = new ArrayList<>();
        for (ImportPlan.Entry pack : source.children(folder.id)) if (pack.directory) packs.add(pack);
        packs.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        for (ImportPlan.Entry pack : packs) {
            Layer layer = new Layer(pack.name);
            int[] count = new int[1];
            for (ImportPlan.Entry entry : source.children(pack.id)) {
                String lower = entry.name.toLowerCase(Locale.ROOT);
                if (entry.directory) {
                    if (lower.equals("romfs") || lower.equals("romfs_ext") || lower.equals("textures")) walk(source, entry, lower + "/", layer, count, 0);
                    else if (lower.equals("exefs")) codeFolder(source, entry, layer);
                    else if (lower.equals("ips")) ipsFolder(source, entry, layer);
                } else if (isCodeFile(lower)) layer.files.add(new Item(entry, "code/" + lower));
            }
            if (layer.files.isEmpty()) result.notes.add("The modpack “" + pack.name + "” holds no romfs or patches.");
            else result.layers.add(layer);
        }
    }

    private static void codeFolder(ImportPlan.Source source, ImportPlan.Entry folder, Layer layer) throws IOException {
        for (ImportPlan.Entry entry : source.children(folder.id)) {
            String lower = entry.name.toLowerCase(Locale.ROOT);
            if (!entry.directory && isCodeFile(lower)) layer.files.add(new Item(entry, "code/" + lower));
        }
    }

    private static void ipsFolder(ImportPlan.Source source, ImportPlan.Entry folder, Layer layer) throws IOException {
        for (ImportPlan.Entry entry : source.children(folder.id)) {
            if (entry.directory || !entry.name.toLowerCase(Locale.ROOT).endsWith(".ips")) continue;
            ImportPlan.safeName(entry.name);
            layer.files.add(new Item(entry, "ips/" + entry.name));
        }
    }

    /**
     * A folder of one IPS per region: this game's, as the layer's code.ips. One named for the title id wins; else the
     * one named for the region the game runs as. With that region unknown the import is refused rather than guessed:
     * another region's patch would make the game crash.
     */
    private static void regionPatch(ImportPlan.Source source, ImportPlan.Entry folder, String titleId, String product, Layer layer) throws IOException {
        List<ImportPlan.Entry> files = new ArrayList<>();
        for (ImportPlan.Entry entry : source.children(folder.id)) if (!entry.directory && entry.name.toLowerCase(Locale.ROOT).endsWith(".ips")) files.add(entry);
        if (files.isEmpty()) return;
        String[] regions = regionNames(product);
        for (ImportPlan.Entry entry : files) {
            String stem = entry.name.substring(0, entry.name.length() - 4).toLowerCase(Locale.ROOT);
            if (stem.equals(titleId.toLowerCase(Locale.ROOT))) { layer.files.add(new Item(entry, "code/code.ips")); return; }
        }
        if (regions == null) throw new IOException("3comp can't tell this game's region, so not which code patch in “" + folder.name + "” is for it. Set the game up again, then import the mod.");
        for (ImportPlan.Entry entry : files) {
            String stem = entry.name.substring(0, entry.name.length() - 4).toLowerCase(Locale.ROOT);
            if (java.util.Arrays.asList(regions).contains(stem)) {
                layer.files.add(new Item(entry, "code/code.ips"));
                return;
            }
        }
        // its files without its code changes would be half the mod, which can crash the game
        throw new IOException("“" + folder.name + "” has no code patch for this game's region (" + regions[0].toUpperCase(Locale.ROOT) + "), so this mod can't be used with it.");
    }

    /** Every file below folder, as prefix + its path; PNGs only below textures. */
    private static void walk(ImportPlan.Source source, ImportPlan.Entry folder, String prefix, Layer layer, int[] count, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("The mod's folders nest too deeply.");
        Set<String> names = new HashSet<>();
        for (ImportPlan.Entry entry : source.children(folder.id)) {
            ImportPlan.safeName(entry.name);
            if (!names.add(entry.name.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate name in the mod: " + entry.name);
            if (entry.id == null || entry.id.isEmpty()) throw new IOException("Missing document ID");
            if (++count[0] > MAX_FILES) throw new IOException("The mod has too many files.");
            if (entry.directory) walk(source, entry, prefix + entry.name + "/", layer, count, depth + 1);
            else if (!prefix.startsWith("textures/") || entry.name.toLowerCase(Locale.ROOT).endsWith(".png")) layer.files.add(new Item(entry, prefix + entry.name));
        }
    }
}
