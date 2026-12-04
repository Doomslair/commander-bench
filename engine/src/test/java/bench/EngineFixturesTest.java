package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The Ghave fixture family (Ghave, Guru of Spores; Ashnod's Altar; Doubling Season; Mirkwood Bats as the outlet): what
 * Forge's AI does with each board, with and without {@link ResourceEngine}. Each board is P0's main phase with five
 * lands; P0's turn and P1's are played.
 */
class EngineFixturesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static String board(String p0battlefield, String... extra) {
        StringBuilder sb = new StringBuilder(String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + p0battlefield,
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY));
        for (String e : extra) {
            sb.append('\n').append(e);
        }
        return sb.toString();
    }

    static final String LANDS = "Forest;Forest;Forest;Plains;Swamp";
    static final String GHAVE = "Ghave, Guru of Spores|Counters:P1P1=5|IsCommander";

    private static Fixture.Outcome play(String name, String state, boolean engines) throws Exception {
        Fixture.Outcome o = Fixture.play(state, 2, 7, engines);
        System.out.println("=== " + name + (engines ? " (engines on)" : ""));
        if (o.player(0).getController() instanceof SeatedAiController sc && sc.engine() != null) {
            sc.engine().notes.stream().filter(n -> !n.startsWith("measured")).forEach(n -> System.out.println("  [engine] " + n));
        }
        System.out.println("  activations " + o.count("activated") + ", altar " + o.count("Mana: Ashnod's Altar")
                + ", P0 creatures " + o.player(0).getCreaturesInPlay().size() + ", Ghave " + o.onBattlefield(0, "Ghave, Guru of Spores")
                + ", opponents' life " + o.player(1).getLife() + "/" + o.player(2).getLife() + "/" + o.player(3).getLife()
                + ", lost: " + o.lines("has lost").size());
        return o;
    }

    /** Engine plus outlet: an unbounded drain. Without the engine planner the AI drains a few points and stops. */
    @Test
    void engineWithOutletWinsTheTurnItIsAssembled() throws Exception {
        String state = board(GHAVE + ";Ashnod's Altar;Doubling Season;Mirkwood Bats;" + LANDS);
        Fixture.Outcome off = play("all three + bats", state, false);
        assertEquals(0, off.lines("has lost").size(), "the stock AI is not expected to find the loop");
        Fixture.Outcome on = play("all three + bats", state, true);
        assertEquals(3, on.lines("has lost because life total reached 0").size(), on.dump());
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"), "Ghave is never the fodder");
        // won in P0's own turn, by the loop, before any combat
        assertTrue(on.lines("Combat: P0 assigned").isEmpty(), "the drain wins before combat");
    }

    /** All three pieces, no outlet: a bounded number of rounds builds counters and tokens, and then the AI goes on. */
    @Test
    void engineWithoutOutletRunsABoundedNumberOfRounds() throws Exception {
        String state = board(GHAVE + ";Ashnod's Altar;Doubling Season;" + LANDS);
        Fixture.Outcome off = play("all three", state, false);
        Fixture.Outcome on = play("all three", state, true);
        assertTrue(on.count("Mana: Ashnod's Altar") > 0, "the Altar feeds the engine");
        assertTrue(on.count("activated") <= 2 * ResourceEngine.BOUNDED_CYCLES * 3 + 8, "bounded: " + on.count("activated"));
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"));
        assertTrue(on.player(0).getCreaturesInPlay().size() > off.player(0).getCreaturesInPlay().size(),
                "the rounds leave a bigger board than the stock AI's");
    }

    /** Pieces that make no cycle: the planner stays out of the way (no Altar for nothing, Ghave kept). */
    @Test
    void piecesWithoutACycleAreLeftToTheNormalAi() throws Exception {
        for (String[] b : new String[][] {
                {"ghave alone", GHAVE + ";" + LANDS},
                {"ghave + altar", GHAVE + ";Ashnod's Altar;" + LANDS},
                {"ghave + season", GHAVE + ";Doubling Season;" + LANDS}}) {
            Fixture.Outcome on = play(b[0], board(b[1]), true);
            assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"), b[0]);
            assertEquals(0, on.lines("has lost").size(), b[0]);
            if (on.player(0).getController() instanceof SeatedAiController sc && sc.engine() != null) {
                assertTrue(sc.engine().notes.stream().noneMatch(n -> n.startsWith("cycle")), b[0] + ": " + sc.engine().notes);
            }
        }
    }

    /** Ghave with a single counter: removing it would kill Ghave. The loop must not pay with Ghave's life. */
    @Test
    void lastCounterIsNotSpentOnGhave() throws Exception {
        Fixture.Outcome on = play("one counter", board("Ghave, Guru of Spores|Counters:P1P1=1|IsCommander;Ashnod's Altar;Doubling Season;Mirkwood Bats;" + LANDS), true);
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"), on.dump());
    }

    /** No mana and nothing to remove: the loop can't start, and the game simply goes on. */
    @Test
    void loopThatCannotStartIsDropped() throws Exception {
        Fixture.Outcome on = play("no resources", board("Ghave, Guru of Spores|Counters:P1P1=1|IsCommander;Ashnod's Altar;Doubling Season;Mirkwood Bats;"
                + "Forest|Tapped;Forest|Tapped;Forest|Tapped"), true);
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"));
        assertEquals(0, on.lines("has lost").size());
    }

    /** An opponent can destroy a piece at instant speed: the loop is played step by step, so it can be broken. */
    @Test
    void opponentCanBreakTheLoop() throws Exception {
        Fixture.Outcome on = play("opponent holds Nature's Claim", board(GHAVE + ";Ashnod's Altar;Doubling Season;Mirkwood Bats;" + LANDS,
                "p1hand=Nature's Claim", "p1battlefield=Forest"), true);
        System.out.println("  claim: " + on.lines("Nature's Claim"));
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"));
    }

    /**
     * A copy of the game ({@code GameSimulator}, which the engine measures with) after a player has left: the commander
     * damage the leaver's commander dealt is still recorded, but the commander is no longer in the game. Before patch
     * 0029 the copy threw "Couldn't map" and the tournament game ended in an error (16 of 200 games with engines on).
     * (The copy of a finished game has no player whose turn it is; Guava logs, and swallows, an exception from a phase
     * event's toString while copying. Harmless here: tournament copies are taken mid-turn.)
     */
    @Test
    void gameCanBeCopiedAfterACommanderLeavesWithItsPlayer() throws Exception {
        Fixture.Outcome o = Fixture.play(board(LANDS, "p1battlefield=Vrondiss, Rage of Ancients|IsCommander"), 1, 7);
        forge.game.Game game = o.game();
        forge.game.player.Player p0 = o.player(0), p1 = o.player(1);
        forge.game.card.Card vrondiss = p1.getCommanders().get(0);
        p0.addCommanderDamage(vrondiss, 5);
        game.onPlayerLost(p1);
        assertTrue(!game.getPlayers().contains(p1), "P1 has left the game");
        forge.ai.simulation.GameSimulator sim = new forge.ai.simulation.GameSimulator(game, p0);
        forge.game.player.Player copy = sim.getSimulatedAiPlayer();
        assertEquals(0, com.google.common.collect.Iterables.size(copy.getCommanderDamage()), "damage from a commander no longer in the game is not copied");
        assertEquals(p0.getCommanders().size(), copy.getCommanders().size());
    }
}
