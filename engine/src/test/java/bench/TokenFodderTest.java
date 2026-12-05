package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Sacrifice costs paid with tokens (Forge's Game.AI_TOKEN_FODDER, patch 0035). Forge pays a sacrifice cost only with a
 * card its script prefers (AIPreference:SacCost) or marks as fodder (SacMe); its generic preference is off in its
 * profiles. So a card whose script names no preference is never used, even with spare tokens on the board. Each board
 * is P0's main phase with nine lands, two Saproling tokens and a Grizzly Bears; P1 has a Serra Angel. P0's turn is
 * played.
 */
class TokenFodderTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static final String LANDS = "Swamp;Swamp;Swamp;Swamp;Forest;Forest;Forest;Mountain;Mountain";
    static final String TOKENS = "T:g_1_1_saproling;T:g_1_1_saproling";

    static String board(String hand, String battlefield) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + LANDS + ";Grizzly Bears" + (battlefield.isEmpty() ? "" : ";" + battlefield),
                "p0hand=" + hand,
                "p1battlefield=Serra Angel;Plains",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(String what, String state, boolean fodder) throws Exception {
        final Fixture.Outcome o = Fixture.play(state, 1, 7, true, true, false, g -> g.AI_TOKEN_FODDER = fodder);
        System.out.println("=== " + what + (fodder ? " (token fodder)" : " (stock)") + ": cast/activated "
                + o.count("P0 (cast|activated) " + java.util.regex.Pattern.quote(what) + "($|[ (])")
                + ", Saprolings " + o.onBattlefield(0, "Saproling Token") + ", Bears " + o.onBattlefield(0, "Grizzly Bears")
                + ", Serra Angel " + o.onBattlefield(1, "Serra Angel") + ", P0 hand " + o.player(0).getCardsIn(forge.game.zone.ZoneType.Hand).size());
        return o;
    }

    private static int used(Fixture.Outcome o, String card) {
        return o.count("P0 (cast|activated) " + java.util.regex.Pattern.quote(card) + "($|[ (])");
    }

    /** A spell with a sacrifice as additional cost: a Saproling pays for it, the Grizzly Bears stays. */
    @Test
    void deadlyDisputeIsPaidWithAToken() throws Exception {
        final String state = board("Deadly Dispute", TOKENS);
        assertEquals(0, used(play("Deadly Dispute", state, false), "Deadly Dispute"), "the stock AI never pays the sacrifice");
        final Fixture.Outcome on = play("Deadly Dispute", state, true);
        assertEquals(1, used(on, "Deadly Dispute"), on.dump());
        assertEquals(1, on.onBattlefield(0, "Saproling Token"), "one Saproling was the fodder");
        assertEquals(1, on.onBattlefield(0, "Grizzly Bears"), "the Bears is not fodder");
    }

    /** An activated ability: a Saproling for the opponent's Serra Angel. */
    @Test
    void strongholdAssassinTradesATokenForACreature() throws Exception {
        final String state = board("", "Stronghold Assassin;" + TOKENS);
        assertEquals(0, used(play("Stronghold Assassin", state, false), "Stronghold Assassin"));
        final Fixture.Outcome on = play("Stronghold Assassin", state, true);
        assertEquals(1, used(on, "Stronghold Assassin"), on.dump());
        assertEquals(0, on.onBattlefield(1, "Serra Angel"), "the Angel is destroyed");
        assertEquals(1, on.onBattlefield(0, "Grizzly Bears"), "the Bears is not fodder");
    }

    /** Without tokens nothing changes: a card the deck paid for is not fodder. */
    @Test
    void aNontokenCreatureIsNotFodder() throws Exception {
        for (String[] b : new String[][] {{"Deadly Dispute", "Deadly Dispute", ""}, {"Stronghold Assassin", "", "Stronghold Assassin"}}) {
            final Fixture.Outcome on = play(b[0], board(b[1], b[2]), true);
            assertEquals(0, used(on, b[0]), b[0] + "\n" + on.dump());
            assertEquals(1, on.onBattlefield(0, "Grizzly Bears"));
        }
    }

    /** A repeatable outlet: not every token is thrown away (observed, for the record). */
    @Test
    void repeatableOutletsKeepTheBoard() throws Exception {
        for (String outlet : new String[] {"Carnage Altar", "Goblin Bombardment"}) {
            final Fixture.Outcome on = play(outlet, board("", outlet + ";" + TOKENS), true);
            assertTrue(on.onBattlefield(0, "Grizzly Bears") == 1, outlet + ": the Bears is not fodder");
        }
    }
}
