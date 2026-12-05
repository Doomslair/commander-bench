package bench;

import java.util.HashSet;

import forge.ai.LobbyPlayerAi;
import forge.game.Game;
import forge.game.player.Player;
import forge.game.player.PlayerController;

/**
 * Forge lobby player that seats our controllers. Forge's game copier re-uses the lobby player for simulated
 * copies, so the controllers check {@code game.isSimulationCopy()} and act as plain Forge AI (pilot) or stay
 * passive (opponents) there.
 */
public class BenchLobbyPlayer extends LobbyPlayerAi {
    public enum Role { PILOT, PASSIVE, FORGE_AI }

    private final Role role;
    private final TrialContext ctx;
    private Boolean searchOverride;

    public void setSearchOverride(Boolean enabled) {
        searchOverride = enabled;
    }

    public BenchLobbyPlayer(String name, Role role, TrialContext ctx) {
        super(name, new HashSet<>());
        this.role = role;
        this.ctx = ctx;
        if (ctx != null && role == Role.PILOT && ctx.policy.aiProfile != null && !ctx.policy.aiProfile.isBlank()) {
            setAiProfile(ctx.policy.aiProfile);
        }
    }

    @Override
    public Player createIngamePlayer(Game game, final int id) {
        Player p = new Player(getName(), game, id);
        PlayerController pc;
        switch (role) {
            case PILOT:
                pc = new PilotController(game, p, this, ctx);
                break;
            case PASSIVE:
                pc = new PassiveController(game, p, this, ctx);
                break;
            default:
                pc = new SeatedAiController(game, p, this, ctx);
                break;
        }
        if (!game.isSimulationCopy() && searchOverride != null && pc instanceof forge.ai.PlayerControllerAi ai) {
            ai.getAi().setFlatMonteCarloOverride(searchOverride);
            ai.getAi().setFlatMonteCarloMaxOverride(searchOverride);
        }
        p.setFirstController(pc);
        return p;
    }

    @Override
    public PlayerController createMindSlaveController(Player master, Player slave) {
        return new forge.ai.PlayerControllerAi(slave.getGame(), slave, this);
    }
}
