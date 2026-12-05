package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.zone.ZoneType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Contextual action values (patch 0048, forge.ai.ContextValue): an action is worth more, or less, because of another
 * permanent, a threshold it completes, or another use of the same creature. The situations are in
 * bench/scenarios/value/ (one turn from P0's first main phase, opponents idle; the "x-" ones are negative cases). Each
 * positive case is played with its setting off and on; the negative cases with every default on.
 */
class ContextValueTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(String scenario, Consumer<Game> settings) throws Exception {
        final List<String> lines = Files.readAllLines(Path.of(System.getProperty("bench.root", ".."), "bench/scenarios/value", scenario + ".txt"));
        final int turns = Integer.parseInt(lines.get(0).replace("turns=", "").trim());
        final String state = String.join("\n", lines.subList(1, lines.size()))
                .replace("$LIB", CardProbeTest.LIBRARY).replace("$WASTES", Fixture.LIBRARY);
        return Fixture.play(state, turns, 7, true, true, false, settings);
    }

    private static Fixture.Outcome defaults(String scenario) throws Exception {
        return play(scenario, g -> { });
    }

    private static boolean controls(Fixture.Outcome o, int seat, String name) {
        return o.onBattlefield(seat, name) > 0;
    }

    private static boolean won(Fixture.Outcome o) {
        return o.count("P0 has won due to effect") > 0;
    }

    private static int attacks(Fixture.Outcome o) {
        return o.count("P0 assigned ");
    }

    // ---- thresholds (AI_THRESHOLDS) ----

    @Test
    void mazesEndIsActivatedForTheTenthGate() throws Exception {
        final Fixture.Outcome off = play("maze-ninth-gate", g -> g.AI_THRESHOLDS = false);
        final Fixture.Outcome on = play("maze-ninth-gate", g -> g.AI_THRESHOLDS = true);
        System.out.println("=== Maze's End with nine Gates: won stock " + won(off) + ", thresholds " + won(on));
        assertFalse(won(off), "stock: activated only at the end step before the AI's next turn");
        assertTrue(won(on), on.dump());
        assertEquals(0, defaults("x-maze-eighth-gate").count("P0 activated Maze's End"), "eight Gates: the usual timing");
    }

    @Test
    void ransackedLabIsSolvedWithTheHeldInstant() throws Exception {
        final Fixture.Outcome off = play("lab-opt", g -> g.AI_THRESHOLDS = false);
        final Fixture.Outcome on = play("lab-opt", g -> g.AI_THRESHOLDS = true);
        System.out.println("=== Case of the Ransacked Lab: Opt cast stock " + off.count("P0 cast Opt") + ", thresholds " + on.count("P0 cast Opt"));
        assertEquals(0, off.count("P0 cast Opt"), "stock: Opt is kept for an opponent's turn");
        assertTrue(solved(on, "Case of the Ransacked Lab"), on.dump());
        final Fixture.Outcome cannot = defaults("x-lab-cannot-reach-four");
        assertEquals(0, cannot.count("P0 cast Opt"), "two spells cannot make four: Opt is kept\n" + cannot.dump());
    }

    private static boolean solved(Fixture.Outcome o, String name) {
        for (Card c : o.player(0).getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals(name)) {
                return c.isSolved();
            }
        }
        return false;
    }

    // ---- tap abilities against attacking (AI_TAP_ABILITY_VALUE) ----

    @Test
    void sevenOfNineLootsInsteadOfAttackingForOne() throws Exception {
        final Fixture.Outcome off = play("seven-loot-open", g -> g.AI_TAP_ABILITY_VALUE = false);
        final Fixture.Outcome on = play("seven-loot-open", g -> g.AI_TAP_ABILITY_VALUE = true);
        System.out.println("=== Seven of Nine, open opponent: attacks stock " + attacks(off) + ", tap-ability value " + attacks(on)
                + "; loots " + off.count("P0 activated Seven of Nine") + " / " + on.count("P0 activated Seven of Nine"));
        assertEquals(1, attacks(off), "stock with the open-opponent attack: 1 damage instead of the loot");
        assertEquals(0, attacks(on), on.dump());
        assertEquals(1, on.count("P0 activated Seven of Nine"), on.dump());
    }

    @Test
    void creaturesStillAttackWhenTheAttackIsWorthMore() throws Exception {
        final Fixture.Outcome lethal = defaults("x-seven-attacks-for-lethal");
        assertEquals(1, attacks(lethal), "P1 at 1 life: the attack kills\n" + lethal.dump());
        assertTrue(lethal.player(1).getLife() <= 0, lethal.dump());
        final Fixture.Outcome niv = defaults("x-niv-mizzet-attacks");
        assertEquals(1, attacks(niv), "4 damage is worth more than a card\n" + niv.dump());
    }

    // ---- targets that set off the AI's triggers (AI_TRIGGER_TARGETS) ----

    @Test
    void willbreakerStealsWithAHarmlessTargetedAbility() throws Exception {
        for (String s : new String[] {"willbreaker-harrier", "willbreaker-sorcerer"}) {
            final Fixture.Outcome off = play(s, g -> g.AI_TRIGGER_TARGETS = false);
            final Fixture.Outcome on = play(s, g -> g.AI_TRIGGER_TARGETS = true);
            System.out.println("=== " + s + ": P0 controls Serra Angel stock " + controls(off, 0, "Serra Angel")
                    + ", trigger targets " + controls(on, 0, "Serra Angel"));
            assertFalse(controls(off, 0, "Serra Angel"));
            assertTrue(controls(on, 0, "Serra Angel"), on.dump());
        }
        final Fixture.Outcome x1 = defaults("x-willbreaker-sorcerer-only-x1");
        assertFalse(controls(x1, 0, "Llanowar Elves"), "a 1-toughness creature would die as it comes over\n" + x1.dump());
    }

    @Test
    void erietteEnchantsTheOpponentsCreature() throws Exception {
        final Fixture.Outcome off = play("eriette-flight", g -> g.AI_TRIGGER_TARGETS = false);
        final Fixture.Outcome on = play("eriette-flight", g -> g.AI_TRIGGER_TARGETS = true);
        System.out.println("=== Eriette, Flight of Fancy: P0 controls Hill Giant stock " + controls(off, 0, "Hill Giant")
                + ", trigger targets " + controls(on, 0, "Hill Giant"));
        assertFalse(controls(off, 0, "Hill Giant"));
        assertTrue(controls(on, 0, "Hill Giant"), on.dump());
        final Fixture.Outcome none = defaults("x-eriette-none-flight");
        assertEquals(1, none.count("P0 cast Flight of Fancy targeting \\[Grizzly Bears"), "no Eriette: its own creature\n" + none.dump());
    }

    @Test
    void kadenaDoesNotTurnUpATriggerWithNothingToTarget() throws Exception {
        final Fixture.Outcome off = play("kadena-unmorph", g -> g.AI_TRIGGER_TARGETS = false);
        final Fixture.Outcome on = play("kadena-unmorph", g -> g.AI_TRIGGER_TARGETS = true);
        System.out.println("=== Kadena, Nantuko Vigilante with nothing to destroy: unmorphed stock " + off.count("unmorphed")
                + ", trigger targets " + on.count("unmorphed") + "; morphs cast " + off.count("P0 cast Morph") + " / " + on.count("P0 cast Morph"));
        assertEquals(1, off.count("unmorphed Nantuko Vigilante"));
        assertEquals(0, on.count("unmorphed"), on.dump());
        assertEquals(2, on.count("P0 cast Morph"), "the mana goes to a second face-down creature\n" + on.dump());
        final Fixture.Outcome target = defaults("x-kadena-vigilante-has-target");
        assertEquals(1, target.count("unmorphed Nantuko Vigilante"), target.dump());
        assertFalse(controls(target, 1, "Sol Ring"), "the trigger destroys Sol Ring\n" + target.dump());
    }
}
