package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.BeforeAll;

/**
 * Free triggers that only help the AI (Forge's Game.AI_FREE_TRIGGERS, patch 0041). Forge's AI holds a creature whose
 * enters trigger its logic turns down. These four were held whatever the board: Radiant Solar (venture: the venture
 * logic reads a trigger's zero cost as a mana cost and waits for the opponent's end step), Threefold Thunderhulk (Gnome
 * tokens equal to its power, read as 0 before it enters), Tower Winder (search for a Command Tower that is not in the
 * library) and Cyberdrive Awakener (animates noncreature artifacts the AI does not have). P0's main phase with nine
 * lands; one turn is played.
 */
class FreeTriggersTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(String card, boolean free) throws Exception {
        final String state = String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Plains;Plains;Plains;Plains;Plains;Plains;Wastes;Forest;Island",
                "p0hand=" + card,
                "p1battlefield=Serra Angel;Grizzly Bears;Llanowar Elves;Forest", "p2battlefield=Hill Giant;Plains",
                "p3battlefield=Island",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
        return Fixture.play(state, 1, 7, true, true, false, g -> g.AI_FREE_TRIGGERS = free);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Radiant Solar", "Threefold Thunderhulk", "Tower Winder", "Cyberdrive Awakener"})
    void castDespiteATriggerWithNothingToDo(String card) throws Exception {
        final Fixture.Outcome off = play(card, false);
        final Fixture.Outcome on = play(card, true);
        System.out.println("=== " + card + ": stock " + off.onBattlefield(0, card) + ", free triggers " + on.onBattlefield(0, card));
        assertEquals(0, off.onBattlefield(0, card), "the stock AI holds it");
        assertEquals(1, on.onBattlefield(0, card), on.dump());
    }
}
