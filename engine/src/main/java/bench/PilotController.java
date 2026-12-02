package bench;

import java.util.ArrayList;
import java.util.List;

import forge.LobbyPlayer;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * The active pilot: Forge's AI, plus objective steering ({@link Steering}), an attack rule for passive pods, the
 * benchmark's setup hook and the loop guard. In simulated game copies it behaves exactly like Forge's AI.
 */
public class PilotController extends PlayerControllerAi {
    private final TrialContext ctx;

    public PilotController(Game game, Player p, LobbyPlayer lp, TrialContext ctx) {
        super(game, p, lp);
        this.ctx = ctx;
    }

    private boolean real() {
        return ctx != null && !getGame().isSimulationCopy() && ctx.game == getGame();
    }

    @Override
    public Player chooseStartingPlayer(boolean isFirstGame) {
        if (ctx != null && !getGame().isSimulationCopy()) {
            return TrialSetup.setupOnce(ctx, getGame());
        }
        return super.chooseStartingPlayer(isFirstGame);
    }

    @Override
    public boolean mulliganKeepHand(Player firstPlayer, int cardsToReturn) {
        if (ctx != null && ("keep7".equals(ctx.config.mulligan) || ctx.config.fixedLibraryOrder)) {
            return true;
        }
        return super.mulliganKeepHand(firstPlayer, cardsToReturn);
    }

    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        if (!real()) {
            return super.chooseSpellAbilityToPlay();
        }
        ctx.onPilotPriority();
        Player me = getPlayer();
        List<SpellAbility> pick = null;
        boolean steered = false;
        if (ctx.steering() && steeringWindow() && !hasLandToPlay()) {
            Steering.Choice c = Steering.choose(getGame(), me, ctx);
            if (c != null) {
                Steering.applyTarget(c.sa(), c.target());
                pick = new ArrayList<>(List.of(c.sa()));
                steered = true;
                ctx.steeredPlays++;
                ctx.log("[steer:" + ctx.objective.key() + "] " + c.sa().getHostCard().getName() + " — " + c.why()
                        + (c.target() != null ? " → " + c.target() : "")
                        + String.format(" (script estimate +%.1f, simulated +%.1f)", c.estimate(), c.verified()));
            }
        }
        if (pick == null && ctx.podMode && ctx.policy.preferPingOverAttack) {
            SpellAbility ping = pingerChoice();
            if (ping != null) {
                pick = new ArrayList<>(List.of(ping));
            }
        }
        if (pick == null) {
            pick = super.chooseSpellAbilityToPlay();
        }
        if (pick == null || pick.isEmpty()) {
            return pick;
        }
        SpellAbility first = pick.get(0);
        if (!first.isLandAbility() && !ctx.loop.allow(ctx.pilotTurn(), first, me, ctx.tracker.progress(), ctx)) {
            if (steered) {
                List<SpellAbility> fallback = super.chooseSpellAbilityToPlay();
                if (fallback != null && !fallback.isEmpty() && !ctx.loop.isBlocked(ctx.pilotTurn(), fallback.get(0))) {
                    return fallback;
                }
            }
            return null;
        }
        return pick;
    }

    /**
     * Steering is considered in the pilot's main phases (sorcery-speed plays) and in every end step (instant-speed
     * plays such as pinging at the end of an opponent's turn); elsewhere Forge's AI decides alone.
     */
    private boolean steeringWindow() {
        var ph = getGame().getPhaseHandler();
        if (ph.getPhase() == null) {
            return false;
        }
        if (ph.getPhase() == forge.game.phase.PhaseType.END_OF_TURN) {
            return getGame().getStack().isEmpty();
        }
        return ph.isPlayerTurn(getPlayer()) && ph.getPhase().isMain() && getGame().getStack().isEmpty();
    }

    /**
     * Pod pinger rule: at the end step right before the pilot's turn, use each untapped damage tap ability on a
     * creature it kills, otherwise on the opponent with the lowest life.
     */
    private SpellAbility pingerChoice() {
        var game = getGame();
        var ph = game.getPhaseHandler();
        Player me = getPlayer();
        if (ph.getPhase() != forge.game.phase.PhaseType.END_OF_TURN || !game.getStack().isEmpty()
                || game.getNextPlayerAfter(ph.getPlayerTurn()) != me) {
            return null;
        }
        Player weakest = null;
        for (Player o : me.getOpponents()) {
            if (weakest == null || o.getLife() < weakest.getLife()) {
                weakest = o;
            }
        }
        for (Card c : me.getCardsIn(forge.game.zone.ZoneType.Battlefield)) {
            for (SpellAbility sa : c.getSpellAbilities()) {
                if (!sa.isActivatedAbility() || sa.isManaAbility() || sa.getPayCosts() == null || !sa.getPayCosts().hasTapCost()
                        || sa.getApi() != ApiType.DealDamage || ctx.loop.isBlocked(ctx.pilotTurn(), sa)) {
                    continue;
                }
                try {
                    sa.setActivatingPlayer(me);
                    if (!sa.canPlay() || !forge.ai.ComputerUtilMana.canPayManaCost(sa, me, 0, false)) {
                        continue;
                    }
                    Estimator.Estimate kill = Estimator.estimate(sa, Objective.INTERACTION, me, weakest);
                    Estimator.Estimate face = Estimator.estimate(sa, Objective.DAMAGE, me, weakest);
                    Estimator.Estimate e = kill.gain() > 0 && kill.target() != null ? kill : face;
                    if (e.gain() > 0 && (e.target() != null || !sa.usesTargeting())) {
                        Steering.applyTarget(sa, e.target());
                        ctx.log("[policy] ping with " + c.getName() + " — " + e.why());
                        return sa;
                    }
                } catch (RuntimeException ex) {
                    // leave it to Forge's AI
                }
            }
        }
        return null;
    }

    private boolean hasLandToPlay() {
        try {
            var lands = forge.ai.ComputerUtilAbility.getAvailableLandsToPlay(getGame(), getPlayer());
            return lands != null && !lands.isEmpty() && getGame().getPhaseHandler().isPlayerTurn(getPlayer())
                    && getGame().getPhaseHandler().getPhase().isMain();
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        if (!real()) {
            super.declareAttackers(attacker, combat);
            return;
        }
        if (!ctx.policy.alwaysAttack) {
            super.declareAttackers(attacker, combat);
            if (ctx.policy.preferPingOverAttack) {
                for (Card c : new ArrayList<>(combat.getAttackers())) {
                    if (isPinger(c)) {
                        combat.removeFromCombat(c);
                    }
                }
            }
            return;
        }
        Player focus = Steering.focusOpponent(attacker);
        GameEntity defender = focus;
        if (defender == null || !combat.getDefenders().contains(defender)) {
            defender = combat.getDefenders().isEmpty() ? null : combat.getDefenders().get(0);
        }
        if (defender == null) {
            return;
        }
        for (Card c : attacker.getCreaturesInPlay()) {
            if (!CombatUtil.canAttack(c, defender) || holdBack(c)) {
                continue;
            }
            combat.addAttacker(c, defender);
        }
        if (!CombatUtil.validateAttackers(combat)) {
            for (Card c : new ArrayList<>(combat.getAttackers())) {
                combat.removeFromCombat(c);
            }
            super.declareAttackers(attacker, combat);
        }
    }

    private static boolean isPinger(Card c) {
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isManaAbility() && sa.getPayCosts() != null && sa.getPayCosts().hasTapCost()
                    && sa.getApi() == ApiType.DealDamage) {
                return true;
            }
        }
        return false;
    }

    /** Creatures kept home: mana creatures (unless steering for damage) and pingers when the policy says so. */
    private boolean holdBack(Card c) {
        boolean damageSteer = ctx.steering() && ctx.objective == Objective.DAMAGE;
        if (!c.getManaAbilities().isEmpty() && !damageSteer) {
            return true;
        }
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (!sa.isActivatedAbility() || sa.isManaAbility() || sa.getPayCosts() == null || !sa.getPayCosts().hasTapCost()) {
                continue;
            }
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (s.getApi() == ApiType.DealDamage && ctx.policy.preferPingOverAttack) {
                    return true;
                }
            }
            if (ctx.objective != null && ctx.steering()) {
                Estimator.Estimate e = Estimator.estimate(sa, ctx.objective, getPlayer(), Steering.focusOpponent(getPlayer()));
                double attackValue = ctx.objective == Objective.DAMAGE ? Math.max(0, c.getNetPower()) : 0;
                if (e.gain() > 0 && e.gain() >= attackValue) {
                    return true;
                }
            }
        }
        return false;
    }
}
