package bench;

import java.util.ArrayList;
import java.util.List;

import forge.game.GameEntity;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.staticability.StaticAbility;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * Cheap first-pass rating of a candidate play for one objective, read from the ability's Forge script
 * (API type and parameters). It only ranks candidates; the top few are then verified by simulating the play in a
 * copy of the game ({@link Steering}). Plays it does not recognise get 0 and are left to Forge's own AI.
 */
public final class Estimator {
    private Estimator() { }

    /** A rated play: the gain estimate and, for targeted abilities, the target to use. */
    public record Estimate(SpellAbility sa, double gain, GameEntity target, String why) { }

    public static Estimate estimate(SpellAbility sa, Objective o, Player pilot, Player focus) {
        Card host = sa.getHostCard();
        double gain = 0;
        GameEntity target = null;
        String why = "";

        // Permanent spells: what the permanent itself adds
        if (sa.isSpell() && host.isPermanent()) {
            switch (o) {
                case MANA: {
                    double m = permanentManaValue(host);
                    if (m > 0) {
                        gain += m;
                        why = "mana source";
                    }
                    break;
                }
                case BOARD:
                    if (host.isCreature()) {
                        gain += Math.max(0, host.getNetPower()) + 0.5 * Math.max(0, host.getNetToughness()) + 1;
                        why = "creature";
                    }
                    break;
                default:
                    break;
            }
            // engines: repeatable sources of the objective (judged from their abilities and triggers)
            double engine = engineValue(host, o);
            if (engine > 0) {
                gain += engine;
                why = why.isEmpty() ? "engine" : why + " + engine";
            }
        }

        int targetedLinks = 0;
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            ApiType api = s.getApi();
            if (api == null) {
                continue;
            }
            if (s.usesTargeting()) {
                targetedLinks++;
            }
            Pick p = rate(s, api, o, pilot, focus);
            if (p.gain > 0) {
                gain += p.gain;
                if (p.target != null && target == null) {
                    target = p.target;
                }
                why = why.isEmpty() ? p.why : why + ", " + p.why;
            }
        }
        if (targetedLinks > 1 || (sa.usesTargeting() && target == null && gain > 0 && !targetIsOptional(sa))) {
            // several targeted links, or no target picked for the root: leave the targeting to Forge's AI
            return new Estimate(sa, 0, null, "targeting left to Forge AI");
        }
        return new Estimate(sa, gain, target, why);
    }

    private static boolean targetIsOptional(SpellAbility sa) {
        TargetRestrictions tr = sa.getTargetRestrictions();
        return tr != null && tr.getMinTargets(sa.getHostCard(), sa) == 0;
    }

    private record Pick(double gain, GameEntity target, String why) {
        static final Pick NONE = new Pick(0, null, "");
    }

    private static int amount(SpellAbility s, String param, int dflt) {
        if (!s.hasParam(param)) {
            return dflt;
        }
        try {
            return AbilityUtils.calculateAmount(s.getHostCard(), s.getParam(param), s);
        } catch (RuntimeException e) {
            return dflt;
        }
    }

    private static List<GameEntity> candidates(SpellAbility s) {
        TargetRestrictions tr = s.getTargetRestrictions();
        if (tr == null) {
            return List.of();
        }
        try {
            return tr.getAllCandidates(s, false);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static Pick rate(SpellAbility s, ApiType api, Objective o, Player pilot, Player focus) {
        boolean targeted = s.usesTargeting();
        String defined = s.getParamOrDefault("Defined", "");
        switch (api) {
            case DealDamage: {
                int dmg = amount(s, "NumDmg", 0);
                if (dmg <= 0) {
                    return Pick.NONE;
                }
                if (o == Objective.DAMAGE) {
                    if (targeted) {
                        for (GameEntity e : candidates(s)) {
                            if (e instanceof Player p && p.equals(focus)) {
                                return new Pick(dmg, e, dmg + " damage to " + p.getName());
                            }
                        }
                        for (GameEntity e : candidates(s)) {
                            if (e instanceof Player p && pilot.isOpponentOf(p)) {
                                return new Pick(dmg, e, dmg + " damage to " + p.getName());
                            }
                        }
                        return Pick.NONE;
                    }
                    if (defined.contains("Opponent") || defined.contains("Player.Opponent")) {
                        int n = defined.contains("Each") || defined.equals("Player.Opponent") ? pilot.getOpponents().size() : 1;
                        return new Pick(dmg * n, null, dmg + " damage to opponents");
                    }
                    return Pick.NONE;
                }
                if (o == Objective.INTERACTION && targeted) {
                    boolean deathtouch = s.getHostCard().hasKeyword(Keyword.DEATHTOUCH);
                    Card best = null;
                    for (GameEntity e : candidates(s)) {
                        if (e instanceof Card c && c.isCreature() && pilot.isOpponentOf(c.getController())
                                && !c.hasKeyword(Keyword.INDESTRUCTIBLE)
                                && (deathtouch || dmg >= c.getNetToughness() - c.getDamage())) {
                            if (best == null || c.getNetPower() > best.getNetPower()) {
                                best = c;
                            }
                        }
                    }
                    if (best != null) {
                        return new Pick(1, best, (deathtouch ? "deathtouch " : "") + dmg + " damage kills " + best.getName());
                    }
                }
                return Pick.NONE;
            }
            case DamageAll: {
                int dmg = amount(s, "NumDmg", 0);
                if (o == Objective.DAMAGE && s.hasParam("ValidPlayers")
                        && s.getParam("ValidPlayers").contains("Opponent") || "Player".equals(s.getParam("ValidPlayers"))) {
                    return new Pick(dmg * pilot.getOpponents().size(), null, dmg + " damage to each opponent");
                }
                if (o == Objective.INTERACTION && s.hasParam("ValidCards")) {
                    int kills = 0;
                    for (Card c : oppCards(pilot, s.getParam("ValidCards"), s)) {
                        if (c.isCreature() && dmg >= c.getNetToughness()) {
                            kills++;
                        }
                    }
                    return kills > 0 ? new Pick(kills, null, "sweeper kills " + kills) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case Draw: {
                if (o != Objective.CARDS) {
                    return Pick.NONE;
                }
                if (defined.isEmpty() || defined.equals("You")) {
                    int n = amount(s, "NumCards", 1);
                    return n > 0 ? new Pick(n, null, "draw " + n) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case Dig: {
                if (o == Objective.CARDS && "Hand".equals(s.getParamOrDefault("DestinationZone", "Hand"))) {
                    return new Pick(0.7 * amount(s, "ChangeNum", 1), null, "dig to hand");
                }
                return Pick.NONE;
            }
            case ChangeZone: {
                String origin = s.getParamOrDefault("Origin", "");
                String dest = s.getParamOrDefault("Destination", "");
                String type = s.getParamOrDefault("ChangeType", "");
                if (o == Objective.MANA && origin.contains("Library") && dest.equals("Battlefield") && type.contains("Land")) {
                    return new Pick(amount(s, "ChangeNum", 1), null, "land to battlefield");
                }
                if (o == Objective.CARDS && origin.contains("Library") && dest.equals("Hand")) {
                    return new Pick(0.3, null, "tutor (card access, not a draw)");
                }
                if (o == Objective.INTERACTION && origin.contains("Battlefield") && !dest.equals("Battlefield")) {
                    if (targeted) {
                        Card best = bestOpponentPermanent(s, pilot);
                        return best != null ? new Pick(1, best, "removes " + best.getName()) : Pick.NONE;
                    }
                }
                if (o == Objective.INTERACTION && origin.contains("Hand") && (dest.equals("Graveyard") || dest.equals("Exile"))
                        && s.getParamOrDefault("DefinedPlayer", s.getParamOrDefault("Defined", "")).contains("Opponent")) {
                    return new Pick(1, null, "hand disruption");
                }
                return Pick.NONE;
            }
            case ChangeZoneAll: {
                if (o == Objective.INTERACTION && s.getParamOrDefault("Origin", "").contains("Battlefield") && s.hasParam("ChangeType")) {
                    int n = oppCards(pilot, s.getParam("ChangeType"), s).size();
                    return n > 0 ? new Pick(n, null, "mass removal of " + n) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case Destroy: {
                if (o == Objective.INTERACTION && targeted) {
                    Card best = bestOpponentPermanent(s, pilot);
                    return best != null ? new Pick(1, best, "destroys " + best.getName()) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case DestroyAll: {
                if (o == Objective.INTERACTION && s.hasParam("ValidCards")) {
                    int n = oppCards(pilot, s.getParam("ValidCards"), s).size();
                    return n > 0 ? new Pick(n, null, "destroys " + n) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case Sacrifice: {
                if (o == Objective.INTERACTION && defined.contains("Opponent")) {
                    return new Pick(pilot.getOpponents().size(), null, "edict");
                }
                return Pick.NONE;
            }
            case SacrificeAll:
                return o == Objective.INTERACTION ? new Pick(1, null, "mass sacrifice") : Pick.NONE;
            case Discard: {
                if (o == Objective.INTERACTION && (targeted || defined.contains("Opponent"))) {
                    int n = amount(s, "NumCards", 1);
                    GameEntity t = null;
                    if (targeted) {
                        for (GameEntity e : candidates(s)) {
                            if (e instanceof Player p && pilot.isOpponentOf(p)) {
                                t = e;
                                break;
                            }
                        }
                        if (t == null) {
                            return Pick.NONE;
                        }
                    }
                    int players = defined.contains("Opponent") ? pilot.getOpponents().size() : 1;
                    return new Pick(n * players, t, "discard " + n);
                }
                return Pick.NONE;
            }
            case GainControl: {
                if (o == Objective.INTERACTION && targeted) {
                    Card best = bestOpponentPermanent(s, pilot);
                    return best != null ? new Pick(1, best, "steals " + best.getName()) : Pick.NONE;
                }
                return Pick.NONE;
            }
            case Pump: {
                if (o == Objective.INTERACTION && targeted) {
                    int def = amount(s, "NumDef", 0);
                    if (def < 0) {
                        for (GameEntity e : candidates(s)) {
                            if (e instanceof Card c && c.isCreature() && pilot.isOpponentOf(c.getController())
                                    && c.getNetToughness() + def <= 0) {
                                return new Pick(1, c, "shrinks " + c.getName() + " to death");
                            }
                        }
                    }
                }
                return Pick.NONE;
            }
            case Token: {
                if (o == Objective.BOARD) {
                    return new Pick(2.5 * Math.max(1, amount(s, "TokenAmount", 1)), null, "tokens");
                }
                if (o == Objective.MANA && s.getParamOrDefault("TokenScript", "").contains("treasure")) {
                    return new Pick(0.25 * Math.max(1, amount(s, "TokenAmount", 1)), null, "treasure");
                }
                return Pick.NONE;
            }
            case PutCounter:
            case PutCounterAll:
            case PumpAll:
                return o == Objective.BOARD ? new Pick(1, null, "grows board") : Pick.NONE;
            default:
                return Pick.NONE;
        }
    }

    private static CardCollection oppCards(Player pilot, String valid, SpellAbility s) {
        CardCollection all = new CardCollection();
        for (Player op : pilot.getOpponents()) {
            all.addAll(op.getCardsIn(ZoneType.Battlefield));
        }
        try {
            return CardLists.getValidCards(all, valid, pilot, s.getHostCard(), s);
        } catch (RuntimeException e) {
            return new CardCollection();
        }
    }

    private static Card bestOpponentPermanent(SpellAbility s, Player pilot) {
        Card best = null;
        for (GameEntity e : candidates(s)) {
            if (e instanceof Card c && pilot.isOpponentOf(c.getController()) && !c.isLand()) {
                if (best == null || (c.isCreature() && !best.isCreature())) {
                    best = c;
                }
            }
        }
        return best;
    }

    static double permanentManaValue(Card host) {
        double best = 0;
        for (SpellAbility ma : host.getManaAbilities()) {
            if (ma.getPayCosts() != null && !ma.getPayCosts().hasNoManaCost()) {
                continue;
            }
            int amt;
            try {
                amt = Math.max(1, ma.amountOfManaGenerated(true));
            } catch (RuntimeException e) {
                amt = 1;
            }
            best = Math.max(best, amt);
        }
        for (StaticAbility st : host.getStaticAbilities()) {
            if (st.checkMode(forge.game.staticability.StaticAbilityMode.ReduceCost)) {
                best += 0.5;
            }
        }
        return best;
    }

    /** Repeatable output: activated or triggered abilities of the permanent that serve the objective. */
    static double engineValue(Card host, Objective o) {
        double v = 0;
        List<SpellAbility> abilities = new ArrayList<>();
        for (SpellAbility a : host.getSpellAbilities()) {
            if (a.isActivatedAbility() && !a.isManaAbility()) {
                abilities.add(a);
            }
        }
        for (Trigger t : host.getTriggers()) {
            if (t.getOverridingAbility() != null) {
                abilities.add(t.getOverridingAbility());
            }
        }
        for (SpellAbility a : abilities) {
            for (SpellAbility s = a; s != null; s = s.getSubAbility()) {
                ApiType api = s.getApi();
                if (api == null) {
                    continue;
                }
                switch (o) {
                    case DAMAGE:
                        if (api == ApiType.DealDamage || api == ApiType.DamageAll) {
                            v = Math.max(v, 0.6);
                        }
                        break;
                    case CARDS:
                        if (api == ApiType.Draw) {
                            v = Math.max(v, 0.6);
                        }
                        break;
                    case INTERACTION:
                        if (api == ApiType.Destroy || api == ApiType.DealDamage && host.hasKeyword(Keyword.DEATHTOUCH)
                                || api == ApiType.Discard || api == ApiType.Sacrifice) {
                            v = Math.max(v, 0.6);
                        }
                        break;
                    case BOARD:
                        if (api == ApiType.Token || api == ApiType.PutCounterAll) {
                            v = Math.max(v, 0.6);
                        }
                        break;
                    default:
                        break;
                }
            }
        }
        return v;
    }
}
