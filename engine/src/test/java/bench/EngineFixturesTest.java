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

    private static java.util.List<String> engineNotes(Fixture.Outcome o) {
        return o.player(0).getController() instanceof SeatedAiController sc && sc.engine() != null ? sc.engine().notes : java.util.List.of();
    }

    static String lowLife(String p0battlefield, int life, String... extra) {
        return board(p0battlefield, extra).replace("p1life=40", "p1life=" + life).replace("p2life=40", "p2life=" + life)
                .replace("p3life=40", "p3life=" + life);
    }

    /**
     * No Doubling Season: Ghave and the Altar make no closed cycle, but each counter converts to a token, 2 mana and 2
     * life from each opponent (Mirkwood Bats). A finite conversion, spent when it is lethal.
     */
    @Test
    void finiteConversionIsSpentWhenItIsLethal() throws Exception {
        String state = lowLife(GHAVE + ";Ashnod's Altar;Mirkwood Bats;" + LANDS, 8);
        Fixture.Outcome off = play("ghave + altar + bats, opponents at 8", state, false);
        Fixture.Outcome on = play("ghave + altar + bats, opponents at 8", state, true);
        assertEquals(3, on.lines("has lost because life total reached 0").size(), on.dump());
        assertTrue(on.lines("has lost").size() > off.lines("has lost").size(), "the conversion wins where the stock AI does not");
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"), "Ghave is never the fodder");
    }

    /**
     * The same board when it is not lethal: only spare mana is converted (a counter to a Saproling and the Saproling
     * back to a counter, 2 life from each opponent for 2 mana); Ghave's counters are kept.
     */
    @Test
    void finiteConversionKeepsResourcesWhenNotLethal() throws Exception {
        String state = board(GHAVE + ";Ashnod's Altar;Mirkwood Bats;" + LANDS);
        Fixture.Outcome off = play("ghave + altar + bats, opponents at 40", state, false);
        Fixture.Outcome on = play("ghave + altar + bats, opponents at 40", state, true);
        final int counters = ghaveCounters(on);
        System.out.println("  Ghave's counters " + counters + ", stock AI " + ghaveCounters(off));
        assertTrue(engineNotes(on).stream().anyMatch(n -> n.startsWith("finite")), engineNotes(on).toString());
        assertTrue(counters >= ghaveCounters(off), "the engine spends no counters the stock AI keeps: " + counters);
        assertTrue(oppLife(on) < oppLife(off), "spare mana became drain");
    }

    private static int ghaveCounters(Fixture.Outcome o) {
        return o.player(0).getCardsIn(forge.game.zone.ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Ghave, Guru of Spores"))
                .mapToInt(c -> c.getCounters(forge.game.card.CounterEnumType.P1P1)).sum();
    }

    private static int oppLife(Fixture.Outcome o) {
        return o.player(1).getLife() + o.player(2).getLife() + o.player(3).getLife();
    }

    /**
     * Lands tapped, Ghave's first step unpayable; a Saproling on the battlefield. The loop starts with a different step:
     * the fodder to the Altar first, then Ghave with that mana.
     */
    @Test
    void loopStartsWithTheFodderWhenTheFirstStepCannotBePaid() throws Exception {
        String state = board(GHAVE + ";Ashnod's Altar;Doubling Season;Mirkwood Bats;T:g_1_1_saproling;"
                + "Forest|Tapped;Forest|Tapped;Forest|Tapped;Plains|Tapped;Swamp|Tapped");
        Fixture.Outcome on = play("tapped out, one saproling", state, true);
        assertEquals(3, on.lines("has lost because life total reached 0").size(), on.dump());
        assertEquals(1, on.onBattlefield(0, "Ghave, Guru of Spores"));
    }

    /**
     * Ghave, Altar and Season make mana in a closed cycle; with no outlet the mana is worth nothing, unless a spell in
     * hand needs it: an X drain (Exsanguinate) for the opponents' life.
     */
    @Test
    void manaCycleRunsForASpellThatNeedsTheMana() throws Exception {
        String state = lowLife(GHAVE + ";Ashnod's Altar;Doubling Season;Swamp;Swamp;Swamp;Forest;Forest", 10, "p0hand=Exsanguinate");
        Fixture.Outcome off = play("all three + Exsanguinate, opponents at 10", state, false);
        Fixture.Outcome on = play("all three + Exsanguinate, opponents at 10", state, true);
        System.out.println("  exsanguinate: " + on.lines("Exsanguinate|Swamp"));
        assertTrue(engineNotes(on).stream().anyMatch(n -> n.contains("mana")), engineNotes(on).toString());
        assertEquals(3, on.lines("has lost because life total reached 0").size(), on.dump());
        assertTrue(on.lines("has lost").size() > off.lines("has lost").size());
    }

    /**
     * A measured play that kills the opponent with the least life: every opponent lost 1. Read as the change of the
     * smallest life total (1, then 9) it was a gain of 8, and the drain that was about to win looked like no drain.
     */
    @Test
    void drainThatKillsAnOpponentIsStillADrain() {
        // mana, creatures, counters, own life, then the seats: P0 itself, then three opponents
        int[] before = {0, 3, 0, 40, 0, 1, 10, 12};
        int[] after = {2, 2, 0, 40, 0, -1, 9, 11};
        assertEquals(1, ResourceEngine.oppLoss(before, after));
        assertEquals(0, ResourceEngine.oppLoss(before, before));
    }

    /**
     * A replacement effect that changes what the loop does: Zulaport Cutthroat drains when a creature dies, and an
     * opponent's Rest in Peace exiles the tokens instead, so nothing dies and the loop drains nothing. The engine
     * measures with Forge's rules, so it sees no drain, and runs only the bounded rounds. With Disenchant in hand the
     * normal AI removes Rest in Peace; the battlefield changed, the abilities are measured again, and the drain wins.
     */
    @Test
    void replacementEffectThatChangesTheLoop() throws Exception {
        final String pieces = GHAVE + ";Ashnod's Altar;Doubling Season;Zulaport Cutthroat;" + LANDS;
        Fixture.Outcome open = play("drain by dying, no Rest in Peace", board(pieces), true);
        assertEquals(3, open.lines("has lost because life total reached 0").size(), open.dump());
        Fixture.Outcome rip = play("drain by dying, opponent's Rest in Peace", board(pieces, "p1battlefield=Rest in Peace"), true);
        assertEquals(0, rip.lines("has lost").size(), rip.dump());
        assertTrue(!engineNotes(rip).isEmpty() && engineNotes(rip).stream().filter(n -> n.startsWith("cycle")).allMatch(n -> n.contains("oppLoss=0")),
                "measured with Rest in Peace, the loop drains nothing: " + engineNotes(rip));
        assertEquals(1, rip.onBattlefield(0, "Ghave, Guru of Spores"));
        assertTrue(rip.count("activated") <= 2 * ResourceEngine.BOUNDED_CYCLES * 3 + 8, "bounded: " + rip.count("activated"));
        Fixture.Outcome answered = play("drain by dying, Rest in Peace and Disenchant in hand",
                board(pieces, "p1battlefield=Rest in Peace", "p0hand=Disenchant"), true);
        System.out.println("  disenchant: " + answered.lines("Disenchant"));
        assertTrue(!answered.lines("cast Disenchant targeting \\[Rest in Peace").isEmpty(), answered.dump());
        assertEquals(3, answered.lines("has lost because life total reached 0").size(), answered.dump());
    }

    /**
     * A combo that can't be used for now: Linvala, Keeper of Silence stops Ghave's abilities. Nothing is activated
     * and nothing is lost. When P0 can exile Linvala (Swords to Plowshares), the loop is usable again that same turn.
     */
    @Test
    void temporarilyUnusableComboIsUsedOnceItIsFree() throws Exception {
        final String pieces = GHAVE + ";Ashnod's Altar;Doubling Season;Mirkwood Bats;" + LANDS;
        Fixture.Outcome locked = play("Linvala on P1's board", board(pieces, "p1battlefield=Linvala, Keeper of Silence"), true);
        assertEquals(0, locked.lines("activated Ghave").size(), locked.dump());
        assertEquals(0, locked.lines("has lost").size());
        assertEquals(1, locked.onBattlefield(0, "Ghave, Guru of Spores"));
        Fixture.Outcome freed = play("Linvala on P1's board, Swords to Plowshares in hand",
                board(pieces, "p1battlefield=Linvala, Keeper of Silence", "p0hand=Swords to Plowshares"), true);
        System.out.println("  swords: " + freed.lines("Swords to Plowshares"));
        assertEquals(3, freed.lines("has lost because life total reached 0").size(), freed.dump());
    }

    /**
     * An ability that becomes available during the turn: Doubling Season is in hand, not on the battlefield, with six lands
     * (it costs five). The normal AI casts it; the new permanent changes what Ghave's abilities do, they are measured again, and the loop that is
     * now there wins the same turn. The stock AI casts Season too, and stops.
     */
    @Test
    void abilityThatBecomesAvailableDuringTheTurn() throws Exception {
        String state = board(GHAVE + ";Ashnod's Altar;Mirkwood Bats;Forest;" + LANDS, "p0hand=Doubling Season");
        Fixture.Outcome off = play("Doubling Season in hand", state, false);
        Fixture.Outcome on = play("Doubling Season in hand", state, true);
        assertTrue(!on.lines("cast Doubling Season").isEmpty(), on.dump());
        assertEquals(3, on.lines("has lost because life total reached 0").size(), on.dump());
        assertEquals(0, off.lines("has lost because life total reached 0").size());
        assertTrue(on.lines("Turn: Turn 4").isEmpty(), "won in the turn Season was cast");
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
