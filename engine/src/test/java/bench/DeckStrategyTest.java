package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.game.card.Card;
import forge.game.zone.ZoneType;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Strategy-level checks from the custom decks: does the AI use what the deck is built around, measured by what it does
 * and what comes of it. One turn from P0's first main phase; the opponents are idle, and P1 has a Hill Giant while P2 and
 * P3 have no creatures. The situations are in bench/scenarios/strategy/.
 * <p>
 * Attacking an open opponent is patch 0047 (Game.AI_OPEN_DEFENDER): Forge aims every attacker at the one opponent it
 * prefers, and when that opponent's blockers made the attack bad it attacked no one, though other opponents were open.
 * That left Case of the Gateway Express ("three or more creatures attacked this turn") unsolved. The rest already worked
 * and are kept as regression checks.
 */
class DeckStrategyTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static String state(int life, String battlefield, String hand, String p1, String p2, String p3) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=" + life, "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + battlefield, "p0hand=" + hand, "p0library=" + CardProbeTest.LIBRARY,
                "p1battlefield=" + p1, "p2battlefield=" + p2, "p3battlefield=" + p3,
                "p1library=" + Fixture.LIBRARY, "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static String state(String battlefield, String hand) {
        return state(40, battlefield, hand, "Hill Giant;Forest", "Plains", "Island");
    }

    private static Fixture.Outcome play(String state, boolean openDefender) throws Exception {
        return Fixture.play(state, 1, 7, true, true, false, g -> g.AI_OPEN_DEFENDER = openDefender);
    }

    private static int casts(Fixture.Outcome o, String name) {
        return o.count("P0 cast " + Pattern.quote(name) + "($| )");
    }

    private static int triggers(Fixture.Outcome o, String name) {
        return o.count("P0 triggered " + Pattern.quote(name) + "$");
    }

    private static boolean solved(Fixture.Outcome o, String caseName) {
        for (Card c : o.player(0).getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals(caseName)) {
                return c.isSolved();
            }
        }
        // a solved Case with a sacrifice ability may already have been used
        return o.count("P0 activated " + Pattern.quote(caseName)) > 0;
    }

    private static int attackers(Fixture.Outcome o) {
        return o.log().stream().filter(l -> l.contains("P0 assigned")).mapToInt(l -> l.split("\\(\\d+\\)").length - 1).sum();
    }

    // ---- Acererak: recast it while cost reductions make each venture cheap ----

    @Test
    void acererakIsRecastWhileReductionsMakeItCheap() throws Exception {
        final Fixture.Outcome reduced = play(state("Jet Medallion;Heartless Summoning;Swamp;Swamp;Swamp;Swamp", "Acererak the Archlich"), true);
        final Fixture.Outcome full = play(state("Swamp;Swamp;Swamp;Swamp;Swamp;Swamp", "Acererak the Archlich"), true);
        System.out.println("=== Acererak casts: with Jet Medallion and Heartless Summoning " + casts(reduced, "Acererak the Archlich")
                + ", at full cost " + casts(full, "Acererak the Archlich"));
        // {2}{B} less 3: one Swamp per venture, and the dungeon's Treasure pays for one more
        assertTrue(casts(reduced, "Acererak the Archlich") >= 4, reduced.dump());
        assertEquals(2, casts(full, "Acererak the Archlich"), full.dump());
    }

    // ---- Kadena: the first face-down spell each turn is free and draws a card ----

    @Test
    void kadenaCastsAFreeFaceDownCreature() throws Exception {
        final Fixture.Outcome o = play(state("Kadena, Slinking Sorcerer;Island;Forest", "Willbender;Kheru Spellsnatcher;Nantuko Vigilante"), true);
        // the free one, and since patch 0048 a second for {3} rather than turning Nantuko Vigilante up with nothing to
        // destroy (ContextValueTest); Kadena draws for each
        assertTrue(o.count("P0 cast Morph") >= 1, o.dump());
        assertEquals(o.count("P0 cast Morph"), triggers(o, "Kadena, Slinking Sorcerer"), "drew a card each\n" + o.dump());
    }

    // ---- Felix Five-Boots: evasive creatures with combat-damage triggers attack, and each trigger fires twice ----

    @Test
    void felixDoublesTheTriggersOfEvasiveAttackers() throws Exception {
        final String board = "Looter il-Kor;Thief of Sanity;Hill Giant;Island;Island;Swamp;Swamp;Forest";
        final Fixture.Outcome with = play(state("Felix Five-Boots;" + board, "Grizzly Bears"), true);
        final Fixture.Outcome without = play(state(board, "Grizzly Bears"), true);
        assertEquals(2, triggers(with, "Looter il-Kor"), with.dump());
        assertEquals(2, triggers(with, "Thief of Sanity"), with.dump());
        assertEquals(1, triggers(without, "Looter il-Kor"), without.dump());
    }

    // ---- Cases: cheap actions that solve them ----

    @Test
    void gatewayExpressIsSolvedByAttackingTheOpenOpponent() throws Exception {
        final String s = state("Case of the Gateway Express;Grizzly Bears;Grizzly Bears;Llanowar Elves;Plains;Plains;Forest", "Hill Giant");
        final Fixture.Outcome off = play(s, false), on = play(s, true);
        System.out.println("=== Case of the Gateway Express: attackers stock " + attackers(off) + ", open defender " + attackers(on)
                + "; solved " + solved(off, "Case of the Gateway Express") + " / " + solved(on, "Case of the Gateway Express"));
        assertEquals(0, attackers(off), "stock: everything was aimed at P1's Hill Giant, so nothing attacked");
        assertEquals(3, attackers(on), on.dump());
        assertTrue(solved(on, "Case of the Gateway Express"), on.dump());
    }

    @Test
    void burningMasksIsSolvedAndUsed() throws Exception {
        final Fixture.Outcome on = play(state("Case of the Burning Masks;Grizzly Bears;Grizzly Bears;Llanowar Elves;Mountain;Forest", "Shock"), true);
        assertTrue(solved(on, "Case of the Burning Masks"), on.dump());
    }

    @Test
    void crimsonPulseIsSolvedByEmptyingTheHand() throws Exception {
        final Fixture.Outcome o = play(state("Case of the Crimson Pulse;Mountain;Mountain;Mountain;Mountain", "Hill Giant;Mountain"), true);
        assertTrue(solved(o, "Case of the Crimson Pulse"), o.dump());
    }

    // ---- attacking an open opponent: negative cases ----

    @Test
    void noAttackWhenEveryOpponentHasBlockers() throws Exception {
        final Fixture.Outcome on = play(state(40, "Grizzly Bears;Grizzly Bears;Llanowar Elves;Plains;Plains;Forest", "Hill Giant",
                "Hill Giant;Forest", "Hill Giant;Plains", "Hill Giant;Island"), true);
        assertEquals(0, attackers(on), on.dump());
    }

    @Test
    void blockersAreKeptWhenTheCrackBackWouldKill() throws Exception {
        // P0 at 5 life, P1 has three Hill Giants: attacking P2 with everything would lose the game next turn
        final Fixture.Outcome on = play(state(5, "Grizzly Bears;Grizzly Bears;Llanowar Elves;Plains;Plains;Forest", "Hill Giant",
                "Hill Giant;Hill Giant;Hill Giant;Forest", "Plains", "Island"), true);
        assertTrue(attackers(on) <= 1, on.dump());
    }
}
