package bench;

import java.util.*;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.card.CardView;
import forge.game.event.*;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

/**
 * Listens to the real game's event bus and keeps the cumulative counters; takes a checkpoint snapshot (cumulative
 * counters + state metrics) after each of the pilot's checkpoint turns, and ends the game after the last one.
 *
 * Attribution rule: opponents are passive and control only inert fixtures, so every opponent permanent that leaves
 * the battlefield, every opponent card leaving hand or library (outside the opponent's own cleanup discard), and
 * all damage to opponents is caused by the pilot.
 */
public final class MetricsTracker {
    private final TrialContext ctx;
    private Player pilot;
    private final Set<Integer> opponentIds = new HashSet<>();

    // cumulative counters
    int damageCombat;
    int damageNoncombat;
    int damageInfect;
    final Map<Integer, Integer> damageByOpponent = new HashMap<>();
    int draws;
    int drawStepBaseline;
    int libraryToHand;
    int castFromOtherZones;
    int graveyardToHand;
    int creaturesRemoved;
    int noncreatureRemoved;
    int landsRemoved;
    int opponentDiscards;
    int opponentMilled;

    // bookkeeping
    private int lastDrawnThisTurn;
    private int drawsThisDrawStep;
    private PhaseType phase;
    private PlayerView phasePlayer;
    private PlayerView lastTurnOwner;
    private int pilotTurn;
    private boolean pilotDrawStepCounted;

    final TreeMap<Integer, Map<String, Double>> checkpoints = new TreeMap<>();

    MetricsTracker(TrialContext ctx) {
        this.ctx = ctx;
    }

    void bind(Game game, Player pilot) {
        this.pilot = pilot;
        for (Player o : pilot.getOpponents()) {
            opponentIds.add(o.getId());
        }
        game.subscribeToEvents(this);
    }

    int pilotTurn() {
        return pilotTurn;
    }

    /** Monotone-ish progress number used by the loop guard (any objective's output counts). */
    double progress() {
        Player p = pilot != null ? pilot : ctx.pilot;
        if (p == null) {
            return 0;
        }
        pollDraws();
        int[] b = StateMetrics.board(p);
        return damageCombat + damageNoncombat + damageInfect + StateMetrics.opponentLifeLost(p)
                + creaturesRemoved + noncreatureRemoved + landsRemoved + opponentDiscards + opponentMilled
                + draws + libraryToHand + b[0] + b[1] + b[2];
    }

    private boolean isPilot(PlayerView pv) {
        return pv != null && pilot != null && pv.getId() == pilot.getId();
    }

    private boolean isOpponent(PlayerView pv) {
        return pv != null && opponentIds.contains(pv.getId());
    }

    private void pollDraws() {
        if (pilot == null) {
            return;
        }
        int now = pilot.getNumDrawnThisTurn();
        if (now < lastDrawnThisTurn) {
            lastDrawnThisTurn = 0;
        }
        int delta = now - lastDrawnThisTurn;
        if (delta > 0) {
            draws += delta;
            if (phase == PhaseType.DRAW && isPilot(phasePlayer)) {
                drawsThisDrawStep += delta;
                if (!pilotDrawStepCounted) {
                    drawStepBaseline++; // the one normal draw of this draw step
                    pilotDrawStepCounted = true;
                }
            }
        }
        lastDrawnThisTurn = now;
    }

    @Subscribe
    public void onEvent(GameEvent ev) {
        try {
            pollDraws();
            if (ev instanceof GameEventPlayerDamaged d) {
                onDamage(d);
            } else if (ev instanceof GameEventCardChangeZone z) {
                onZone(z);
            } else if (ev instanceof GameEventTurnPhase tp) {
                phase = tp.phase();
                phasePlayer = tp.playerTurn();
                if (phase == PhaseType.DRAW && isPilot(phasePlayer)) {
                    pilotDrawStepCounted = false;
                    drawsThisDrawStep = 0;
                }
            } else if (ev instanceof GameEventTurnBegan tb) {
                onTurnBegan(tb);
            }
        } catch (RuntimeException e) {
            ctx.note("metrics error: " + e);
        }
    }

    private void onDamage(GameEventPlayerDamaged d) {
        if (!isOpponent(d.target())) {
            return;
        }
        if (d.infect()) {
            damageInfect += d.amount();
            return;
        }
        if (d.combat()) {
            damageCombat += d.amount();
        } else {
            damageNoncombat += d.amount();
        }
        damageByOpponent.merge(d.target().getId(), d.amount(), Integer::sum);
    }

