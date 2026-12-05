package bench;

import java.util.*;

/**
 * Small runnable proof that the Forge rules engine can be reused here (see research/FORGE_EVALUATION.md):
 *
 *  1. Forge starts headless in this JVM and reports its card coverage;
 *  2. a plain-text decklist resolves against Forge's card database, and an unknown card is reported, not dropped;
 *  3. a seeded Commander game runs with our own controllers seated: one custom pilot and three passive opponents
 *     that never act and cannot lose;
 *  4. the same seed gives the same game twice.
 */
public final class Proof {
    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        ForgeRuntime.init();
        System.out.println("[1] Forge " + ForgeRuntime.forgeVersion() + " started headless in "
                + (System.currentTimeMillis() - t0) + " ms; card scripts for " + ForgeRuntime.cardCount() + " distinct cards.");

        String list = String.join("\n",
                "Commander",
                "1 Rosheen Meanderer",
                "",
                "Deck",
                "1 Prodigal Sorcerer",
                "1 Basilisk Collar",
                "1 Sol Ring",
                "1 Lightning Bolt",
                "1 Definitely Not A Real Card",
                "48 Mountain",
                "47 Forest");
        DeckImport.Result deck = DeckImport.parse(list);
        System.out.println("[2] Decklist: commander " + deck.commanders + ", " + deck.main.size() + " main cards resolved; unsupported: "
                + deck.unsupported.stream().map(i -> "line " + i.lineNo() + " '" + i.text() + "' (" + i.reason() + ")").toList());
        deck.unsupported.clear(); // the proof continues without it; the benchmark itself refuses by default

        GoldfishConfig cfg = new GoldfishConfig();
        cfg.checkpoints = new ArrayList<>(List.of(1, 3, 5));
        cfg.mulligan = "keep7";
        var forgeDeck = DeckImport.toForgeDeck(deck);
        GameRun.Result a = GameRun.goldfish(forgeDeck, cfg, Objective.DAMAGE, 1, 42L, null);
        GameRun.Result b = GameRun.goldfish(forgeDeck, cfg, Objective.DAMAGE, 1, 42L, null);
        System.out.println("[3] Seeded game (seed 42) vs 3 passive opponents: " + a.end + " in " + a.millis + " ms; opening hand "
                + a.openingHand);
        for (var e : a.checkpoints.entrySet()) {
            System.out.println("    end of pilot turn " + e.getKey() + ": damage " + e.getValue().get("damage.total")
                    + ", usable mana " + e.getValue().get("mana.unrestricted") + ", board power " + e.getValue().get("board.power"));
        }
        System.out.println("    play log excerpt:");
        a.log.stream().filter(l -> !l.startsWith("Zone Change")).limit(40).forEach(l -> System.out.println("      " + l));
        boolean same = a.log.equals(b.log) && a.checkpoints.equals(b.checkpoints);
        if (!same) {
            for (int i = 0; i < Math.min(a.log.size(), b.log.size()); i++) {
                if (!a.log.get(i).equals(b.log.get(i))) {
                    System.out.println("    first difference at log line " + i + ":\n      A: " + a.log.get(i) + "\n      B: " + b.log.get(i));
                    break;
                }
            }
            System.out.println("    checkpoints equal: " + a.checkpoints.equals(b.checkpoints));
        }
        System.out.println("[4] Re-ran seed 42: " + (same ? "identical log and metrics" : "DIFFERENT (non-deterministic!)"));
        System.exit(same ? 0 : 1);
    }
}
