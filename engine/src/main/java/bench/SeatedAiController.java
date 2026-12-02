package bench;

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
}
