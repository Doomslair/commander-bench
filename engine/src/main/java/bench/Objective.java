package bench;

import java.util.Locale;

/** What the pilot steers toward in one objective run. Each objective is a separate game from the same opening. */
public enum Objective {
    DAMAGE("damage.total", "Player damage"),
    MANA("mana.unrestricted", "Usable mana"),
    CARDS("cards.extraDraws", "Extra cards drawn"),
    INTERACTION("interaction.total", "Interaction"),
    BOARD("board.power", "Board");

    /** The metric the "best found" search maximises at each checkpoint. */
    public final String primaryMetric;
    public final String label;

    Objective(String primaryMetric, String label) {
        this.primaryMetric = primaryMetric;
        this.label = label;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Objective parse(String s) {
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown objective '" + s + "' (damage, mana, cards, interaction, board)");
        }
    }
}
