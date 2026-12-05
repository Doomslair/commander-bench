package bench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A prepared situation from bench/scenarios: the first line is "turns=N", the rest a fixture state. Placeholders:
 * {@code $LIB} the probe library, {@code $WASTES} twenty Wastes, and {@code $DECK:name} the main deck of
 * decks/custom/name.txt (without its commander), for a library whose deck plan is the real one (madness, combos).
 */
record Scenario(int turns, String state) {

    private static final Pattern DECK = Pattern.compile("\\$DECK:([a-z0-9-]+)");

    static Scenario load(String dir, String name) throws IOException {
        final Path root = Path.of(System.getProperty("bench.root", ".."));
        return parse(Files.readAllLines(root.resolve("bench/scenarios").resolve(dir).resolve(name + ".txt")), root);
    }

    static Scenario parse(List<String> lines, Path root) throws IOException {
        final int turns = Integer.parseInt(lines.get(0).replace("turns=", "").trim());
        String state = String.join("\n", lines.subList(1, lines.size()))
                .replace("$LIB", CardProbeTest.LIBRARY).replace("$WASTES", Fixture.LIBRARY);
        final Matcher m = DECK.matcher(state);
        final StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(mainDeck(root.resolve("decks/custom/" + m.group(1) + ".txt"))));
        }
        m.appendTail(sb);
        return new Scenario(turns, sb.toString());
    }

    /** The cards under "// Main", one entry per copy, separated by ";". */
    static String mainDeck(Path deck) throws IOException {
        final List<String> cards = new ArrayList<>();
        boolean main = false;
        for (String l : Files.readAllLines(deck)) {
            l = l.strip();
            if (l.startsWith("//")) {
                main = l.equalsIgnoreCase("// Main");
                continue;
            }
            final int sp = l.indexOf(' ');
            if (!main || sp < 0) {
                continue;
            }
            final int n = Integer.parseInt(l.substring(0, sp));
            final String name = l.substring(sp + 1).split(" // ")[0]; // the front face: what the state parser knows
            for (int i = 0; i < n; i++) {
                cards.add(name);
            }
        }
        return String.join(";", cards);
    }
}
