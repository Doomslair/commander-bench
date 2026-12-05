package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Creatures whose mandatory enters trigger can't cost anything (Forge's Game.AI_HARMLESS_ETB, patch 0038). Forge holds
 * a creature in hand when its logic would say no to the creature's enters trigger, unless the AI's life is in danger,
 * even when the trigger allows zero targets or has only the AI's own creatures to help. P0's main phase with the mana
 * and a Grizzly Bears; P1 has a Hill Giant. P0's turn is played.
 */
class HarmlessEtbTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static String board(String hand) {
        return board(hand, "Grizzly Bears", "Hill Giant");
    }

    static String board(String hand, String own, String theirs) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + CardProbeTest.LANDS + ";" + own,
                "p0hand=" + hand,
                "p1battlefield=" + theirs + ";Forest",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(String card, boolean harmless) throws Exception {
        final Fixture.Outcome o = Fixture.play(board(card), 1, 7, true, true, false, g -> g.AI_HARMLESS_ETB = harmless);
        System.out.println("=== " + card + (harmless ? " (harmless ETB)" : " (stock)") + ": cast " + cast(o, card)
                + ", P0 creatures " + o.player(0).getCreaturesInPlay().size() + ", P1 Hill Giant " + o.onBattlefield(1, "Hill Giant"));
        return o;
    }

    private static int cast(Fixture.Outcome o, String card) {
        return o.count("P0 cast " + java.util.regex.Pattern.quote(card) + "($|[ (])");
    }

    /**
     * Zero targets allowed (Deepglow Skate: double the counters on any number of permanents; Hazel's Brewmaster: exile up
     * to one card from a graveyard, then a Food) and a helpful effect on the AI's own creature (Gatta and Luzzu).
     */
    @Test
    void creatureIsCastWhenItsTriggerCantHurt() throws Exception {
        for (String card : new String[] {"Deepglow Skate", "Hazel's Brewmaster", "Gatta and Luzzu"}) {
            assertEquals(0, cast(play(card, false), card), card + ": the stock AI holds it");
            final Fixture.Outcome on = play(card, true);
            assertEquals(1, cast(on, card), card + "\n" + on.dump());
            assertEquals(1, on.onBattlefield(0, "Grizzly Bears"), card + ": the Bears is untouched");
            assertEquals(1, on.onBattlefield(1, "Hill Giant"), card + ": no opponent's creature is helped or hurt");
        }
    }

    /** With counters on both sides, Deepglow Skate doubles only the AI's: the opponent's stay as they are. */
    @Test
    void zeroTargetsAllowedMeansOnlyTheAisOwnAreChosen() throws Exception {
        final String state = board("Deepglow Skate", "Grizzly Bears|Counters:P1P1=2", "Hill Giant|Counters:P1P1=3");
        final Fixture.Outcome on = Fixture.play(state, 1, 7, true, true, false, g -> g.AI_HARMLESS_ETB = true);
        assertEquals(1, cast(on, "Deepglow Skate"), on.dump());
        final forge.game.card.Card giant = on.player(1).getCreaturesInPlay().get(0);
        assertEquals(3, giant.getCounters(forge.game.card.CounterEnumType.P1P1), "the opponent's counters are not doubled\n" + on.dump());
    }

    /** A trigger that hurts the AI's own creature (three -1/-1 counters) is still a reason to wait. */
    @Test
    void aCurseOnTheAisOwnCreatureStillHoldsIt() throws Exception {
        final Fixture.Outcome on = play("Channeler Initiate", true);
        assertEquals(0, cast(on, "Channeler Initiate"), on.dump());
    }
}
