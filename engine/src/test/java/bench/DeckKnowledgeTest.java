package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import forge.ai.simulation.ComboCatalog;
import forge.ai.simulation.DeckCombos;

/**
 * Deck knowledge (patch 0032, {@link DeckKnowledge}): the combos of each deck, from Forge's catalogue and the local
 * Commander Spellbook snapshot when there is one; and the removal chooser using the opponent's own deck's combos.
 */
class DeckKnowledgeTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    /** Each deck of the tournament: how many combos it can make, by kind. The Ghave deck has its engine among them. */
    @Test
    void combosOfTheTournamentDecks() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("docs/results/tournament-ghave-v2/config.json"), TournamentConfig.class);
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        System.out.println("knowledge: " + DeckKnowledge.source());
        boolean ghave = false;
        for (TournamentRunner.Entrant e : ents) {
            long t0 = System.nanoTime();
            List<DeckCombos.Combo> combos = DeckKnowledge.compute(e.deck);
            Map<ComboCatalog.Type, Integer> kinds = new TreeMap<>();
            combos.forEach(c -> kinds.merge(c.type(), 1, Integer::sum));
            System.out.printf("  %-40s %4d combos %s (%d ms)%n", e.deck.getName(), combos.size(), kinds, (System.nanoTime() - t0) / 1_000_000);
            for (DeckCombos.Combo c : combos) {
                if (c.slots().contains("Ghave, Guru of Spores") && c.slots().contains("Ashnod's Altar")) {
                    ghave = true;
                }
            }
            // the same deck, the same list (and the second time from the cache)
            assertEquals(combos, DeckKnowledge.compute(e.deck));
            assertEquals(combos, DeckKnowledge.forDeck(e.deck));
        }
        assertTrue(ghave, "the Ghave deck's Ghave + Ashnod's Altar combo");
    }

    /**
     * P1 has Ghave (one counter), Ashnod's Altar and Doubling Season out, and Craterhoof Behemoth. With deck knowledge,
     * the removal goes to a piece only when P1's deck is known to make that combo: in a deck without it, the pieces
     * are a 1/1 and two staples, and the Behemoth is the target.
     */
    @Test
    void theOpponentsDeckDecidesWhetherPiecesAreAThreat() throws Exception {
        String state = ComboTargetingFixturesTest.board(ComboTargetingFixturesTest.BIG
                + ";Ghave, Guru of Spores|Counters:P1P1=1;Ashnod's Altar;Doubling Season;Forest;Forest");
        try {
            Fixture.setup = g -> g.AI_DECK_COMBOS = new DeckCombos(Map.of(g.getRegisteredPlayers().get(1).getId(), List.of(
                    new DeckCombos.Combo("test", ComboCatalog.Type.WIN, List.of("Ghave, Guru of Spores", "Ashnod's Altar", "Doubling Season")))), "test");
            String known = target(state);
            Fixture.setup = g -> g.AI_DECK_COMBOS = new DeckCombos(Map.of(), "test: no combos in P1's deck");
            String unknown = target(state);
            System.out.println("  combo in P1's deck: " + known + "; not in it: " + unknown);
            assertTrue(List.of("Ghave, Guru of Spores", "Ashnod's Altar", "Doubling Season").contains(known), known);
            assertEquals(ComboTargetingFixturesTest.BIG, unknown);
        } finally {
            Fixture.setup = g -> {
            };
        }
    }

    private static String target(String state) throws Exception {
        Fixture.Outcome o = Fixture.play(state, 1, 7, false, true);
        List<String> cast = o.lines("cast Beast Within");
        if (cast.isEmpty()) {
            return "";
        }
        String line = cast.get(0);
        int i = line.indexOf("targeting [");
        return i < 0 ? "" : line.substring(i + "targeting [".length()).replaceAll(" \\(\\d+\\)\\]$", "");
    }
}
