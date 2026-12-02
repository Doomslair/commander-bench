package bench;

import java.util.ArrayList;
import java.util.List;

/** Settings of a precon pod benchmark. Field names are the JSON API. */
public class PodConfig {
    public int trials = 100;
    public long baseSeed = 1;
    /** Precon opponents per pod: 2 (three-player pod) or 3 (four-player pod). Distinct decks within a pod. */
    public int opponents = 2;
    /**
     * Optional filter on Forge's official Commander precon list: case-insensitive substrings of the deck title
     * (e.g. "[C20]", "2023"). Empty = all precons Forge ships.
     */
    public List<String> poolFilter = new ArrayList<>();
    /** Pilot rules for the deck under test. */
    public PilotPolicy pilot = defaultPilot();
    /** Forge AI profile used by the precon opponents. */
    public String opponentProfile = "Default";
    /** Pilot turns at which life, damage dealt and board are recorded. */
    public List<Integer> checkpoints = new ArrayList<>(List.of(1, 3, 5, 10, 20));
    public int gameTimeoutSeconds = 240;
    public int threads = 1;
    public boolean keepLogs = true;
    public String commander;

    static PilotPolicy defaultPilot() {
        PilotPolicy p = new PilotPolicy();
        p.alwaysAttack = false; // real opponents block and swing back: Forge's attack AI decides
        p.preferPingOverAttack = true;
        return p;
    }

    public void validate() {
        if (trials < 1 || trials > 2000) {
            throw new IllegalArgumentException("trials must be 1..2000");
        }
        if (opponents < 2 || opponents > 3) {
            throw new IllegalArgumentException("opponents must be 2 or 3");
        }
        if (pilot == null) {
            pilot = defaultPilot();
        }
        checkpoints.sort(Integer::compare);
        threads = Math.max(1, Math.min(threads, 16));
    }
}
