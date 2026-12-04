package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Combo-aware removal targets (Forge's Game.AI_COMBO_TARGETING, patch 0030). P0 holds one removal spell that can hit
 * any permanent; P1 has a large creature and the pieces of a combo. Each board is P0's main phase, one turn played.
 */
class ComboTargetingFixturesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static final String LANDS = "Forest;Forest;Forest;Plains;Swamp;Swamp";
    static final String BIG = "Craterhoof Behemoth";

    static String board(String p1battlefield) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + LANDS,
                "p0hand=Beast Within",
                "p1battlefield=" + p1battlefield,
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    /** What P0's Beast Within destroyed, or nothing. */
    private static String target(String name, String state, boolean combo) throws Exception {
        Fixture.Outcome o = Fixture.play(state, 1, 7, false, combo);
        List<String> cast = o.lines("cast Beast Within");
        System.out.println("=== " + name + (combo ? " (combo targeting)" : "") + ": " + cast);
        if (cast.isEmpty()) {
            return "";
        }
        String line = cast.get(0);
        int i = line.indexOf("targeting [");
        return i < 0 ? "" : line.substring(i + "targeting [".length()).replaceAll(" \\(\\d+\\)\\]$", "");
    }

    @Test
    void assembledComboIsBrokenBeforeTheBiggestCreature() throws Exception {
        // Ghave with one counter: a 1/1, small next to the Behemoth, and still the heart of a working engine
        String state = board(BIG + ";Ghave, Guru of Spores|Counters:P1P1=1;Ashnod's Altar;Doubling Season;Forest;Forest");
        String stock = target("assembled three card combo", state, false);
        String aware = target("assembled three card combo", state, true);
        assertEquals(BIG, stock, "the stock AI aims at the biggest creature");
        assertTrue(List.of("Ghave, Guru of Spores", "Ashnod's Altar", "Doubling Season").contains(aware), aware);
    }

    @Test
    void assembledTwoCardComboFromTheCommanderLists() throws Exception {
        // Exquisite Blood + Sanguine Bond: two cards, both out
        String state = board(BIG + ";Exquisite Blood;Sanguine Bond;Swamp;Swamp");
        String stock = target("two card combo", state, false);
        String aware = target("two card combo", state, true);
        assertEquals(BIG, stock, "the stock AI aims at the biggest creature");
        assertTrue(List.of("Exquisite Blood", "Sanguine Bond").contains(aware), aware);
    }

    @Test
    void lonePieceIsNotPreferred() throws Exception {
        // a piece of many two card combos, alone: the normal choice stands
        String state = board(BIG + ";Ashnod's Altar;Forest;Forest");
        assertEquals(target("lone piece", state, false), target("lone piece", state, true));
    }
}
