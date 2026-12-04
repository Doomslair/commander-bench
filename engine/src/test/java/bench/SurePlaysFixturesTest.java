package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Forge's deterministic combo plays without Monte Carlo (Game.AI_SURE_PLAYS, patch 0031). P0's main phase, P0's turn
 * played.
 */
class SurePlaysFixturesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static String board(String p0battlefield) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + p0battlefield,
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(String name, String state, boolean sure) throws Exception {
        Fixture.Outcome o = Fixture.play(state, 1, 7, false, false, sure);
        System.out.println("=== " + name + (sure ? " (sure plays)" : "") + ": pings " + o.count("activated Walking Ballista")
                + ", opponents' life " + o.player(1).getLife() + "/" + o.player(2).getLife() + "/" + o.player(3).getLife()
                + ", lost " + (o.player(1).hasLost() ? 1 : 0) + (o.player(2).hasLost() ? 1 : 0) + (o.player(3).hasLost() ? 1 : 0));
        return o;
    }

    /** Heliod, Sun-Crowned + Walking Ballista: every ping gains a life, which gives the Ballista its counter back. */
    @Test
    void heliodBallistaLoopRunsWithoutMonteCarlo() throws Exception {
        String state = board("Heliod, Sun-Crowned;Walking Ballista|Counters:P1P1=2;Plains;Plains;Plains;Plains");
        Fixture.Outcome stock = play("heliod + ballista", state, false);
        Fixture.Outcome sure = play("heliod + ballista", state, true);
        int stockLoss = 120 - stock.player(1).getLife() - stock.player(2).getLife() - stock.player(3).getLife();
        int sureLoss = 120 - sure.player(1).getLife() - sure.player(2).getLife() - sure.player(3).getLife();
        assertTrue(sureLoss > stockLoss + 20, "the loop deals far more than the stock AI: " + stockLoss + " -> " + sureLoss);
        assertTrue(sure.player(1).hasLost() || sure.player(2).hasLost() || sure.player(3).hasLost(), "an opponent is killed");
    }
}
