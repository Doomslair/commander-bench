package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Madness without Monte Carlo (Forge's Game.AI_MADNESS_PLAYS, patch 0040). The madness deck's outlet plays were only
 * made by Monte Carlo's picker, which the bench does not use: Anje Falkenrath ({T}, discard a card: draw a card) waited
 * for the opponent's end step, and the AI hard-cast Alchemist's Greeting for five mana in its main phase. P0 is the
 * Merciless Rage precon (its library is the deck, so the AI knows it is a madness deck), with Anje and six lands; P1 has
 * a Serra Angel, a Grizzly Bears and a Llanowar Elves. Two turns are played.
 */
class MadnessPlaysTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(boolean madness) throws Exception {
        final String state = String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Mountain;Mountain;Mountain;Mountain;Swamp;Swamp;Anje Falkenrath",
                "p0hand=Fiery Temper;Alchemist's Greeting;Hill Giant;Bloodhall Priest",
                "p0library=" + Fixture.preconLibrary("Merciless Rage [C19] [2019]"),
                "p1battlefield=Serra Angel;Grizzly Bears;Llanowar Elves;Forest", "p2battlefield=Hill Giant;Plains",
                "p3battlefield=Island",
                "p1library=" + Fixture.LIBRARY, "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
        final Fixture.Outcome o = Fixture.play(state, 2, 7, true, true, false, g -> g.AI_MADNESS_PLAYS = madness);
        System.out.println("=== Anje" + (madness ? " (madness plays)" : " (stock)") + ": " + madnessCasts(o)
                + " madness casts, Alchemist's Greeting discarded " + o.count("P0 discards Alchemist's Greeting"));
        return o;
    }

    private static int madnessCasts(Fixture.Outcome o) {
        return o.count("P0 discards (Fiery Temper|Alchemist's Greeting|Bloodhall Priest)");
    }

    /** Anje turns the madness cards into cheap spells in the main phase, the Bloodhall Priest (a 4/4) among them. */
    @Test
    void anjeDiscardsMadnessCards() throws Exception {
        final Fixture.Outcome off = play(false);
        assertEquals(0, off.count("P0 discards Alchemist's Greeting"), "the stock AI hard-casts the Greeting");
        assertEquals(1, off.count("P0 cast Alchemist's Greeting"), off.dump());
        final Fixture.Outcome on = play(true);
        assertEquals(1, on.count("P0 discards Alchemist's Greeting"), on.dump());
        assertEquals(1, on.count("P0 cast Alchemist's Greeting"), "cast for its madness cost");
        assertTrue(madnessCasts(on) > madnessCasts(off), on.dump());
        assertEquals(1, on.onBattlefield(0, "Bloodhall Priest"), on.dump());
    }
}
