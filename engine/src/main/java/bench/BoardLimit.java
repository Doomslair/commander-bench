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
 * Such a game is scored like one stopped at the turn limit. These are the defaults; a tournament or Quick Match can change
 * them or switch them off ({@link TournamentConfig#maxPermanents}, {@link TournamentConfig#maxActionsPerTurn}).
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
            ctx.actionSources.clear();
        }
        ctx.actionSources.merge(actionSource(ev), 1, Integer::sum);
        if (++ctx.actionsThisTurn > ctx.maxActionsPerTurn && ctx.maxActionsPerTurn > 0) {
            ctx.actionLimitReached = true;
            ctx.limitNote = describeTurn(ctx);
            ctx.log(ACTION_MARKER + ": more than " + ctx.maxActionsPerTurn + " spells, abilities and land plays in game turn " + turn
                    + " (" + ctx.limitNote + ").");
            game.setGameOver(GameEndReason.Draw);
            return true;
        }
        return false;
    }

    /** A share of the turn's actions above this, made by one card, reads as a loop rather than a long turn. */
    static final double LOOP_SHARE = 0.5;

    private static String actionSource(forge.game.event.GameEvent ev) {
        forge.game.card.CardView c = null;
        if (ev instanceof forge.game.event.GameEventSpellAbilityCast cast && cast.sa() != null) {
            c = cast.sa().getHostCard();
        } else if (ev instanceof forge.game.event.GameEventLandPlayed lp) {
            return "land plays";
        }
        return c == null ? "?" : c.getName();
    }

    /**
     * The current turn's actions, told apart as a loop (one card made most of them: "loop: Ashnod's Altar made 412 of 501
     * actions in game turn 31") or a long turn ("long turn: 501 actions in game turn 31 from 37 cards, most by X (64)").
     */
    static String describeTurn(TrialContext ctx) {
        String top = null;
        int topN = 0;
        java.util.Map<String, Integer> sources;
        try {
            sources = new java.util.TreeMap<>(ctx.actionSources);
        } catch (RuntimeException e) { // a timed-out game's thread may still be playing
            return "game turn " + ctx.actionTurn;
        }
        for (java.util.Map.Entry<String, Integer> e : sources.entrySet()) {
            if (e.getValue() > topN || (e.getValue() == topN && e.getKey().compareTo(top) < 0)) {
                top = e.getKey();
                topN = e.getValue();
            }
        }
        if (top == null) {
            return "no actions yet in game turn " + Math.max(ctx.actionTurn, 0);
        }
        if (topN > LOOP_SHARE * ctx.actionsThisTurn) {
            return "loop: " + top + " made " + topN + " of " + ctx.actionsThisTurn + " actions in game turn " + ctx.actionTurn;
        }
        return "long turn: " + ctx.actionsThisTurn + " actions in game turn " + ctx.actionTurn + " from " + sources.size()
                + " cards, most by " + top + " (" + topN + ")";
    }

    /** Called on every game event; checks every 16th. True if the game was stopped now or before. */
    static boolean check(TrialContext ctx, Game game) {
        if (ctx.boardLimitReached) {
            return true;
        }
        if (game == null || game.isGameOver() || ctx.maxPermanents <= 0 || (++ctx.boardChecks & 15) != 0) {
            return false;
        }
        int n = game.getCardsIn(ZoneType.Battlefield).size();
        if (n > ctx.maxPermanents) {
            ctx.boardLimitReached = true;
            ctx.limitNote = n + " permanents on the battlefield in game turn " + game.getPhaseHandler().getTurn();
            ctx.log(MARKER + ": " + n + " permanents on the battlefield (limit " + ctx.maxPermanents + ").");
            game.setGameOver(GameEndReason.Draw);
            return true;
        }
        return false;
    }
}
