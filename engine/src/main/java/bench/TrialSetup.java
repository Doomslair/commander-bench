package bench;

import java.util.*;

import forge.StaticData;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.card.CounterType;
import forge.card.GamePieceType;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementHandler;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.item.PaperToken;

/**
 * Benchmark set-up, run once per game from the first controller Forge asks who goes first (before opening hands
 * are drawn): imposes the seeded library order, makes passive opponents unable to lose, places fixtures, and
 * picks the starting player.
 */
public final class TrialSetup {
    private TrialSetup() { }

    public static final String CANT_LOSE = "Benchmark fixture: this player can't lose the game";
    static final String DUMMY_TAG = "BenchDummy";

    static synchronized Player setupOnce(TrialContext ctx, Game game) {
        if (ctx.setupDone) {
            return ctx.startingPlayer;
        }
        ctx.setupDone = true;
        ctx.game = game;
        Player pilot = null;
        List<Player> passive = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p.getController() instanceof PilotController) {
                pilot = p;
            } else if (p.getController() instanceof PassiveController) {
                passive.add(p);
            }
        }
        if (pilot == null && ctx.allAiBinder != null) {
            ctx.allAiBinder.accept(game);
            ctx.startingPlayer = game.getPlayers().get(Math.max(0, ctx.startingSeat) % game.getPlayers().size());
            return ctx.startingPlayer;
        }
        if (pilot == null) {
            throw new IllegalStateException("no pilot seated");
        }
        ctx.pilot = pilot;
        if (ctx.podMode) {
            ctx.podTracker.bind(game);
        } else {
            ctx.tracker.bind(game, pilot);
        }

        if (ctx.libraryOrder != null) {
            orderLibrary(pilot, ctx.libraryOrder);
        }
        for (Player o : passive) {
            addCantLose(o);
        }
        if (!ctx.config.startingBattlefield.isEmpty()) {
            placeFixture(ctx, pilot);
        }
        if (ctx.placeDummies) {
            int n = refillDummies(ctx);
            ctx.log("[fixture] Placed " + n + " inert target(s) on opponents' side (interaction run fixture).");
        }
        ctx.startingPlayer = ctx.startingSeat < 0 ? pilot : game.getPlayers().get(ctx.startingSeat % game.getPlayers().size());
        return ctx.startingPlayer;
    }

    /** Puts the pilot's library in the given order (top first), using the card objects Forge already created. */
    static void orderLibrary(Player pilot, List<String> order) {
        Map<String, Deque<Card>> byName = new HashMap<>();
        for (Card c : pilot.getCardsIn(ZoneType.Library)) {
            byName.computeIfAbsent(c.getName(), k -> new ArrayDeque<>()).add(c);
        }
        for (Deque<Card> d : byName.values()) {
            List<Card> l = new ArrayList<>(d);
            l.sort(Comparator.comparingInt(Card::getId));
            d.clear();
            d.addAll(l);
        }
        List<Card> ordered = new ArrayList<>();
        for (String n : order) {
            Deque<Card> d = byName.get(n);
            if (d != null && !d.isEmpty()) {
                ordered.add(d.poll());
            }
        }
        for (Deque<Card> d : byName.values()) { // anything not named in the order keeps its place at the bottom
            ordered.addAll(d);
        }
        pilot.getZone(ZoneType.Library).setCards(ordered);
    }

    static void addCantLose(Player p) {
        Game game = p.getGame();
        Card eff = new Card(game.nextCardId(), game);
        eff.setOwner(p);
        eff.setName(CANT_LOSE);
        eff.setGamePieceType(GamePieceType.EFFECT);
        eff.setImageKey("t:effect");
        ReplacementEffect re = ReplacementHandler.parseReplacement(
                "Event$ GameLoss | ActiveZones$ Command | ValidPlayer$ You | Layer$ CantHappen | Description$ You can't lose the game.",
                eff, true);
        eff.addReplacementEffect(re);
        p.getZone(ZoneType.Command).add(eff);
    }

    /** Test fixture: "Name", "Name{P1P1=2}", "Name->Other Name" (attach), combinable. */
    static void placeFixture(TrialContext ctx, Player pilot) {
        Game game = pilot.getGame();
        Map<String, Card> placed = new LinkedHashMap<>();
        List<String[]> attachments = new ArrayList<>();
        for (String spec : ctx.config.startingBattlefield) {
            String s = spec.trim();
            String attachTo = null;
            int arrow = s.indexOf("->");
            if (arrow >= 0) {
                attachTo = s.substring(arrow + 2).trim();
                s = s.substring(0, arrow).trim();
            }
            Map<String, Integer> counters = new LinkedHashMap<>();
            int brace = s.indexOf('{');
            if (brace >= 0) {
                for (String kv : s.substring(brace + 1, s.indexOf('}')).split(",")) {
                    String[] p = kv.split("=");
                    counters.put(p[0].trim(), Integer.parseInt(p[1].trim()));
                }
                s = s.substring(0, brace).trim();
            }
            PaperCard pc = StaticData.instance().getCommonCards().getCard(s);
            if (pc == null) {
                throw new IllegalArgumentException("fixture card not found: " + s);
            }
            Card c = Card.fromPaperCard(pc, pilot);
            game.getAction().moveTo(ZoneType.Battlefield, c, null, null);
            c.setSickness(false);
            for (Map.Entry<String, Integer> e : counters.entrySet()) {
                c.addCounterInternal(CounterType.getType(e.getKey()), e.getValue(), pilot, false, null, null);
            }
            placed.put(s, c);
            if (attachTo != null) {
                attachments.add(new String[] {s, attachTo});
            }
        }
        for (String[] a : attachments) {
            Card att = placed.get(a[0]);
            Card host = placed.get(a[1]);
            if (att != null && host != null) {
                att.attachToEntity(host, null, true);
            }
        }
        ctx.log("[fixture] Test fixture on pilot's battlefield: " + String.join(", ", ctx.config.startingBattlefield));
    }

    /** Tops each passive opponent's inert targets back up to the configured fixture. Returns how many were added. */
    static int refillDummies(TrialContext ctx) {
        GoldfishConfig.Dummies d = ctx.config.dummies;
        int added = 0;
        for (Player o : ctx.pilot.getOpponents()) {
            if (!(o.getController() instanceof PassiveController)) {
                continue;
            }
            int creatures = 0;
            int artifacts = 0;
            int enchantments = 0;
            for (Card c : o.getCardsIn(ZoneType.Battlefield)) {
                if (!c.hasSVar(DUMMY_TAG)) {
                    continue;
                }
                if (c.isCreature()) {
                    creatures++;
                } else if (c.isArtifact()) {
                    artifacts++;
                } else if (c.isEnchantment()) {
                    enchantments++;
                }
            }
            for (int i = creatures; i < d.creatures; i++) {
                added += dummy(o, "c_2_2_homunculus", "Target Dummy", d.power, d.toughness, null);
            }
            for (int i = artifacts; i < d.artifacts; i++) {
                added += dummy(o, "scrap", "Dummy Artifact", -1, -1, null);
            }
            for (int i = enchantments; i < d.enchantments; i++) {
                added += dummy(o, "scrap", "Dummy Enchantment", -1, -1, "Enchantment");
            }
        }
        return added;
    }

    private static int dummy(Player owner, String script, String name, int power, int toughness, String retype) {
        PaperToken tok = StaticData.instance().getAllTokens().getToken(script);
        if (tok == null) {
            return 0;
        }
        Game game = owner.getGame();
        Card c = CardFactory.getCard(tok, owner, game);
        c.setName(name);
        if (power >= 0) {
            c.setBasePower(power);
            c.setBaseToughness(toughness);
        }
        if (retype != null) {
            c.getCurrentState().setType(forge.card.CardType.parse(retype, false));
        }
        c.setSVar(DUMMY_TAG, "True");
        game.getAction().moveTo(ZoneType.Battlefield, c, null, null);
        c.setSickness(false);
        return 1;
    }
}
