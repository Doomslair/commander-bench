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
            ctx.noteDecision("declare attackers", System.nanoTime() - t0);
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
            ctx.noteDecision("declare blockers", System.nanoTime() - t0);
        }
    }

    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        if (!timed()) {
            return super.chooseSpellAbilityToPlay();
        }
        final long t0 = System.nanoTime();
        try {
            return super.chooseSpellAbilityToPlay();
        } finally {
            ctx.noteDecision("choose spell", System.nanoTime() - t0);
        }
    }
}
