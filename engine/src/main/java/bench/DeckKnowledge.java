package bench;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

import forge.ai.simulation.AiCardLists;
import forge.ai.simulation.ComboCatalog;
import forge.ai.simulation.DeckCombos;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.player.Player;
import forge.item.PaperCard;

/**
 * Deck knowledge for the AI seats: the combos each deck in a game can make ({@link DeckCombos}, patch 0032).
 *
 * <p>Sources, both offline:
 * <ul>
 *   <li>Forge's combo catalogue ({@code ai-combos.txt} and the two card pairs of the Commander lists).</li>
 *   <li>A local snapshot of Commander Spellbook ({@code data/spellbook/variants-<version>.tsv.gz}), when it has been
 *       generated with {@code scripts/spellbook-snapshot.py}. Commander Spellbook states no license for its data, so
 *       the snapshot is not committed; {@code data/spellbook/SNAPSHOT.json} pins the export it was made from. Without
 *       the file, only the catalogue is used, and the run's record says so.</li>
 * </ul>
 * Nothing is downloaded: the bench makes no network request.
 *
 * <p>A combo is listed for a deck only when every one of its cards is in the deck (a card that must be the commander
 * only when it is). Spellbook combos with a generic requirement ("a sacrifice outlet") are left out: which card fills
 * it can't be checked by name. Combos with the same cards are listed once, the strongest kind kept (win, lock, mana,
 * other). A deck's list is computed once per deck version and knowledge source, and kept in
 * {@code runs/deck-combos/<source>/<deck hash>.tsv}.
 */
final class DeckKnowledge {
    private DeckKnowledge() {
    }

    /** A Spellbook combo, as read from the snapshot. Card names are shared between combos (one string per card). */
    private record Variant(String id, ComboCatalog.Type type, String[] cards, String[] keys, boolean[] commander) {
    }

    /** The version of how a deck's list is computed and kept: a change to either makes the kept lists stale. */
    private static final int FORMAT = 2;

    /** The snapshot's combos: read only when a deck's list is not kept yet, and let go once read decks are done. */
    private static List<Variant> variants;
    private static String source;
    private static Path snapshotFile;
    private static final Map<String, List<DeckCombos.Combo>> BY_DECK = new ConcurrentHashMap<>();

    /** Same knowledge for every seat: each player's deck's combos, from the decklists of the game. */
    static DeckCombos forGame(Game game) {
        final Map<Integer, List<DeckCombos.Combo>> combos = new LinkedHashMap<>();
        for (Player p : game.getRegisteredPlayers()) {
            combos.put(p.getId(), forDeck(p.getRegisteredPlayer().getDeck()));
        }
        return new DeckCombos(combos, "open decklists; " + source());
    }

    /** What the seats know, for the run's record: the sources and their versions. */
    static synchronized String source() {
        describe();
        return source;
    }

    /** Computes (or reads) the lists of a run's decks up front, then lets the snapshot's combos go. */
    static void prepare(Iterable<Deck> decks) {
        for (Deck d : decks) {
            forDeck(d);
        }
        release();
    }

    static List<DeckCombos.Combo> forDeck(Deck deck) {
        final String hash = deckHash(deck);
        return BY_DECK.computeIfAbsent(source() + "|" + hash, k -> readOrCompute(deck, hash));
    }

