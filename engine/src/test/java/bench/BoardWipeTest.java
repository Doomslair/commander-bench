package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Board wipes with several opponents (Forge's Game.AI_MULTIPLAYER_WIPES, patch 0034). Forge weighs a wipe against one
 * opponent picked without looking at the board: the one with the lowest life (damage, -1/-1 counters), the highest
 * (-X/-X) or the first in turn order (destroy). Here the opponent with the board to fear, P2, is none of them: P1 has
 * the lowest life and an Elf, P3 the highest and a Bear. P0 has two small creatures, the wipe and the mana; its turn
 * is played.
 */
class BoardWipeTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static final String LANDS = "Plains;Plains;Swamp;Swamp;Swamp;Swamp;Mountain;Mountain;Forest";

    static String board(String hand, String p0creatures, String p2creatures) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=35", "p2life=40", "p3life=45",
                "p0battlefield=" + LANDS + ";" + p0creatures,
                "p0hand=" + hand,
                "p1battlefield=Llanowar Elves;Forest",
                "p2battlefield=" + p2creatures + ";Plains",
                "p3battlefield=Grizzly Bears;Forest",
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    static final String SMALL = "Grizzly Bears;Llanowar Elves";
    static final String BIG = "Serra Angel;Hill Giant;Craw Wurm";

    private static Fixture.Outcome play(String wipe, String p0creatures, String p2creatures, boolean multiplayer) throws Exception {
        final Fixture.Outcome o = Fixture.play(board(wipe, p0creatures, p2creatures), 1, 7, true, true, false,
                g -> g.AI_MULTIPLAYER_WIPES = multiplayer);
        System.out.println("=== " + wipe + (multiplayer ? " (multiplayer wipes)" : " (stock)") + ": cast "
                + cast(o, wipe) + ", P2 creatures " + o.player(2).getCreaturesInPlay().size()
                + ", P0 creatures " + o.player(0).getCreaturesInPlay().size());
        return o;
    }

    private static int cast(Fixture.Outcome o, String card) {
        return o.count("P0 cast " + java.util.regex.Pattern.quote(card) + "($|[ (])");
    }

    /** Each kind of wipe: the stock AI looks at the wrong opponent and holds it; judged against P2, it is cast. */
    @Test
    void wipeIsJudgedAgainstTheOpponentWhoLosesTheMost() throws Exception {
        for (String wipe : new String[] {"Blasphemous Act", "Languish", "Black Sun's Zenith", "Wrath of God", "Toxic Deluge"}) {
            final Fixture.Outcome stock = play(wipe, SMALL, BIG, false);
            assertEquals(0, cast(stock, wipe), wipe + ": the stock AI weighs an opponent with a single small creature");
            final Fixture.Outcome on = play(wipe, SMALL, BIG, true);
            assertEquals(1, cast(on, wipe), wipe + "\n" + on.dump());
            assertEquals(0, on.player(2).getCreaturesInPlay().size(), wipe + ": P2's board is gone");
        }
    }

    /**
     * Toxic Deluge, X paid in life, on the board where the AI holds the big creatures: X=2 kills the three opponents'
     * small creatures and none of the AI's, for 2 life.
     */
    @Test
    void toxicDelugeTakesTheSmallestXThatPays() throws Exception {
        final Fixture.Outcome on = play("Toxic Deluge", BIG, "Grizzly Bears", true);
        assertEquals(1, cast(on, "Toxic Deluge"), on.dump());
        assertEquals(3, on.player(0).getCreaturesInPlay().size(), "the AI's creatures survive");
        assertEquals(38, on.player(0).getLife(), "2 life paid");
        for (int p = 1; p <= 3; p++) {
            assertEquals(0, on.player(p).getCreaturesInPlay().size(), "P" + p + "'s creature is gone");
        }
    }

    /** The AI is the one ahead: no opponent loses more than it would, so the wipe stays in hand. */
    @Test
    void wipeIsHeldWhenTheAiHasTheMostToLose() throws Exception {
        for (String wipe : new String[] {"Blasphemous Act", "Languish", "Black Sun's Zenith", "Wrath of God"}) {
            final Fixture.Outcome on = play(wipe, BIG, "Grizzly Bears", true);
            assertEquals(0, cast(on, wipe), wipe + "\n" + on.dump());
            assertTrue(on.player(0).getCreaturesInPlay().size() >= 3, wipe);
        }
    }
}
