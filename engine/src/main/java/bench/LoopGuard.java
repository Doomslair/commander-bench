package bench;

import java.util.*;

import forge.game.card.Card;
import forge.game.card.CounterType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Separates finite repeatable output from a demonstrated unbounded loop.
 *
 * Before every play the pilot chooses, the guard fingerprints the pilot's position (battlefield by name, tapped
 * state, counters and attachments; hand; mana pool; stack size; NOT life totals, graveyard or library) together
 * with a progress number (damage, removal, draws, board). If the same position recurs within one turn with more
 * progress, one loop iteration happened. Three iterations mark the loop as demonstrated: it could be repeated
 * without limit. The guard then stops it at {@code loopCap} plays of that ability per turn so the game goes on;
 * the counted value is the capped, finite part, and the result is flagged "unbounded".
 *
 * A pinger that untaps once per turn never recurs within a turn, so it stays finite repeatable output.
 */
public final class LoopGuard {
    public boolean demonstrated;
    public String loopCard;
    public int loopTurn;
    public int iterations;
    public boolean capHit;
    public String capCard;

    private final int cap;
    private int turn = -1;
    private final Map<String, Integer> playsThisTurn = new HashMap<>();
    private final Map<String, Double> positions = new HashMap<>();
    private final Set<String> blocked = new HashSet<>();
    private String lastKey;
    private String lastFp;
    private double lastProgress;
    private int stalls;

    public LoopGuard(int cap) {
        this.cap = cap;
    }

    static String key(SpellAbility sa) {
        return sa.getHostCard().getName() + "#" + sa.getHostCard().getId() + ":" + sa.getDescription();
    }

    public boolean isBlocked(int pilotTurn, SpellAbility sa) {
        rollTurn(pilotTurn);
        return blocked.contains(key(sa));
    }

    private void rollTurn(int pilotTurn) {
        if (pilotTurn != turn) {
            turn = pilotTurn;
            playsThisTurn.clear();
            positions.clear();
            blocked.clear();
            lastKey = null;
            stalls = 0;
        }
    }

    /**
     * Records that the pilot is about to play {@code sa}.
     * @return false if the play must not be made (cap reached, or the same play keeps failing without progress)
     */
    public boolean allow(int pilotTurn, SpellAbility sa, Player pilot, double progress, TrialContext ctx) {
        rollTurn(pilotTurn);
        String k = key(sa);
        if (blocked.contains(k)) {
            return false;
        }
        String fp = fingerprint(pilot);
        String posKey = k + "@" + fp;
        Double before = positions.get(posKey);
        if (before != null) {
            if (progress > before + 1e-9) {
                iterations++;
                if (!demonstrated && iterations >= 3) {
                    demonstrated = true;
                    loopCard = sa.getHostCard().getName();
                    loopTurn = pilotTurn;
                    ctx.log("[loop] Unbounded loop demonstrated with " + loopCard + ": the same position recurred "
                            + iterations + " times with more output each time. Capped at " + cap + " plays per turn.");
                }
            } else if (k.equals(lastKey) && fp.equals(lastFp) && progress <= lastProgress + 1e-9) {
                stalls++;
                if (stalls >= 2) {
                    blocked.add(k); // the play is not doing anything (could not be paid or fizzled): stop retrying it
                    return false;
                }
            }
        }
        positions.put(posKey, progress);
        int n = playsThisTurn.merge(k, 1, Integer::sum);
        if (n > cap) {
            blocked.add(k);
            if (!capHit) {
                capHit = true;
                capCard = sa.getHostCard().getName();
                ctx.log("[loop] " + capCard + " reached the cap of " + cap + " plays this turn; stopping it for this turn.");
            }
            return false;
        }
        lastKey = k;
        lastFp = fp;
        lastProgress = progress;
        return true;
    }

    static String fingerprint(Player p) {
        List<String> parts = new ArrayList<>();
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            StringBuilder sb = new StringBuilder(c.getName());
            if (c.isTapped()) {
                sb.append("[T]");
            }
            for (var e : c.getCounters().entrySet()) {
                sb.append('{').append(e.getElement()).append('=').append(e.getCount()).append('}');
            }
            if (c.getAttachedTo() != null) {
                sb.append("->").append(c.getAttachedTo().getName());
            }
            parts.add(sb.toString());
        }
        Collections.sort(parts);
        List<String> hand = new ArrayList<>();
        for (Card c : p.getCardsIn(ZoneType.Hand)) {
            hand.add(c.getName());
        }
        Collections.sort(hand);
        return String.join(",", parts) + "|H:" + String.join(",", hand) + "|M:" + p.getManaPool().toString()
                + "|S:" + p.getGame().getStack().size();
    }
}