    private static List<DeckCombos.Combo> readOrCompute(Deck deck, String hash) {
        final Path file = cacheDir().resolve(hash + ".tsv");
        if (Files.isRegularFile(file)) {
            try {
                final List<DeckCombos.Combo> out = new ArrayList<>();
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    final String[] f = line.split("\t");
                    if (f.length == 3) {
                        out.add(new DeckCombos.Combo(f[1], ComboCatalog.Type.valueOf(f[0]), List.of(f[2].split("\\|"))));
                    }
                }
                return out;
            } catch (IOException | IllegalArgumentException e) {
                // a damaged cache file: computed again below
            }
        }
        final List<DeckCombos.Combo> out = compute(deck);
        try {
            Files.createDirectories(file.getParent());
            final StringBuilder sb = new StringBuilder();
            for (DeckCombos.Combo c : out) {
                sb.append(c.type()).append('\t').append(c.name()).append('\t').append(String.join("|", c.slots())).append('\n');
            }
            final Path tmp = file.resolveSibling(file.getFileName() + ".tmp" + Thread.currentThread().getId());
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // the cache is an optimization: the list is used without it
        }
        return out;
    }

    /** The combos all of whose cards are in the deck, strongest kind first, each set of cards once. */
    static List<DeckCombos.Combo> compute(Deck deck) {
        final Set<String> cards = new HashSet<>();
        final Set<String> commanders = new HashSet<>();
        for (Map.Entry<DeckSection, CardPool> s : deck) {
            for (Map.Entry<PaperCard, Integer> e : s.getValue()) {
                cards.add(key(e.getKey().getName()));
                if (s.getKey() == DeckSection.Commander) {
                    commanders.add(key(e.getKey().getName()));
                }
            }
        }
        final Map<Set<String>, DeckCombos.Combo> byCards = new HashMap<>();
        for (ComboCatalog.Entry e : ComboCatalog.assemblyEntries()) {
            final List<String> slots = new ArrayList<>();
            for (String spec : e.slotSpecs()) {
                // every alternative the deck has (the token doubler may be Primal Vigor rather than Doubling Season)
                final List<String> hits = new ArrayList<>();
                for (String alt : spec.split(" / ")) {
                    if (cards.contains(key(alt))) {
                        hits.add(alt.trim());
                    }
                }
                if (hits.isEmpty()) {
                    slots.clear();
                    break;
                }
                slots.add(String.join(" / ", hits));
            }
            if (!slots.isEmpty()) {
                keep(byCards, new DeckCombos.Combo("catalogue: " + e.name, e.type, slots));
            }
        }
        outer:
        for (Variant v : variants()) {
            for (int i = 0; i < v.keys.length; i++) {
                if (!cards.contains(v.keys[i]) || (v.commander[i] && !commanders.contains(v.keys[i]))) {
                    continue outer;
                }
            }
            keep(byCards, new DeckCombos.Combo("spellbook " + v.id, v.type, List.of(v.cards)));
        }
        final List<DeckCombos.Combo> out = new ArrayList<>(byCards.values());
        out.sort((a, b) -> a.type() != b.type() ? a.type().compareTo(b.type()) : a.name().compareTo(b.name()));
        return out;
    }

    private static void keep(Map<Set<String>, DeckCombos.Combo> byCards, DeckCombos.Combo c) {
        final Set<String> k = new TreeSet<>();
        c.slots().forEach(n -> k.add(key(n))); // a slot with alternatives is its own key: "a / b" != "a"
        byCards.merge(k, c, (a, b) -> b.type().ordinal() < a.type().ordinal() ? b : a);
    }

    /** The name a card is matched by: the front face, normalized as the AI's lists do. */
    static String key(String name) {
        final int dfc = name.indexOf(" // ");
        return AiCardLists.normalize(dfc < 0 ? name : name.substring(0, dfc));
    }

    // ---- the snapshot ------------------------------------------------------------------------------------------

    private static Path root() {
        return Paths.get(System.getProperty("bench.cwd", "."));
    }

    private static Path cacheDir() {
        final Path runs = Paths.get(System.getProperty("bench.runs", root().resolve("runs").toString()));
        return runs.resolve("deck-combos").resolve("v" + FORMAT + "_" + source().replaceAll("[^A-Za-z0-9.+-]+", "_"));
    }

    /**
     * The knowledge source, from the snapshot's manifest alone: the combos themselves are read by {@link #variants()}
     * only when a deck's list has to be computed, so a run whose decks' lists are all kept holds none of them in memory.
     */
    private static synchronized void describe() {
        if (source != null) {
            return;
        }
        String spellbook = "no Commander Spellbook snapshot";
        final Path dir = root().resolve("data").resolve("spellbook");
        try {
            final String meta = Files.readString(dir.resolve("SNAPSHOT.json"));
            final Path gz = dir.resolve(field(meta, "file"));
            if (Files.isRegularFile(gz)) {
                snapshotFile = gz;
                spellbook = "Commander Spellbook " + field(meta, "version") + " (export " + field(meta, "exportSha256").substring(0, 12) + ")";
            }
        } catch (IOException | RuntimeException e) {
            spellbook = "no Commander Spellbook snapshot (" + e.getClass().getSimpleName() + ")";
        }
        source = "Forge catalogue " + catalogueHash() + " + " + spellbook;
    }

    private static synchronized List<Variant> variants() {
        describe();
        if (variants != null) {
            return variants;
        }
        final List<Variant> out = new ArrayList<>();
        if (snapshotFile != null) {
            final Map<String, String> shared = new HashMap<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(snapshotFile)), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    final String[] f = line.split("\t", -1);
                    if (f.length < 7 || !f[5].isEmpty()) {
                        continue; // a generic requirement: not checkable by name
                    }
                    final String[] uses = f[4].split("\\|");
                    final String[] names = new String[uses.length];
                    final String[] keys = new String[uses.length];
                    final boolean[] cmd = new boolean[uses.length];
                    for (int i = 0; i < uses.length; i++) {
                        final int at = uses[i].lastIndexOf('@');
                        String name = at < 0 ? uses[i] : uses[i].substring(0, at);
                        final int dfc = name.indexOf(" // ");
                        if (dfc >= 0) {
                            name = name.substring(0, dfc);
                        }
                        names[i] = shared.computeIfAbsent(name, n -> n);
                        final String shown = names[i];
                        keys[i] = shared.computeIfAbsent("\u0000" + shown, k -> key(shown));
                        cmd[i] = uses[i].endsWith("*");
                    }
                    out.add(new Variant(f[0], type(f[1]), names, keys, cmd));
                }
            } catch (IOException | RuntimeException e) {
                throw new IllegalStateException("the Commander Spellbook snapshot " + snapshotFile + " can't be read", e);
            }
        }
        variants = out;
        return out;
    }

    /** Lets the snapshot's combos go: the decks' lists are computed and kept (they are read again if a deck is new). */
    static synchronized void release() {
        variants = null;
    }

    private static ComboCatalog.Type type(String kind) {
        return switch (kind) {
            case "win" -> ComboCatalog.Type.WIN;
            case "lock" -> ComboCatalog.Type.LOCK;
            case "mana" -> ComboCatalog.Type.MANA;
            default -> ComboCatalog.Type.RESOURCE;
        };
    }

    /** A string field of the small manifest (no JSON library needed for it). */
    private static String field(String json, String name) {
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("SNAPSHOT.json has no " + name);
        }
        return m.group(1);
    }

    private static String catalogueHash() {
        final StringBuilder sb = new StringBuilder();
        for (ComboCatalog.Entry e : ComboCatalog.assemblyEntries()) {
            sb.append(e.type).append(e.name).append(e.slotSpecs()).append('\n');
        }
        return sha(sb.toString()).substring(0, 8);
    }

    /** Sections, names and counts, in a fixed order: the same deck always has the same hash. */
    static String deckHash(Deck deck) {
        final TreeSet<String> lines = new TreeSet<>();
        for (Map.Entry<DeckSection, CardPool> s : deck) {
            for (Map.Entry<PaperCard, Integer> e : s.getValue()) {
                lines.add(s.getKey() + " " + e.getValue() + " " + e.getKey().getName());
            }
        }
        return sha(String.join("\n", lines)).substring(0, 16);
    }

    private static String sha(String s) {
        try {
            final StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
