package bench;

import java.util.ArrayList;
import java.util.List;

/** Metric catalogue: which run each metric is reported from, and how to read it. */
public final class Metrics {
    private Metrics() { }

    public record Def(String key, String label, String objective, boolean cumulative, boolean primary, String help) { }

    public static final List<Def> ALL = new ArrayList<>();

    private static void add(String key, String label, Objective o, boolean cumulative, boolean primary, String help) {
        ALL.add(new Def(key, label, o.key(), cumulative, primary, help));
    }

    static {
        add("damage.total", "Player damage", Objective.DAMAGE, true, true,
                "Unblocked combat damage plus direct damage dealt to opponents, cumulative.");
        add("damage.combat", "  combat", Objective.DAMAGE, true, false, "Combat damage to opponents.");
        add("damage.noncombat", "  direct (non-combat)", Objective.DAMAGE, true, false, "Burn, pings and other non-combat damage to opponents.");
        add("damage.maxSingleOpponent", "  to the most-damaged opponent", Objective.DAMAGE, true, false,
                "Damage to the single opponent that took the most. Combat and single-target burn focus one opponent.");
        add("lifeloss.nonDamage", "Life loss that is not damage", Objective.DAMAGE, true, false,
                "Drain/'loses life' effects. Not counted as player damage. Approximate (opponents' total life lost minus damage).");
        add("poison.total", "Poison counters", Objective.DAMAGE, true, false, "Poison counters on opponents (infect/toxic/poisonous). Not counted as player damage.");

        add("mana.unrestricted", "Usable mana", Objective.MANA, false, true,
                "Mana the pilot could make next turn: best repeatable mana ability of each permanent, output usable on anything.");
        add("mana.restricted", "  restricted mana", Objective.MANA, false, false,
                "Mana that can only be spent on some things ('spend this mana only on ...'). Separate from usable mana.");
        add("mana.costReduction", "  cost reduction per qualifying spell", Objective.MANA, false, false,
                "Sum of generic cost reductions from the pilot's cost reducers. Applies only to qualifying spells.");
        add("mana.oneShot", "  one-shot mana (Treasure etc.)", Objective.MANA, false, false,
                "Mana from abilities that sacrifice their source; available once, not every turn.");
        add("mana.lands", "  lands on battlefield", Objective.MANA, false, false, "Lands the pilot controls.");

        add("cards.extraDraws", "Cards drawn beyond the normal draw", Objective.CARDS, true, true,
                "All draws minus one per draw step, cumulative.");
        add("cards.totalDraws", "  all draws", Objective.CARDS, true, false, "Every card drawn, including the normal draw step draw.");
        add("cards.tutoredToHand", "  other access: tutored to hand", Objective.CARDS, true, false,
                "Library to hand without drawing (tutors, 'reveal ... put into your hand').");
        add("cards.castFromOtherZones", "  other access: cast from exile/library/graveyard", Objective.CARDS, true, false,
                "Spells cast from zones other than hand and command zone (impulse draw, flashback, top of library).");
        add("cards.graveyardToHand", "  other access: graveyard to hand", Objective.CARDS, true, false, "Regrowth effects.");

        add("interaction.total", "Interaction", Objective.INTERACTION, true, true,
                "Creatures removed + noncreature permanents removed + permanents disabled + stolen + cards opponents discarded.");
        add("interaction.creaturesRemoved", "  creatures removed", Objective.INTERACTION, true, false,
                "Opponent creatures that left the battlefield (destroyed, exiled, bounced, sacrificed, died).");
        add("interaction.noncreatureRemoved", "  noncreature permanents removed", Objective.INTERACTION, true, false,
                "Opponent artifacts/enchantments/other nonland permanents that left the battlefield.");
        add("interaction.permanentsDisabled", "  permanents disabled (at checkpoint)", Objective.INTERACTION, false, false,
                "Opponent creatures that can neither attack nor block, or are tapped and do not untap, at the checkpoint.");
        add("interaction.permanentsStolen", "  permanents stolen (at checkpoint)", Objective.INTERACTION, false, false,
                "Opponent-owned permanents the pilot controls at the checkpoint.");
        add("interaction.opponentDiscards", "  cards opponents discarded", Objective.INTERACTION, true, false,
                "Cards leaving opponents' hands to graveyard/exile because of the pilot (their own cleanup discard excluded).");
        add("denial.landsRemoved", "Resource denial: lands removed", Objective.INTERACTION, true, false,
                "Opponent lands removed. Kept separate from interaction. Passive opponents control no lands unless fixtures add them, so this is usually 0.");
        add("denial.cardsMilled", "Resource denial: cards milled", Objective.INTERACTION, true, false,
                "Opponent library cards put into graveyard/exile. Kept separate from interaction.");

        add("board.power", "Total power", Objective.BOARD, false, true, "Sum of power of the pilot's creatures at the checkpoint.");
        add("board.creatures", "Creature count", Objective.BOARD, false, false, "Creatures the pilot controls at the checkpoint.");
        add("board.toughness", "Total toughness", Objective.BOARD, false, false, "Sum of toughness of the pilot's creatures at the checkpoint.");
    }

    public static List<Def> forObjective(String objective) {
        return ALL.stream().filter(d -> d.objective().equals(objective)).toList();
    }
}