    private void onZone(GameEventCardChangeZone z) {
        CardView card = z.card();
        if (card == null || z.from() == null || z.to() == null) {
            return;
        }
        ZoneType from = z.from().zoneType();
        ZoneType to = z.to().zoneType();
        if (from == to) {
            return;
        }
        PlayerView owner = card.getOwner();
        PlayerView fromPlayer = z.from().player();
        if (pilotTurn == 0) {
            return; // opening hands and mulligans are not card access
        }
        if (isPilot(owner)) {
            if (from == ZoneType.Library && to == ZoneType.Hand) {
                libraryToHand++;
            } else if (from == ZoneType.Graveyard && to == ZoneType.Hand) {
                graveyardToHand++;
            } else if (to == ZoneType.Stack && (from == ZoneType.Exile || from == ZoneType.Library || from == ZoneType.Graveyard)) {
                castFromOtherZones++;
            }
            return;
        }
        if (!isOpponent(fromPlayer) && !isOpponent(owner)) {
            return;
        }
        if (from == ZoneType.Battlefield) {
            boolean land = card.getCurrentState() != null && card.getCurrentState().getType().isLand();
            boolean creature = card.getCurrentState() != null && card.getCurrentState().getType().isCreature();
            if (creature) {
                creaturesRemoved++;
            } else if (land) {
                landsRemoved++;
            } else {
                noncreatureRemoved++;
            }
        } else if (from == ZoneType.Hand && (to == ZoneType.Graveyard || to == ZoneType.Exile)) {
            boolean ownCleanup = phase == PhaseType.CLEANUP && phasePlayer != null && owner != null
                    && phasePlayer.getId() == owner.getId();
            if (!ownCleanup) {
                opponentDiscards++;
            }
        } else if (from == ZoneType.Library && (to == ZoneType.Graveyard || to == ZoneType.Exile)) {
            opponentMilled++;
        }
    }

    private void onTurnBegan(GameEventTurnBegan tb) {
        if (isPilot(lastTurnOwner)) {
            // the pilot's turn number pilotTurn just finished (cleanup included)
            if (ctx.config.checkpoints.contains(pilotTurn)) {
                snapshot(pilotTurn);
            }
            if (pilotTurn >= ctx.config.lastCheckpoint()) {
                ctx.finishedNormally = true;
                pilot.getGame().setGameOver(GameEndReason.Draw);
                return;
            }
        }
        lastTurnOwner = tb.turnOwner();
        if (isPilot(tb.turnOwner())) {
            pilotTurn++;
            if (pilotTurn == 1) {
                ctx.captureOpening();
            }
            ctx.log("=== Pilot turn " + pilotTurn + " (game turn " + tb.turnNumber() + ") ===");
        }
    }

    /** Called when the game ended before the last checkpoint: carry the final state to the remaining checkpoints. */
    void finishEarly() {
        pollDraws();
        for (int cp : ctx.config.checkpoints) {
            if (!checkpoints.containsKey(cp) && cp >= pilotTurn) {
                snapshot(cp);
            }
        }
    }

    void snapshot(int turn) {
        Map<String, Double> m = new LinkedHashMap<>();
        int total = damageCombat + damageNoncombat;
        m.put("damage.total", (double) total);
        m.put("damage.combat", (double) damageCombat);
        m.put("damage.noncombat", (double) damageNoncombat);
        m.put("damage.maxSingleOpponent", (double) damageByOpponent.values().stream().mapToInt(i -> i).max().orElse(0));
        int lifeLost = StateMetrics.opponentLifeLost(pilot);
        m.put("lifeloss.nonDamage", (double) Math.max(0, lifeLost - total));
        int poison = 0;
        for (Player o : pilot.getOpponents()) {
            poison += o.getPoisonCounters();
        }
        m.put("poison.total", (double) poison);

        StateMetrics.Mana mana = StateMetrics.mana(pilot);
        m.put("mana.unrestricted", (double) mana.unrestricted);
        m.put("mana.restricted", (double) mana.restricted);
        m.put("mana.costReduction", (double) mana.costReduction);
        m.put("mana.oneShot", (double) mana.oneShot);
        m.put("mana.lands", (double) pilot.getLandsInPlay().size());

        m.put("cards.totalDraws", (double) draws);
        m.put("cards.extraDraws", (double) Math.max(0, draws - drawStepBaseline));
        m.put("cards.tutoredToHand", (double) Math.max(0, libraryToHand - draws));
        m.put("cards.castFromOtherZones", (double) castFromOtherZones);
        m.put("cards.graveyardToHand", (double) graveyardToHand);

        int disabled = StateMetrics.disabled(pilot);
        int stolen = StateMetrics.stolen(pilot);
        m.put("interaction.creaturesRemoved", (double) creaturesRemoved);
        m.put("interaction.noncreatureRemoved", (double) noncreatureRemoved);
        m.put("interaction.permanentsDisabled", (double) disabled);
        m.put("interaction.permanentsStolen", (double) stolen);
        m.put("interaction.opponentDiscards", (double) opponentDiscards);
        m.put("interaction.total", (double) (creaturesRemoved + noncreatureRemoved + disabled + stolen + opponentDiscards));
        m.put("denial.landsRemoved", (double) landsRemoved);
        m.put("denial.cardsMilled", (double) opponentMilled);

        int[] b = StateMetrics.board(pilot);
        m.put("board.creatures", (double) b[0]);
        m.put("board.power", (double) b[1]);
        m.put("board.toughness", (double) b[2]);

        m.put("pilot.life", (double) pilot.getLife());
        m.put("loop.demonstrated", ctx.loop.demonstrated ? 1.0 : 0.0);
        checkpoints.put(turn, m);
        ctx.log("--- checkpoint: end of pilot turn " + turn + ": damage " + total + ", mana " + mana.unrestricted
                + (mana.restricted > 0 ? " (+" + mana.restricted + " restricted)" : "")
                + ", extra draws " + Math.max(0, draws - drawStepBaseline)
                + ", interaction " + (creaturesRemoved + noncreatureRemoved + disabled + stolen + opponentDiscards)
                + ", board " + b[0] + " creatures " + b[1] + "/" + b[2] + " ---");
    }
}
