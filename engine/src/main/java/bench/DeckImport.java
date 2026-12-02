package bench;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import forge.StaticData;
import forge.card.CardDb;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.PaperCard;

/**
 * Parses a plain-text Commander decklist and resolves every line against Forge's card database.
 *
 * Accepted shapes (one card per line): "1 Sol Ring", "1x Sol Ring", "Sol Ring", "1 Sol Ring (C21) 263",
 * "1 Sol Ring [C21]", "1 Atraxa, Praetors' Voice *CMDR*". Section headers: "Commander", "Deck", "Main",
 * "Sideboard"/"Maybeboard" (ignored, but reported), and Forge .dck headers "[Commander]" / "[Main]".
 *
 * Nothing is dropped silently: every line that is not a card, a header or a comment is reported, and every card
 * Forge has no rules script for is listed in {@link Result#unsupported}.
 */
public final class DeckImport {

    public record Line(int lineNo, int qty, String name, String section) { }

    public record Issue(int lineNo, String text, String reason) { }

    public static final class Result {
        public String name = "Imported deck";
        public final List<String> commanders = new ArrayList<>();
        /** Resolved main-deck cards, expanded to one entry per copy, in list order. */
        public final List<String> main = new ArrayList<>();
        public final List<Issue> unsupported = new ArrayList<>();
        /** Cards Forge supports in rules, but whose script tells the Forge AI it cannot play them well. */
        public final List<String> aiLimited = new ArrayList<>();
        public final List<Issue> ignoredLines = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public String hash;

        public boolean runnable() {
            return !commanders.isEmpty() && unsupported.isEmpty();
        }

        public int cardCount() {
            return commanders.size() + main.size();
        }
    }

    private static final Pattern QTY = Pattern.compile("^(\\d+)\\s*[xX]?\\s+(.+)$");
    private static final Pattern SET_SUFFIX = Pattern.compile("\\s+(\\([A-Za-z0-9]{2,6}\\)|\\[[A-Za-z0-9]{2,6}\\])(\\s+[A-Za-z0-9-]+)?\\s*$");
    private static final Pattern FORGE_PIPE = Pattern.compile("\\|.*$");
    private static final Pattern FLAGS = Pattern.compile("\\s+\\*[A-Za-z]+\\*");

    private DeckImport() { }

    public static Result parse(String text) {
        return parse(text, null);
    }

    /**
     * @param commanderOverride optional commander name(s), separated by "|" or newline; used when the list has no
     *                          commander section
     */
    public static Result parse(String text, String commanderOverride) {
        ForgeRuntime.init();
        Result r = new Result();
        List<Line> lines = new ArrayList<>();
        String section = "main";
        boolean sawCommanderSection = false;
        String[] raw = text.replace("\r", "").split("\n");
        for (int i = 0; i < raw.length; i++) {
            String s = raw[i].trim();
            int lineNo = i + 1;
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) {
                // Moxfield/MTGA "// Commander" style headers are comments with a section name
                String h = s.replaceFirst("^//\\s*", "").trim().toLowerCase(Locale.ROOT);
                if (s.startsWith("//") && isHeader(h) != null) {
                    section = isHeader(h);
                    sawCommanderSection |= section.equals("commander");
                } else if (s.startsWith("//") && !h.isEmpty() && section.equals("commander")) {
                    // Any other "// Heading" (Moxfield/Archidekt categories such as "// Ramp") groups main-deck
                    // cards, so it ends the commander section.
                    section = "main";
                }
                continue;
            }
            String header = isHeader(s.toLowerCase(Locale.ROOT).replaceAll("[\\[\\]:]", "").trim());
            if (header != null) {
                section = header;
                sawCommanderSection |= section.equals("commander");
                continue;
            }
            if (s.toLowerCase(Locale.ROOT).startsWith("name=") || s.toLowerCase(Locale.ROOT).startsWith("name ")) {
                r.name = s.substring(5).trim();
                continue;
            }
            if (s.startsWith("[") && s.endsWith("]")) { // [metadata] and other .dck blocks
                section = "ignored";
                continue;
            }
            int qty = 1;
            String name = s;
            Matcher m = QTY.matcher(s);
            if (m.matches()) {
                qty = Integer.parseInt(m.group(1));
                name = m.group(2);
            }
            boolean cmdrFlag = name.contains("*CMDR*");
            name = FLAGS.matcher(name).replaceAll("");
            name = FORGE_PIPE.matcher(name).replaceAll("");
            name = SET_SUFFIX.matcher(name).replaceAll("").trim();
            if (name.isEmpty()) {
                r.ignoredLines.add(new Issue(lineNo, raw[i], "could not read a card name"));
                continue;
            }
            String sec = cmdrFlag ? "commander" : section;
            if (sec.equals("ignored")) {
                r.ignoredLines.add(new Issue(lineNo, raw[i], "outside a deck section"));
                continue;
            }
            if (sec.equals("sideboard")) {
                r.ignoredLines.add(new Issue(lineNo, raw[i], "sideboard/maybeboard/companion cards are not part of the deck"));
                continue;
            }
            lines.add(new Line(lineNo, qty, name, sec));
        }

