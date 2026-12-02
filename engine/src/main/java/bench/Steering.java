package bench;

import java.util.*;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * Objective steering for the pilot ("best found", bounded search, not optimal play):
 *
 *  1. list every play the pilot can make right now (spells and activated abilities, not mana abilities or lands);
 *  2. rate each for the objective from its Forge script ({@link Estimator});
 *  3. verify the top {@code verifyCandidates} by playing each in a copy of the game (Forge's GameSimulator) and
 *     measuring the objective score before and after;
 *  4. play the best verified gain; if none gains anything, Forge's own AI makes the decision.
 */
public final class Steering {
    private Steering() { }

    public record Choice(SpellAbility sa, GameEntity target, double estimate, double verified, String why) { }

    public static Choice choose(Game game, Player pilot, TrialContext ctx) {
        Objective o = ctx.objective;
        Player focus = focusOpponent(pilot);
        List<Estimator.Estimate> rated = new ArrayList<>();
        List<SpellAbility> all;
        try {
            all = ComputerUtilAbility.getSpellAbilities(ComputerUtilAbility.getAvailableCards(game, pilot), pilot);
        } catch (RuntimeException e) {
            return null;
        }
        for (SpellAbility sa : all) {
            try {
                if (sa.isManaAbility() || sa.isLandAbility()) {
                    continue;
                }
                sa.setActivatingPlayer(pilot);
                if (!sa.canPlay() || ctx.loop.isBlocked(ctx.pilotTurn(), sa)) {
                    continue;
                }
                if (!ComputerUtilMana.canPayManaCost(sa, pilot, 0, false)) {
                    continue;
                }
                Estimator.Estimate e = Estimator.estimate(sa, o, pilot, focus);
                if (e.gain() > 0) {
                    rated.add(e);
                }
            } catch (RuntimeException ex) {
                // an ability Forge cannot evaluate here is left to Forge's AI
            }
        }
        if (rated.isEmpty()) {
            return null;
        }
        rated.sort(Comparator.comparingDouble(Estimator.Estimate::gain).reversed());

        int verify = ctx.config.verifyCandidates;
        if (verify <= 0) {
            Estimator.Estimate top = rated.get(0);
            return new Choice(top.sa(), top.target(), top.gain(), Double.NaN, top.why());
        }
        double before = StateMetrics.objectiveScore(o, game, pilot);
        Choice best = null;
        for (int i = 0; i < Math.min(verify, rated.size()); i++) {
            Estimator.Estimate e = rated.get(i);
            try {
                applyTarget(e.sa(), e.target());
                GameSimulator sim = new GameSimulator(game, pilot);
                if (!sim.applySpellAbility(e.sa())) {
                    continue;
                }
                Game sg = sim.getSimulatedGameState();
                Player sp = sim.getSimulatedAiPlayer();
                double gain = StateMetrics.objectiveScore(o, sg, sp) - before;
                if (gain > 1e-9 && (best == null || gain > best.verified())) {
                    best = new Choice(e.sa(), e.target(), e.gain(), gain, e.why());
                }
            } catch (RuntimeException | StackOverflowError ex) {
                ctx.note("simulation failed for " + e.sa().getHostCard().getName() + ": " + ex);
            } finally {
                e.sa().resetTargets();
            }
        }
        return best;
    }

    static void applyTarget(SpellAbility sa, GameEntity target) {
        if (target == null) {
            return;
        }
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            if (s.usesTargeting()) {
                s.resetTargets();
                s.getTargets().add(target);
                return;
            }
        }
    }

    /** All combat damage and single-target burn goes to one opponent (the first in turn order). */
    static Player focusOpponent(Player pilot) {
        List<Player> opps = new ArrayList<>(pilot.getOpponents());
        opps.sort(Comparator.comparingInt(Player::getId));
        return opps.isEmpty() ? null : opps.get(0);
    }
}
