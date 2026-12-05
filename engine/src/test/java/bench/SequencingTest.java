package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.zone.ZoneType;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Costs with a benefit of their own and the order of actions (patch 0049, forge.ai.ContextValue; Game.AI_COST_BENEFITS
 * and Game.AI_SEQUENCING). The situations are in bench/scenarios/sequencing/ (the "x-" ones are negative cases). Each
 * positive case is played with its setting off and on, the negative cases with every default on.
 */
class SequencingTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(String scenario, Consumer<Game> settings) throws Exception {
        final Scenario sc = Scenario.load("sequencing", scenario);
        return Fixture.play(sc.state(), sc.turns(), 7, true, true, false, settings);
    }

    private static Fixture.Outcome defaults(String scenario) throws Exception {
        return play(scenario, g -> { });
    }

    private static int counters(Fixture.Outcome o, String name, CounterEnumType type) {
        for (Card c : o.player(0).getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals(name)) {
                return c.getCounters(type);
            }
        }
        return -1;
    }

    // ---- a tap that sets off a trigger worth having (AI_COST_BENEFITS) ----

    @Test
    void kiloIsTappedByRelicAtTheEndStepBeforeItsTurn() throws Exception {
        final Fixture.Outcome off = play("kilo-relic-eot", g -> g.AI_COST_BENEFITS = false);
        final Fixture.Outcome on = play("kilo-relic-eot", g -> g.AI_COST_BENEFITS = true);
        final int before = counters(off, "Darksteel Reactor", CounterEnumType.CHARGE);
        final int after = counters(on, "Darksteel Reactor", CounterEnumType.CHARGE);
        System.out.println("=== Kilo with Relic of Legends: Reactor charge counters stock " + before + ", cost benefits " + after);
        assertEquals(4, before, "stock: one proliferate, from Kilo's attack\n" + off.dump());
        assertEquals(5, after, "Relic taps Kilo at P3's end step, then Kilo attacks\n" + on.dump());
        final Fixture.Outcome early = defaults("x-kilo-not-before-own-turn");
        assertEquals(0, early.count("P0 triggered Kilo"), "P1's end step: Kilo would stay tapped through two turns\n" + early.dump());
    }

    @Test
    void kiloAndFreedFromTheRealProliferateTheReactorToTwenty() throws Exception {
        final Fixture.Outcome off = play("kilo-freed-reactor", g -> g.AI_COST_BENEFITS = false);
        final Fixture.Outcome on = play("kilo-freed-reactor", g -> g.AI_COST_BENEFITS = true);
        System.out.println("=== Kilo, Freed from the Real, Relic: Reactor counters stock " + counters(off, "Darksteel Reactor", CounterEnumType.CHARGE)
                + ", cost benefits " + counters(on, "Darksteel Reactor", CounterEnumType.CHARGE));
        assertEquals(0, off.count("P0 activated Freed from the Real"), off.dump());
        assertTrue(on.count("P0 has won due to effect of 'Darksteel Reactor'") > 0, on.dump());
        final Fixture.Outcome none = defaults("x-kilo-freed-no-counters");
        assertEquals(0, none.count("P0 activated Freed from the Real"), "nothing to proliferate: no loop\n" + none.dump());
    }

    // ---- a permanent sacrificed for its own ability taps for mana toward it first ----

    @Test
    void jaheirasCluesPayTowardTheirOwnCost() throws Exception {
        final Fixture.Outcome off = play("jaheira-clues", g -> g.AI_COST_BENEFITS = false);
        final Fixture.Outcome on = play("jaheira-clues", g -> g.AI_COST_BENEFITS = true);
        System.out.println("=== Jaheira, two Clues, two Forests: Clues cracked stock " + off.count("P0 activated Clue")
                + ", cost benefits " + on.count("P0 activated Clue"));
        assertEquals(1, off.count("P0 activated Clue"), off.dump());
        assertEquals(2, on.count("P0 activated Clue"), on.dump());
        final Fixture.Outcome treasure = defaults("jaheira-treasure");
        assertEquals(1, treasure.count("P0 cast Centaur Courser"), treasure.dump());
        assertEquals(2, treasure.onBattlefield(0, "Treasure Token"), "Jaheira's {G} from the Treasures, not their sacrifice\n" + treasure.dump());
    }

    // ---- token makers are worth what they make ----

    @Test
    void krenkoMakesGoblinsInsteadOfAttackingForThree() throws Exception {
        final Fixture.Outcome off = play("krenko-many-tokens", g -> g.AI_COST_BENEFITS = false);
        final Fixture.Outcome on = play("krenko-many-tokens", g -> g.AI_COST_BENEFITS = true);
        System.out.println("=== Krenko with three Goblins: tokens stock " + off.onBattlefield(0, "Goblin Token")
                + ", cost benefits " + on.onBattlefield(0, "Goblin Token"));
        assertTrue(on.onBattlefield(0, "Goblin Token") > off.onBattlefield(0, "Goblin Token"), off.dump() + "\n" + on.dump());
        assertEquals(0, on.count("P0 assigned .*Krenko"), on.dump());
    }

    // ---- tapping a blocker before combat (AI_SEQUENCING) ----

    @Test
    void hyldaTapsTheOnlyBlockerBeforeAttacking() throws Exception {
        final Fixture.Outcome off = play("hylda-tap-blocker", g -> g.AI_SEQUENCING = false);
        final Fixture.Outcome on = play("hylda-tap-blocker", g -> g.AI_SEQUENCING = true);
        System.out.println("=== Hylda, Icy Manipulator, a Craw Wurm each: attacks stock " + off.count("P0 assigned")
                + ", sequencing " + on.count("P0 assigned"));
        assertEquals(0, off.count("P0 activated Icy Manipulator"), "stock: the tapper waits for an opponent's turn\n" + off.dump());
        assertEquals(1, on.count("P0 activated Icy Manipulator targeting \\[Craw Wurm"), on.dump());
        assertEquals(1, on.count("P0 assigned Hylda"), on.dump());
        assertTrue(on.player(1).getLife() < 40, on.dump());
        final Fixture.Outcome two = defaults("x-hylda-two-blockers");
        assertEquals(0, two.count("P0 activated Icy Manipulator"), "two blockers each: tapping one opens no one\n" + two.dump());
        assertFalse(two.count("P0 assigned Hylda") > 0, two.dump());
    }

    // ---- engines the AI refused for want of logic (AI_ENGINE_COVERAGE) ----

    @Test
    void alaundoIsActivatedAndUntappedRoundAfterRound() throws Exception {
        final Fixture.Outcome off = play("alaundo-untap-chain", g -> g.AI_ENGINE_COVERAGE = false);
        final Fixture.Outcome on = play("alaundo-untap-chain", g -> g.AI_ENGINE_COVERAGE = true);
        final int before = off.count("P0 activated Alaundo the Seer"), after = on.count("P0 activated Alaundo the Seer");
        System.out.println("=== Alaundo with Seeker of Skybreak and Kiora's Follower, the real deck: activations stock " + before
                + ", engine coverage " + after + "; untaps of Alaundo " + on.count("P0 activated .* targeting \\[Alaundo"));
        assertEquals(0, before, "stock: the time-counter part of the ability vetoed all of it\n" + off.dump());
        assertTrue(after >= 3, on.dump());
        assertTrue(on.count("P0 activated .* targeting \\[Alaundo") >= 2, "the untappers go after Alaundo has been used\n" + on.dump());
    }

    // ---- madness with the real deck (already right: the deck plan is what change 14 reads) ----

    @Test
    void anjeUsesMadnessWithTheRealDeck() throws Exception {
        final Fixture.Outcome o = defaults("anje-madness-deck");
        assertEquals(1, o.count("P0 activated Anje Falkenrath"), o.dump());
        assertEquals(1, o.count("P0 cast Fiery Temper"), "cast for its madness cost after Anje discards it\n" + o.dump());
        final Fixture.Outcome keep = defaults("anje-keep-mana-for-madness");
        assertEquals(1, keep.count("P0 cast Fiery Temper"), keep.dump());
        assertEquals(1, keep.count("P0 cast Hill Giant"), "{R} for the madness, the rest for Hill Giant\n" + keep.dump());
    }
}
