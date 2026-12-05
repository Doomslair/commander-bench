package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.ai.simulation.DeckCombos;
import forge.game.Game;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Combo pieces from the deck's own combo knowledge (patch 0051, Game.AI_COMBO_PIECES). The situations are in
 * bench/scenarios/combo/, each with P0's library the real custom deck and P0's deck knowledge (Game.AI_DECK_COMBOS) built
 * from that decklist, as a tournament builds it.
 */
class ComboPiecesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static Fixture.Outcome play(String scenario, String deck, Consumer<Game> settings) throws Exception {
        final Scenario sc = Scenario.load("combo", scenario);
        final var r = DeckImport.parse(Files.readString(Path.of(System.getProperty("bench.root", ".."), "decks/custom", deck + ".txt")));
        final var d = DeckImport.toForgeDeck(r);
        DeckKnowledge.prepare(List.of(d));
        final List<DeckCombos.Combo> combos = DeckKnowledge.forDeck(d);
        return Fixture.play(sc.state(), sc.turns(), 7, true, true, false, g -> {
            g.AI_DECK_COMBOS = new DeckCombos(Map.of(g.getRegisteredPlayers().get(0).getId(), combos), "test: " + deck);
            settings.accept(g);
        });
    }

    private static boolean has(Fixture.Outcome o, String name) {
        for (var z : new forge.game.zone.ZoneType[] {forge.game.zone.ZoneType.Hand, forge.game.zone.ZoneType.Battlefield}) {
            for (var c : o.player(0).getCardsIn(z)) {
                if (c.getName().equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int opposingCreatures(Fixture.Outcome o) {
        int n = 0;
        for (int i = 1; i < 4; i++) {
            n += o.player(i).getCreaturesInPlay().size();
        }
        return n;
    }

    // ---- tutors fetch the missing piece of a combo of the deck (AI_COMBO_PIECES) ----

    @Test
    void fabricateFetchesTheCollarForTheSharpshooter() throws Exception {
        final Fixture.Outcome off = play("tutor-sharpshooter-collar", "tazri-sniper-division", g -> g.AI_COMBO_PIECES = false);
        final Fixture.Outcome on = play("tutor-sharpshooter-collar", "tazri-sniper-division", g -> g.AI_COMBO_PIECES = true);
        System.out.println("=== Tazri's deck, Goblin Sharpshooter in play, Fabricate: Basilisk Collar fetched stock " + has(off, "Basilisk Collar")
                + ", combo pieces " + has(on, "Basilisk Collar"));
        assertTrue(!has(off, "Basilisk Collar"), "stock: another artifact\n" + off.dump());
        assertTrue(has(on, "Basilisk Collar"), on.dump());
        assertEquals(1, on.onBattlefield(0, "Basilisk Collar"), "the last piece is cast once it can be paid for\n" + on.dump());
        final Fixture.Outcome none = play("x-tutor-no-piece-in-play", "tazri-sniper-division", g -> { });
        assertTrue(!has(none, "Basilisk Collar"), "no Sharpshooter: the Collar completes nothing\n" + none.dump());
    }

    // ---- damage at any opponent's creatures (AI_DAMAGE_ANY_OPPONENT) ----

    @Test
    void sharpshooterWithCollarClearsEveryOpponentsCreatures() throws Exception {
        final Fixture.Outcome off = play("sharpshooter-collar-engine", "tazri-sniper-division", g -> g.AI_DAMAGE_ANY_OPPONENT = false);
        final Fixture.Outcome on = play("sharpshooter-collar-engine", "tazri-sniper-division", g -> g.AI_DAMAGE_ANY_OPPONENT = true);
        System.out.println("=== Goblin Sharpshooter with Basilisk Collar: opposing creatures left stock " + opposingCreatures(off)
                + ", any opponent " + opposingCreatures(on));
        assertEquals(3, opposingCreatures(off), "stock: only P1, the first opponent with the least life, is looked at\n" + off.dump());
        assertEquals(0, opposingCreatures(on), on.dump());
    }
}
