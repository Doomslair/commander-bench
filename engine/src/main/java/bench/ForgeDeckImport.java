package bench;

import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.localinstance.properties.ForgeConstants;

/**
 * Imports a pasted plain-text decklist into Forge's own Commander deck folder, so the deck appears in Forge's
 * desktop game (Deck Editor, Constructed/Commander matches) ready to playtest.
 *
 * Nothing is dropped silently: cards Forge does not know are listed by line number and the import is refused unless
 * the caller explicitly allows an incomplete deck.
 */
public final class ForgeDeckImport {
    private ForgeDeckImport() { }

    public static final class Outcome {
        public DeckImport.Result parsed;
        public File written;
        public boolean replaced;
        public String refusal;
    }

    /** Forge's Commander deck folder (the same one the desktop game reads, from Forge's profile settings). */
    public static Path commanderDeckDir() {
        ForgeRuntime.init();
        return Path.of(ForgeConstants.DECK_COMMANDER_DIR);
    }

    public static Outcome importText(String text, String name, String commander, boolean allowIncomplete, Path targetDir) {
        ForgeRuntime.init();
        Outcome o = new Outcome();
        DeckImport.Result r = DeckImport.parse(text, commander);
        o.parsed = r;
        if (name != null && !name.isBlank()) {
            r.name = name.trim();
        } else if ("Imported deck".equals(r.name) && !r.commanders.isEmpty()) {
            r.name = String.join(" + ", r.commanders);
        }
        if (r.commanders.isEmpty()) {
            o.refusal = "No commander found. Put it under a '// Commander' line, mark it with *CMDR*, or pass --commander \"Name\".";
            return o;
        }
        if (!r.unsupported.isEmpty() && !allowIncomplete) {
            o.refusal = r.unsupported.size() + " card(s) are not in Forge (listed above). Fix the names, or pass --allow-missing"
                    + " to import the deck without them.";
            return o;
        }
        Deck d = DeckImport.toForgeDeck(r);
        d.setName(r.name);
        Path dir = targetDir != null ? targetDir : commanderDeckDir();
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            o.refusal = "Cannot create " + dir + ": " + e.getMessage();
            return o;
        }
        File f = dir.resolve(fileName(r.name) + ".dck").toFile();
        o.replaced = f.exists();
        DeckSerializer.writeDeck(d, f);
        o.written = f;
        return o;
    }

    static String fileName(String deckName) {
        String n = deckName.replaceAll("[\\\\/:*?\"<>|]", "").replaceAll("\\s+", " ").trim();
        return n.isEmpty() ? "Imported deck" : n;
    }

    public static void print(Outcome o, PrintStream out) {
        DeckImport.Result r = o.parsed;
        out.println("Deck:       " + r.name);
        out.println("Commander:  " + (r.commanders.isEmpty() ? "(none)" : String.join(" + ", r.commanders)));
        out.println("Cards:      " + r.cardCount() + " resolved" + (r.unsupported.isEmpty() ? ", all supported by Forge" : ""));
        if (!r.unsupported.isEmpty()) {
            out.println("NOT IN FORGE (" + r.unsupported.size() + "):");
            for (DeckImport.Issue i : r.unsupported) {
                out.println("  line " + i.lineNo() + ": " + i.text() + "  (" + i.reason() + ")");
            }
        }
        for (String w : r.warnings) {
            out.println("Warning:    " + w);
        }
        for (DeckImport.Issue i : r.ignoredLines) {
            out.println("Not imported: line " + i.lineNo() + ": " + i.text() + "  (" + i.reason() + ")");
        }
        if (!r.aiLimited.isEmpty()) {
            out.println("Note:       Forge's AI may play these poorly (fine when you play them yourself): "
                    + String.join(", ", r.aiLimited));
        }
        if (o.refusal != null) {
            out.println();
            out.println("NOT IMPORTED: " + o.refusal);
        } else {
            out.println();
            out.println((o.replaced ? "Replaced " : "Saved ") + o.written.getAbsolutePath());
            out.println("Play it in Forge (scripts/forge.sh): Constructed > Format: Commander > Commander Decks > \"" + r.name + "\".");
            out.println("View or edit it: Deck Editor > Commander. Re-import the same name to replace it.");
        }
    }
}
