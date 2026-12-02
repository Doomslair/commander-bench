package bench;

import java.util.Locale;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.combat.CombatUtil;
import forge.game.cost.Cost;
import forge.game.cost.CostSacrifice;
import forge.game.player.Player;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.zone.ZoneType;

/**
 * Metrics read from a game state (the real game at a checkpoint, or a simulated copy when the pilot compares
 * candidate plays). Event-based, cumulative metrics live in {@link MetricsTracker}.
 */
public final class StateMetrics {
    private StateMetrics() { }

    /** Mana the pilot could make on its next turn from permanents it controls (after untapping). */
    public static final class Mana {
        /** Best repeatable mana ability per permanent, output usable on anything. */
        public int unrestricted;
        /** Best repeatable mana ability per permanent whose output is restricted ("spend only on ..."). */
        public int restricted;
        /** Generic cost reduction per qualifying spell, summed over cost reducers. */
        public int costReduction;
        /** Mana from abilities that sacrifice their source (Treasure and the like): available once. */
        public int oneShot;
        public int sources;
    }

    public static Mana mana(Player p) {
        Mana m = new Mana();
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            int bestFree = 0;
            int bestRestricted = 0;
            int bestOneShot = 0;
            for (SpellAbility ma : c.getManaAbilities()) {
                Cost cost = ma.getPayCosts();
                if (cost != null && !cost.hasNoManaCost()) {
                    continue; // filters and "{2},{T}: add ..." converters are not counted (see assumptions)
                }
                AbilityManaPart mp = ma.getManaPart();
                if (mp == null) {
                    continue;
                }
                int amount;
                try {
                    amount = Math.max(0, ma.amountOfManaGenerated(true));
                } catch (RuntimeException e) {
                    amount = 1;
                }
                if (amount == 0) {
                    continue;
                }
                boolean sac = cost != null && cost.hasSpecificCostType(CostSacrifice.class);
                boolean restricted = (mp.getManaRestrictions() != null && !mp.getManaRestrictions().isEmpty())
                        || (mp.getExtraManaRestriction() != null && !mp.getExtraManaRestriction().isEmpty());
                if (sac) {
                    bestOneShot = Math.max(bestOneShot, amount);
                } else if (restricted) {
                    bestRestricted = Math.max(bestRestricted, amount);
                } else {
                    bestFree = Math.max(bestFree, amount);
                }
            }
            if (bestFree > 0) {
                m.unrestricted += bestFree;
                m.sources++;
            } else if (bestRestricted > 0) {
                m.restricted += bestRestricted;
                m.sources++;
            }
            m.oneShot += bestOneShot;
            for (StaticAbility st : c.getStaticAbilities()) {
                if (st.checkMode(forge.game.staticability.StaticAbilityMode.ReduceCost) && "You".equals(st.getParamOrDefault("Activator", "You"))) {
                    String amt = st.getParamOrDefault("Amount", "1");
                    int v;
                    try {
                        v = Integer.parseInt(amt.trim());
                    } catch (NumberFormatException e) {
                        v = 1;
                    }
                    m.costReduction += Math.max(0, v);
                }
            }
        }
        return m;
    }

    public static int[] board(Player p) {
        int count = 0;
        int power = 0;
        int toughness = 0;
        for (Card c : p.getCreaturesInPlay()) {
            count++;
            power += Math.max(0, c.getNetPower());
            toughness += Math.max(0, c.getNetToughness());
        }
        return new int[] {count, power, toughness};
    }

    /** Opponent creatures that can neither attack nor block, or are tapped and will not untap. */
    public static int disabled(Player pilot) {
        int n = 0;
        for (Player o : pilot.getOpponents()) {
            for (Card c : o.getCreaturesInPlay()) {
                if (isDisabled(c)) {
                    n++;
                }
            }
        }
        return n;
    }

    static boolean isDisabled(Card c) {
        try {
            boolean cantBlock = !CombatUtil.canBlock(c, true);
            boolean cantAttack = c.hasKeyword("CARDNAME can't attack.") || c.hasKeyword("CARDNAME can't attack or block.")
                    || !CombatUtil.canAttack(c);
            if (cantBlock && cantAttack) {
                return true;
            }
            return c.isTapped() && c.hasKeyword("CARDNAME doesn't untap during your untap step.");
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Opponent permanents the pilot controls (stolen). */
    public static int stolen(Player pilot) {
        int n = 0;
        for (Card c : pilot.getCardsIn(ZoneType.Battlefield)) {
            if (c.getOwner() != null && !c.getOwner().equals(pilot)) {
                n++;
            }
        }
        return n;
    }

    public static int opponentNonlandPermanents(Player pilot) {
        int n = 0;
        for (Player o : pilot.getOpponents()) {
            CardCollectionView bf = o.getCardsIn(ZoneType.Battlefield);
            for (Card c : bf) {
                if (!c.isLand() && !c.isEmblem() && !c.isImmutable()) {
                    n++;
                }
            }
        }
        return n;
    }

    public static int opponentLifeLost(Player pilot) {
        int n = 0;
        for (Player o : pilot.getOpponents()) {
            n += o.getStartingLife() - o.getLife();
        }
        return n;
    }

    /**
     * Score used only to rank candidate plays for one objective (the pilot compares the score before and after a
     * play in a simulated copy). Reported metrics come from {@link MetricsTracker}, not from this.
     */
    public static double objectiveScore(Objective o, Game g, Player pilot) {
        switch (o) {
            case DAMAGE: {
                // Minus total opponent life: only differences are used, and Forge's simulation copy does not keep
                // the Commander starting life, so "starting life - life" would be wrong inside the copy.
                double s = 0;
                for (Player opp : pilot.getOpponents()) {
                    s -= opp.getLife();
                }
                return s;
            }
            case MANA: {
                Mana m = mana(pilot);
                return m.unrestricted + 0.5 * m.restricted + 0.5 * m.costReduction + 0.25 * m.oneShot;
            }
            case CARDS:
                return pilot.getNumDrawnThisTurn() + 0.25 * pilot.getCardsIn(ZoneType.Hand).size();
            case INTERACTION: {
                int hands = 0;
                for (Player op : pilot.getOpponents()) {
                    hands += op.getCardsIn(ZoneType.Hand).size();
                }
                return disabled(pilot) + stolen(pilot) - opponentNonlandPermanents(pilot) - hands;
            }
            case BOARD: {
                int[] b = board(pilot);
                return b[1] + 0.5 * b[2] + b[0];
            }
            default:
                return 0;
        }
    }

    public static String lower(Object o) {
        return String.valueOf(o).toLowerCase(Locale.ROOT);
    }
}
