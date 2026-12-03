package bench;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.zone.ZoneType;

/**
 * Stops a game whose battlefield explodes (token doublers feeding token triggers can grow it exponentially until the
 * JVM runs out of memory). The check counts permanents, not time, so where it stops a game does not depend on the
 * machine. Such a game is scored like one stopped at the turn limit.
 */
final class BoardLimit {
    private BoardLimit() { }

    /** More permanents than this on the battlefield (all players together) stops the game. */
    static final int MAX_PERMANENTS = 1000;
    static final String MARKER = "[bench] Board limit reached";

    /** Called on every game event; checks every 16th. True if the game was stopped now or before. */
    static boolean check(TrialContext ctx, Game game) {
        if (ctx.boardLimitReached) {
            return true;
        }
        if (game == null || game.isGameOver() || (++ctx.boardChecks & 15) != 0) {
            return false;
        }
        int n = game.getCardsIn(ZoneType.Battlefield).size();
        if (n > MAX_PERMANENTS) {
            ctx.boardLimitReached = true;
            ctx.log(MARKER + ": " + n + " permanents on the battlefield (limit " + MAX_PERMANENTS + ").");
            game.setGameOver(GameEndReason.Draw);
            return true;
        }
        return false;
    }
}
