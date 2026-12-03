package bench;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.zone.ZoneType;

/**
 * Stops runaway games by counting, not by time, so where a game stops does not depend on the machine:
 * <ul>
 * <li>a battlefield that explodes (token doublers feeding token triggers can grow it exponentially until the JVM runs out
 * of memory): more than {@link #MAX_PERMANENTS} permanents;</li>
 * <li>a loop within one turn: more than {@link #MAX_ACTIONS_PER_TURN} spells, abilities, triggers and land plays in one
 * game turn. Normal games stay far below it (220 recorded tournament games: at most 162 in a turn, 99% at most 114).</li>
 * </ul>
 * Such a game is scored like one stopped at the turn limit.
 */
final class BoardLimit {
    private BoardLimit() { }

    /** More permanents than this on the battlefield (all players together) stops the game. */
    static final int MAX_PERMANENTS = 1000;
    static final String MARKER = "[bench] Board limit reached";
    /** More actions than this in one game turn stops the game. */
    static final int MAX_ACTIONS_PER_TURN = 500;
    static final String ACTION_MARKER = "[bench] Action limit reached";

    /** Counts actions per game turn; true if the game was stopped now or before. Call on every game event. */
    static boolean checkActions(TrialContext ctx, Game game, forge.game.event.GameEvent ev) {
        if (ctx.actionLimitReached) {
            return true;
        }
        if (game == null || game.isGameOver()) {
            return false;
        }
        if (!(ev instanceof forge.game.event.GameEventSpellAbilityCast) && !(ev instanceof forge.game.event.GameEventLandPlayed)) {
            return false;
        }
        int turn = game.getPhaseHandler().getTurn();
        if (turn != ctx.actionTurn) {
            ctx.actionTurn = turn;
            ctx.actionsThisTurn = 0;
        }
        if (++ctx.actionsThisTurn > MAX_ACTIONS_PER_TURN) {
            ctx.actionLimitReached = true;
            ctx.log(ACTION_MARKER + ": more than " + MAX_ACTIONS_PER_TURN + " spells, abilities and land plays in game turn " + turn + ".");
            game.setGameOver(GameEndReason.Draw);
            return true;
        }
        return false;
    }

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
