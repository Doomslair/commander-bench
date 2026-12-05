package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import forge.game.zone.ZoneType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Shared draws (Forge's Game.AI_SHARED_DRAW, patch 0042). Forge's draw logic never gives an opponent a card, so "you and
 * target opponent each draw" was never used: Loran of the Third Path's tap ability (one card each, worth it with three
 * opponents) and Sphinx of Enlightenment (the opponent draws one, the AI two: the creature was held). P0's main phase
 * with nine lands; Loran plays four turns (the draw logic waits for the end step before the AI's turn), Sphinx one.
 */
class SharedDrawTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(String battlefield, String hand, int turns, boolean shared) throws Exception {
        final String state = String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Island;Island;Island;Island;Island;Wastes;Wastes;Wastes;Wastes" + battlefield,
                "p0hand=" + hand,
                "p1battlefield=Serra Angel;Forest", "p2battlefield=Hill Giant;Plains", "p3battlefield=Island",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
        return Fixture.play(state, turns, 7, true, true, false, g -> g.AI_SHARED_DRAW = shared);
    }

    private static int opponentDraws(Fixture.Outcome o) {
        int n = 0;
        for (int seat = 1; seat < 4; seat++) {
            n += 20 - o.player(seat).getCardsIn(ZoneType.Library).size();
        }
        return n;
    }

    @Test
    void loranDrawsForBothSides() throws Exception {
        final Fixture.Outcome off = play(";Loran of the Third Path", "", 4, false);
        final Fixture.Outcome on = play(";Loran of the Third Path", "", 4, true);
        System.out.println("=== Loran: opponent cards drawn stock " + opponentDraws(off) + ", shared draws " + opponentDraws(on)
                + "; activations " + off.count("Loran.*draw") + " / " + on.count("Loran.*draw"));
        assertEquals(3, opponentDraws(off), "the stock AI never activates it: only the opponents' own draw steps");
        assertEquals(4, opponentDraws(on), on.dump());
        assertEquals(off.player(0).getCardsIn(ZoneType.Library).size() - 1, on.player(0).getCardsIn(ZoneType.Library).size());
    }

    @Test
    void sphinxOfEnlightenmentIsCast() throws Exception {
        final Fixture.Outcome off = play("", "Sphinx of Enlightenment", 1, false);
        final Fixture.Outcome on = play("", "Sphinx of Enlightenment", 1, true);
        System.out.println("=== Sphinx: stock " + off.onBattlefield(0, "Sphinx of Enlightenment") + ", shared draws "
                + on.onBattlefield(0, "Sphinx of Enlightenment"));
        assertEquals(0, off.onBattlefield(0, "Sphinx of Enlightenment"), "the stock AI holds it");
        assertEquals(1, on.onBattlefield(0, "Sphinx of Enlightenment"), on.dump());
        assertEquals(0, opponentDraws(off));
        assertEquals(1, opponentDraws(on), "its enters trigger gives one opponent a card");
    }
}
