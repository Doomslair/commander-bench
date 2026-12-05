package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A part of a spell its controller may decline can't veto the spell (Forge's Game.AI_OPTIONAL_SUBS, patch 0036).
 * Forge's AI asks each sub-effect whether it is worth it, and one "no" stops the whole spell: Tezzeret's Gambit (draw
 * two cards, then proliferate) is never cast while nothing on the board has a counter. P0's turn is played on a board
 * with lands and a Grizzly Bears.
 */
class OptionalSubEffectTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static final String STATE = String.join("\n",
            "turn=3", "activeplayer=p0", "activephase=MAIN1",
            "p0life=40", "p1life=40", "p2life=40", "p3life=40",
            "p0battlefield=Island;Island;Island;Island;Swamp;Swamp;Grizzly Bears",
            "p0hand=Tezzeret's Gambit",
            "p1battlefield=Hill Giant;Forest",
            "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
            "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);

    private static int cast(Fixture.Outcome o) {
        return o.count("P0 cast Tezzeret's Gambit($|[ (])");
    }

    @Test
    void drawTwoIsCastWithNothingToProliferate() throws Exception {
        final Fixture.Outcome stock = Fixture.play(STATE, 1, 7, true, true, false, g -> g.AI_OPTIONAL_SUBS = false);
        assertEquals(0, cast(stock), "the proliferate part vetoes the spell");
        final Fixture.Outcome on = Fixture.play(STATE, 1, 7, true, true, false, g -> g.AI_OPTIONAL_SUBS = true);
        assertEquals(1, cast(on), on.dump());
    }
}
