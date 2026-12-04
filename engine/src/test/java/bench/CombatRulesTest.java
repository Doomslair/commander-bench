package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.GameRules;
import forge.game.GameScope;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.combat.AttackingBand;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.Cost;
import forge.game.cost.CostAdjustment;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.util.MyRandom;

/**
 * Rules checks for the shortcuts of patch 0027, on small boards set up by hand: the block cost of a lure check, the
 * index of attacking bands, the cost changes of activated abilities and the damage doublers the AI predicts with. Each
 * expected value is the rule's answer, so the tests hold with or without the shortcuts.
 */
class CombatRulesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    /** A four-player Commander game with empty battlefields, player 0 in its declare-attackers step; run on a game thread. */
    private static void withGame(Consumer<Game> test) throws Exception {
        Path root = Path.of(System.getProperty("bench.root", ".."));
        TournamentConfig cfg = Json.read(root.resolve("docs/results/tournament-ghave-v2/config.json"), TournamentConfig.class);
        List<TournamentRunner.Entrant> ents = TournamentRunner.loadEntrants(cfg);
        Throwable[] failure = new Throwable[1];
        Thread t = new Thread(() -> {
            GameScope.begin();
            try {
                MyRandom.setRandom(new Random(1));
                TrialContext ctx = new TrialContext(new GoldfishConfig(), null, Integer.MAX_VALUE, 1, null, false, PodConfig.defaultPilot());
                ctx.podMode = true;
                List<RegisteredPlayer> players = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    RegisteredPlayer rp = RegisteredPlayer.forCommander(ents.get(i).deck);
                    BenchLobbyPlayer lp = new BenchLobbyPlayer("P" + (i + 1), BenchLobbyPlayer.Role.FORGE_AI, ctx);
                    lp.setAiProfile("Default");
                    rp.setPlayer(lp);
                    players.add(rp);
                }
                GameRules rules = new GameRules(GameType.Commander);
                rules.setAppliedVariants(EnumSet.of(GameType.Commander));
                Game game = new Match(rules, players, "rules-test").createGame();
                game.setNoGUIUser();
                game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, game.getPlayers().get(0), 1);
                test.accept(game);
            } catch (Throwable e) {
                failure[0] = e;
            } finally {
                GameScope.end();
            }
        }, "rules-test");
        t.start();
        t.join();
        if (failure[0] instanceof AssertionError a) {
            throw a;
        }
        if (failure[0] != null) {
            throw new Exception(failure[0]);
        }
    }

    private static Card place(Game game, int seat, String name) {
        Card c = ScaleBench.place(game, game.getPlayers().get(seat), name);
        game.getAction().checkStaticAbilities();
        return c;
    }

    @Test
    void lureRequiresBlockersThatHaveNoBlockCost() throws Exception {
        withGame(game -> {
            Player attacking = game.getPlayers().get(0);
            Player defending = game.getPlayers().get(1);
            Card unicorn = place(game, 0, "Prized Unicorn"); // all creatures able to block it do so
            Card bear = place(game, 0, "Grizzly Bears");
            Card blocker = place(game, 1, "Grizzly Bears");
            Card behemoth = place(game, 1, "Qal Sisma Behemoth"); // can't block unless its controller pays {2}
            Combat combat = new Combat(attacking);
            game.getPhaseHandler().setCombat(combat);
            combat.addAttacker(unicorn, defending);
            combat.addAttacker(bear, defending);

            assertNull(CombatUtil.getBlockCost(game, blocker, unicorn));
            assertNotNull(CombatUtil.getBlockCost(game, behemoth, unicorn));
            // the free blocker must block the lure creature, so it may not block the other attacker
            assertTrue(CombatUtil.mustBlockAnAttacker(blocker, combat, null));
            assertFalse(CombatUtil.canBlock(bear, blocker, combat));
            assertTrue(CombatUtil.canBlock(unicorn, blocker, combat));
            // a block that costs something is never required, so the Behemoth may block either
            assertFalse(CombatUtil.mustBlockAnAttacker(behemoth, combat, null));
            assertTrue(CombatUtil.canBlock(bear, behemoth, combat));
            // once it blocks the lure creature, the requirement is met
            combat.addBlocker(unicorn, blocker);
            assertFalse(CombatUtil.mustBlockAnAttacker(blocker, combat, null));
        });
    }

    @Test
    void bandIndexAnswersAsAScanOfTheBandsAfterEveryChange() throws Exception {
        withGame(game -> {
            Player attacking = game.getPlayers().get(0);
            List<Card> creatures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                creatures.add(place(game, 0, "Grizzly Bears"));
            }
            List<GameEntity> defenders = new ArrayList<>(game.getPlayers().subList(1, 4));
            Combat combat = new Combat(attacking);
            game.getPhaseHandler().setCombat(combat);
            Random rnd = new Random(5);
            for (int step = 0; step < 400; step++) {
                Card c = creatures.get(rnd.nextInt(creatures.size()));
                int op = rnd.nextInt(4);
                if (op < 2) {
                    combat.addAttacker(c, defenders.get(rnd.nextInt(defenders.size())));
                } else if (op == 2 && combat.isAttacking(c)) {
                    // join another attacker's band (banding), as Combat.addAttacker allows
                    List<AttackingBand> bands = combat.getAttackingBands();
                    AttackingBand band = bands.get(rnd.nextInt(bands.size()));
                    GameEntity defender = combat.getDefenderByAttacker(band);
                    if (defender != null) {
                        combat.addAttacker(c, defender, band);
                    }
                } else if (combat.isAttacking(c)) {
                    combat.removeFromCombat(c);
                }
                for (Card x : creatures) {
                    AttackingBand scanned = null;
                    GameEntity scannedDefender = null;
                    for (GameEntity d : defenders) {
                        for (AttackingBand b : combat.getAttackingBandsOf(d)) {
                            if (scanned == null && b.contains(x)) {
                                scanned = b;
                                scannedDefender = d;
                            }
                        }
                    }
                    assertEquals(scanned != null, combat.isAttacking(x), "step " + step);
                    if (scanned != null) {
                        assertSame(scanned, combat.getBandOfAttacker(x), "step " + step);
                        assertSame(scannedDefender, combat.getDefenderByAttacker(x), "step " + step);
                        assertTrue(combat.getAttackersOf(scannedDefender).contains(x));
                    }
                }
            }
            // a copy of the combat answers for its own bands
            Combat copy = new Combat(combat, identity(game));
            for (Card x : creatures) {
                assertEquals(combat.isAttacking(x), copy.isAttacking(x));
                if (combat.isAttacking(x)) {
                    assertSame(combat.getDefenderByAttacker(x), copy.getDefenderByAttacker(x));
                }
            }
        });
    }

    /** A map of a game's entities onto themselves, for copying a combat within the same game. */
    private static forge.game.IEntityMap identity(Game game) {
        return new forge.game.IEntityMap() {
            @Override
            public Game getGame() {
                return game;
            }

            @Override
            public forge.game.GameObject map(forge.game.GameObject o) {
                return o;
            }
        };
    }

    private static SpellAbility pump(Card wolf) {
        for (SpellAbility sa : wolf.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == forge.game.ability.ApiType.Pump) {
                sa.setActivatingPlayer(wolf.getController());
                return sa;
            }
        }
        throw new AssertionError("no pump ability on " + wolf);
    }

    private static String reducedCost(SpellAbility sa) {
        ManaCostBeingPaid cost = new ManaCostBeingPaid(sa.getPayCosts().getTotalMana());
        CostAdjustment.adjust(cost, sa, sa.getActivatingPlayer(), null, true, false);
        return cost.toString();
    }

    private static String raisedCost(SpellAbility sa) {
        Cost cost = CostAdjustment.adjust(sa.getPayCosts(), sa, false);
        return cost.getTotalMana().toString();
    }

    @Test
    void activatedAbilityCostsFollowTheReducersAndTaxesInPlay() throws Exception {
        withGame(game -> {
            Card wolf = place(game, 0, "Pestilent Wolf"); // {2}{G}: gains deathtouch
            SpellAbility sa = pump(wolf);
            assertEquals("{2}{G}", raisedCost(sa));
            assertEquals("{2}{G}", reducedCost(sa).replace(" ", ""));

            place(game, 1, "Training Grounds"); // an opponent's: reduces only that player's creatures' abilities
            assertEquals("{2}{G}", reducedCost(sa).replace(" ", ""));
            place(game, 0, "Training Grounds");
            assertEquals("{G}", reducedCost(sa).replace(" ", ""));

            place(game, 2, "Suppression Field"); // anyone's: activated abilities cost {2} more
            assertEquals("{4}{G}", raisedCost(sa));
        });
    }

    @Test
    void damageDoublersCountTheSameOnAPredictedBoard() throws Exception {
        withGame(game -> {
            Player defending = game.getPlayers().get(1);
            Card attacker = place(game, 0, "Grizzly Bears");
            assertEquals(3, defending.staticReplaceDamage(3, attacker, true));
            game.beginUnchangedBoard();
            try {
                assertEquals(3, defending.staticReplaceDamage(3, attacker, true));
            } finally {
                game.endUnchangedBoard();
            }
            place(game, 2, "Furnace of Rath"); // damage is doubled
            assertEquals(6, defending.staticReplaceDamage(3, attacker, true));
            game.beginUnchangedBoard();
            try {
                assertEquals(6, defending.staticReplaceDamage(3, attacker, true));
                assertEquals(6, defending.staticReplaceDamage(3, attacker, true));
            } finally {
                game.endUnchangedBoard();
            }
        });
    }
}