        Set<String> overrides = new LinkedHashSet<>();
        if (commanderOverride != null) {
            for (String c : commanderOverride.split("[|\n]")) {
                if (!c.isBlank()) {
                    overrides.add(c.trim());
                }
            }
        }

        CardDb db = StaticData.instance().getCommonCards();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Line l : lines) {
            PaperCard pc = resolve(db, l.name());
            if (pc == null) {
                r.unsupported.add(new Issue(l.lineNo(), l.name(), "no Forge rules script for this card name"));
                continue;
            }
            String canonical = pc.getName();
            boolean isCommander = l.section().equals("commander")
                    || overrides.stream().anyMatch(o -> o.equalsIgnoreCase(canonical) || o.equalsIgnoreCase(l.name()));
            if (isCommander && r.commanders.size() < 2 && !r.commanders.contains(canonical)) {
                r.commanders.add(canonical);
                if (l.qty() > 1) {
                    r.warnings.add("Line " + l.lineNo() + ": commander listed with quantity " + l.qty() + "; using 1.");
                }
            } else {
                for (int k = 0; k < l.qty(); k++) {
                    r.main.add(canonical);
                }
                counts.merge(canonical, l.qty(), Integer::sum);
            }
            if (pc.getRules().getAiHints().getRemAIDecks()) {
                r.aiLimited.add(canonical);
            }
        }
        for (String o : overrides) {
            if (r.commanders.stream().noneMatch(c -> c.equalsIgnoreCase(o))) {
                PaperCard pc = resolve(db, o);
                if (pc == null) {
                    r.unsupported.add(new Issue(0, o, "commander: no Forge rules script for this card name"));
                } else if (r.commanders.size() < 2) {
                    r.commanders.add(pc.getName());
                    r.main.remove(pc.getName());
                }
            }
        }
        if (r.commanders.isEmpty()) {
            r.warnings.add("No commander found. Add a 'Commander' section, mark the card with *CMDR*, or name it in the commander field.");
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > 1 && !isBasicOrAnyNumber(db, e.getKey())) {
                r.warnings.add(e.getKey() + " appears " + e.getValue() + " times (Commander is singleton).");
            }
        }
        int total = r.cardCount() + r.unsupported.size();
        if (total != 100) {
            r.warnings.add("Deck has " + total + " cards (Commander decks have 100).");
        }
        r.aiLimited.sort(String::compareTo);
        r.hash = hash(r);
        if (!sawCommanderSection && overrides.isEmpty() && !r.commanders.isEmpty()) {
            r.warnings.add("Commander taken from *CMDR* marker.");
        }
        return r;
    }

    private static String isHeader(String h) {
        switch (h) {
            case "commander": case "commanders": case "command zone":
                return "commander";
            case "deck": case "main": case "mainboard": case "main deck": case "library":
                return "main";
            case "sideboard": case "maybeboard": case "considering": case "tokens": case "companion":
                return "sideboard";
            default:
                return null;
        }
    }

    private static boolean isBasicOrAnyNumber(CardDb db, String name) {
        PaperCard pc = db.getCard(name);
        if (pc == null) {
            return false;
        }
        if (pc.getRules().getType().isBasicLand()) {
            return true;
        }
        String oracle = pc.getRules().getOracleText();
        return oracle != null && oracle.toLowerCase(Locale.ROOT).contains("any number of cards named");
    }

    static PaperCard resolve(CardDb db, String name) {
        PaperCard pc = db.getCard(name);
        if (pc == null && name.contains("//")) {
            pc = db.getCard(name.substring(0, name.indexOf("//")).trim());
        }
        if (pc == null && name.contains("/") && !name.contains("//")) {
            pc = db.getCard(name.replace("/", " // "));
        }
        if (pc == null) {
            String folded = name.replace('’', '\'').replace("Æ", "Ae").replace("æ", "ae");
            if (!folded.equals(name)) {
                pc = db.getCard(folded);
            }
        }
        return pc;
    }

    public static Deck toForgeDeck(Result r) {
        CardDb db = StaticData.instance().getCommonCards();
        Deck d = new Deck(r.name);
        for (String c : r.commanders) {
            d.getOrCreate(DeckSection.Commander).add(db.getCard(c));
        }
        for (String c : r.main) {
            d.getMain().add(db.getCard(c));
        }
        return d;
    }

    private static String hash(Result r) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> all = new ArrayList<>(r.main);
            Collections.sort(all);
            md.update(String.join("|", r.commanders).getBytes(StandardCharsets.UTF_8));
            md.update("#".getBytes(StandardCharsets.UTF_8));
            md.update(String.join("|", all).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest()).substring(0, 12);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
