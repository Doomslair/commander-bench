package bench;

import java.util.List;
import forge.game.spellability.SpellAbility;
import forge.game.combat.Combat;
import forge.LobbyPlayer;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.player.Player;

/** A full Forge AI opponent (precon pods). Only adds the benchmark's set-up hook. */
public class SeatedAiController extends PlayerControllerAi {
    private final TrialContext ctx;

    public SeatedAiController(Game game, Player p, LobbyPlayer lp, TrialContext ctx) {
        super(game, p, lp);
        this.ctx = ctx;
    }

    @Override
    public Player chooseStartingPlayer(boolean isFirstGame) {
        if (ctx != null && !getGame().isSimulationCopy()) {
            return TrialSetup.setupOnce(ctx, getGame());
        }
        return super.chooseStartingPlayer(isFirstGame);
    }

    // Per-decision latency for the speed benchmark. Reading the clock draws nothing from the game's random stream.

    private boolean timed() {
        return ctx != null && !getGame().isSimulationCopy();
    }

    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        if (!timed()) {
            super.declareAttackers(attacker, combat);
            return;
        }
        final long t0 = System.nanoTime();
        try {
            super.declareAttackers(attacker, combat);
        } finally {
            ctx.noteDecision("declare attackers", System.nanoTime() - t0, getPlayer());
        }
    }

    @Override
    public void declareBlockers(Player defender, Combat combat) {
        if (!timed()) {
            super.declareBlockers(defender, combat);
            return;
        }
        final long t0 = System.nanoTime();
        try {
            super.declareBlockers(defender, combat);
        } finally {
            ctx.noteDecision("declare blockers", System.nanoTime() - t0, getPlayer());
        }
    }

    private ResourceEngine engine;

    /** A step of a resource engine on this player's board ({@link ResourceEngine}), when the feature is on. */
    private List<SpellAbility> engineStep() {
        if (ctx == null || !ctx.config.aiEngines || getGame().isSimulationCopy()) {
            return null;
        }
        if (engine == null) {
            engine = new ResourceEngine(getPlayer());
        }
        final SpellAbility step = engine.next();
        return step == null ? null : List.of(step);
    }

    ResourceEngine engine() {
        return engine;
    }

    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        if (!timed()) {
            return super.chooseSpellAbilityToPlay();
        }
        final long t0 = System.nanoTime();
        try {
            final List<SpellAbility> step = engineStep();
            if (step != null) {
                return step;
            }
            final List<SpellAbility> chosen = super.chooseSpellAbilityToPlay();
            if ((chosen == null || chosen.isEmpty()) && engine != null) {
                // the normal AI has nothing more to do: what is left over can still be turned into damage
                final SpellAbility spare = engine.finite();
                if (spare != null) {
                    return List.of(spare);
                }
            }
            return chosen;
        } finally {
            ctx.noteDecision("choose spell", System.nanoTime() - t0, getPlayer());
        }
    }
}
