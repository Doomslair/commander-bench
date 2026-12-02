package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import forge.deck.Deck;
import forge.deck.DeckImportController;
import forge.deck.DeckSection;
import forge.deck.io.DeckSerializer;
import forge.game.GameType;
import forge.gui.interfaces.ICheckBox;
import forge.gui.interfaces.IComboBox;

/**
 * Pasted plain-text decklists with "// Category" headings (Moxfield/Archidekt style), imported three ways:
 * the bench's importer, the one-step import into Forge's deck folder, and Forge's own in-game Deck Importer.
 */
class DeckImportTest {

    private static String ghave;

    @BeforeAll
    static void boot() throws Exception {
        ForgeRuntime.init();
        ghave = Files.readString(Path.of(System.getProperty("bench.decks", "../decks"), "ghave-saprolings.txt"));
    }

    @Test
    void categoryHeadingsAfterTheCommanderAreMainDeck() {
        DeckImport.Result r = DeckImport.parse(ghave);
        assertEquals(List.of("Ghave, Guru of Spores"), r.commanders, "only the card under // Commander");
        assertEquals(99, r.main.size());
        assertTrue(r.main.contains("Slimefoot, the Stowaway"), "first card after '// Saproling production and Fungi'");
        assertEquals(5, r.main.stream().filter("Forest"::equals).count());
        assertTrue(r.unsupported.isEmpty(), "every card is in Forge: " + r.unsupported);
        assertTrue(r.warnings.isEmpty(), "100 cards, singleton: " + r.warnings);
    }

    @Test
    void oneStepImportWritesAForgeCommanderDeck(@TempDir Path dir) {
        ForgeDeckImport.Outcome o = ForgeDeckImport.importText(ghave, "Ghave test", null, false, dir);
        assertNull(o.refusal);
        assertNotNull(o.written);
        Deck d = DeckSerializer.fromFile(o.written);
        assertEquals("Ghave test", d.getName());
        assertEquals(1, d.get(DeckSection.Commander).countAll());
        assertEquals("Ghave, Guru of Spores", d.get(DeckSection.Commander).toFlatList().get(0).getName());
        assertEquals(99, d.getMain().countAll());
    }

    @Test
    void oneStepImportRefusesUnknownCardsUnlessAllowed(@TempDir Path dir) throws Exception {
        String text = "// Commander\n1 Ghave, Guru of Spores\n\n// Ramp\n1 Sol Ring\n1 Totally Made Up Card\n";
        ForgeDeckImport.Outcome refused = ForgeDeckImport.importText(text, "x", null, false, dir);
        assertNotNull(refused.refusal);
        assertEquals(1, refused.parsed.unsupported.size());
        assertEquals(6, refused.parsed.unsupported.get(0).lineNo());
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count(), "nothing written when refused");
        }
        ForgeDeckImport.Outcome allowed = ForgeDeckImport.importText(text, "x", null, true, dir);
        assertNull(allowed.refusal);
        assertEquals(1, DeckSerializer.fromFile(allowed.written).getMain().countAll());
    }

    @Test
    void forgesInGameImporterKeepsOnlyTheCommanderInTheCommanderSection() {
        // The same controller Forge's Deck Editor > Import dialog uses (patched by patches/forge/0001-*).
        DeckImportController c = new DeckImportController(stub(ICheckBox.class), stub(IComboBox.class), stub(IComboBox.class), false);
        c.setGameFormat(GameType.Commander);
        c.setAllowedSections(List.of(DeckSection.Main, DeckSection.Commander, DeckSection.Sideboard));
        c.parseInput(ghave);
        Deck d = c.accept("in-game");
        assertEquals(1, d.get(DeckSection.Commander).countAll(), "unpatched Forge puts 5 legendary creatures here");
        assertEquals(99, d.getMain().countAll());
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, a) -> {
            Class<?> r = m.getReturnType();
            if (r == boolean.class) {
                return false;
            }
            if (r == int.class) {
                return 0;
            }
            return null;
        });
    }
}
