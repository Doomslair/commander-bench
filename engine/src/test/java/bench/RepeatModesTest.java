package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Modal spells that may choose the same mode more than once (Forge's Game.AI_REPEAT_MODES, patch 0039). Forge's AI
 * never repeats a mode: a "choose three" spell is cast only when three different modes are each worth it on their own.
 * P0's main phase with the mana and a Grizzly Bears; P1 has a Hill Giant and, on one board, a Sol Ring. P0's turn is
 * played.
 */
class RepeatModesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static String board(String hand, String p1) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + CardProbeTest.LANDS + ";Grizzly Bears",
                "p0hand=" + hand,
                "p1battlefield=" + p1 + ";Forest",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(String card, String p1, boolean repeat) throws Exception {
        final Fixture.Outcome o = Fixture.play(board(card, p1), 1, 7, true, true, false, g -> { g.AI_REPEAT_MODES = repeat; g.AI_OPEN_DEFENDER = false; }); // no attack on the open P2: only the spell's damage is measured
        System.out.println("=== " + card + " vs " + p1 + (repeat ? " (repeat modes)" : " (stock)") + ": cast " + cast(o, card)
                + ", life P0..P3 " + o.player(0).getLife() + "/" + o.player(1).getLife() + "/" + o.player(2).getLife() + "/" + o.player(3).getLife()
                + ", Sol Ring " + o.onBattlefield(1, "Sol Ring") + ", Knights " + o.onBattlefield(0, "Knight Token")
                + ", P0 creatures " + o.player(0).getCreaturesInPlay().size());
        return o;
    }

    private static int cast(Fixture.Outcome o, String card) {
        return o.count("P0 cast " + java.util.regex.Pattern.quote(card) + "($|[ (])");
    }

    /** With an artifact to destroy: the Sol Ring, then 2 damage to each opponent twice. */
    @Test
    void fieryConfluenceRepeatsTheDamageToOpponents() throws Exception {
        assertEquals(0, cast(play("Fiery Confluence", "Hill Giant;Sol Ring", false), "Fiery Confluence"), "the stock AI holds it");
        final Fixture.Outcome on = play("Fiery Confluence", "Hill Giant;Sol Ring", true);
        assertEquals(1, cast(on, "Fiery Confluence"), on.dump());
        assertEquals(0, on.onBattlefield(1, "Sol Ring"), "the Sol Ring is destroyed");
        for (int p = 1; p <= 3; p++) {
            assertEquals(36, on.player(p).getLife(), "P" + p + " is dealt 2 damage twice");
        }
        assertEquals(1, on.onBattlefield(0, "Grizzly Bears"), "the 1-damage mode is not chosen: the Bears lives");
    }

    /** Righteous Confluence: nothing to exile; Knight tokens rather than a third life gain. */
    @Test
    void righteousConfluenceMakesKnights() throws Exception {
        assertEquals(0, cast(play("Righteous Confluence", "Hill Giant", false), "Righteous Confluence"), "the stock AI holds it");
        final Fixture.Outcome on = play("Righteous Confluence", "Hill Giant", true);
        assertEquals(1, cast(on, "Righteous Confluence"), on.dump());
        assertEquals(true, on.onBattlefield(0, "Knight Token") >= 2, "at least two Knights\n" + on.dump());
    }
}
