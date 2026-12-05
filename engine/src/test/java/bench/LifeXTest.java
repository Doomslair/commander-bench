package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * X paid in life (Forge's Game.AI_LIFE_X, patch 0037). Forge takes the most X it can pay, which for a life cost is the
 * AI's whole life total, then refuses the spell because paying it would leave less than the life it keeps: Fire
 * Covenant (pay X life, X damage divided among creatures) is never cast. P0's main phase with the mana; P1 has a Serra
 * Angel (4/4) and a Grizzly Bears (2/2). P0's turn is played.
 */
class LifeXTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static String board(int life) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=" + life, "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Swamp;Swamp;Mountain;Mountain;Forest",
                "p0hand=Fire Covenant",
                "p1battlefield=Serra Angel;Grizzly Bears;Plains",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(int life, boolean lifeX) throws Exception {
        final Fixture.Outcome o = Fixture.play(board(life), 1, 7, true, true, false, g -> g.AI_LIFE_X = lifeX);
        System.out.println("=== Fire Covenant at " + life + " life" + (lifeX ? " (life X)" : " (stock)") + ": cast "
                + cast(o) + ", P0 life " + o.player(0).getLife() + ", P1 creatures " + o.player(1).getCreaturesInPlay().size());
        return o;
    }

    private static int cast(Fixture.Outcome o) {
        return o.count("P0 cast Fire Covenant($|[ (])");
    }

    /** Both creatures die for 6 life, what they need, not the most the AI could pay. */
    @Test
    void fireCovenantPaysWhatItsTargetsNeed() throws Exception {
        assertEquals(0, cast(play(40, false)), "the stock AI asks for its whole life and refuses");
        final Fixture.Outcome on = play(40, true);
        assertEquals(1, cast(on), on.dump());
        assertEquals(0, on.player(1).getCreaturesInPlay().size(), "the Angel and the Bears are dead");
        assertEquals(34, on.player(0).getLife(), "6 life paid: 4 for the Angel, 2 for the Bears");
    }

    /** At low life the AI pays no more than half of it: 3 of 7 life is not enough for the Angel, so only the Bears dies. */
    @Test
    void lowLifeLimitsX() throws Exception {
        final Fixture.Outcome on = play(7, true);
        assertEquals(1, cast(on), on.dump());
        assertEquals(5, on.player(0).getLife(), "2 life paid, for the Bears");
        assertEquals(1, on.onBattlefield(1, "Serra Angel"), "the Angel would have needed 4 of 7 life");
    }
}
