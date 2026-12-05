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
    /**
     * Turn limit: a game still going after this many rounds (rounds x players at the start, counted in game turns)
     * ends as "turn limit". This is the normal stopping rule and is deterministic.
     */
    public int maxRounds = 25;
    /** Wall-clock safety net per game; a game stopped by it is reported as a timeout (its end point depends on load). */
    public int gameTimeoutSeconds = 1800;
    public int threads = 1;
    public boolean keepLogs = true;
    public String commander;
    /** See {@link GoldfishConfig#aiPlaysFlaggedCards}; applies to every seat. */
    public boolean aiPlaysFlaggedCards = true;
    /** See {@link GoldfishConfig#aiEngines}. */
    public boolean aiEngines = GoldfishConfig.onByDefault("bench.engines");
    /** See {@link GoldfishConfig#aiComboTargeting}. */
    public boolean aiComboTargeting = GoldfishConfig.onByDefault("bench.comboTargeting");
    /** See {@link GoldfishConfig#aiSurePlays}. */
    public boolean aiSurePlays = Boolean.getBoolean("bench.surePlays");
    /** See {@link GoldfishConfig#aiComboAssembly}. */
    public boolean aiComboAssembly = Boolean.getBoolean("bench.comboAssembly");
    /** See {@link GoldfishConfig#aiDeckKnowledge}. */
    public boolean aiDeckKnowledge = GoldfishConfig.onByDefault("bench.deckKnowledge");
    /** See {@link GoldfishConfig#aiMultiplayerWipes}. */
    public boolean aiMultiplayerWipes = GoldfishConfig.onByDefault("bench.multiplayerWipes");
    /** See {@link GoldfishConfig#aiTokenFodder}. */
    public boolean aiTokenFodder = GoldfishConfig.onByDefault("bench.tokenFodder");
    /** See {@link GoldfishConfig#aiOptionalSubs}. */
    public boolean aiOptionalSubs = GoldfishConfig.onByDefault("bench.optionalSubs");
    /** See {@link GoldfishConfig#aiLifeX}. */
    public boolean aiLifeX = GoldfishConfig.onByDefault("bench.lifeX");
    /** See {@link GoldfishConfig#aiHarmlessEtb}. */
    public boolean aiHarmlessEtb = GoldfishConfig.onByDefault("bench.harmlessEtb");
    /** See {@link GoldfishConfig#aiRepeatModes}. */
    public boolean aiRepeatModes = GoldfishConfig.onByDefault("bench.repeatModes");
    /** See {@link GoldfishConfig#aiMadnessPlays}. */
    public boolean aiMadnessPlays = GoldfishConfig.onByDefault("bench.madnessPlays");
    /** See {@link GoldfishConfig#aiFreeTriggers}. */
    public boolean aiFreeTriggers = GoldfishConfig.onByDefault("bench.freeTriggers");
    /** See {@link GoldfishConfig#aiSharedDraw}. */
    public boolean aiSharedDraw = GoldfishConfig.onByDefault("bench.sharedDraw");
    /** See {@link GoldfishConfig#aiUpToTargets}. */
    public boolean aiUpToTargets = GoldfishConfig.onByDefault("bench.upToTargets");
    /** See {@link GoldfishConfig#aiAttachCreated}. */
    public boolean aiAttachCreated = GoldfishConfig.onByDefault("bench.attachCreated");
    /** See {@link GoldfishConfig#aiLandfallLands}. */
    public boolean aiLandfallLands = GoldfishConfig.onByDefault("bench.landfallLands");
    /** See {@link GoldfishConfig#aiOpenDefender}. */
    public boolean aiOpenDefender = GoldfishConfig.onByDefault("bench.openDefender");
    /** See {@link GoldfishConfig#aiThresholds}. */
    public boolean aiThresholds = GoldfishConfig.onByDefault("bench.thresholds");
    /** See {@link GoldfishConfig#aiTapAbilityValue}. */
    public boolean aiTapAbilityValue = GoldfishConfig.onByDefault("bench.tapAbilityValue");
    /** See {@link GoldfishConfig#aiTriggerTargets}. */
    public boolean aiTriggerTargets = GoldfishConfig.onByDefault("bench.triggerTargets");
    /** See {@link GoldfishConfig#aiCostBenefits}. */
    public boolean aiCostBenefits = GoldfishConfig.onByDefault("bench.costBenefits");
    /** See {@link GoldfishConfig#aiSequencing}. */
    public boolean aiSequencing = GoldfishConfig.onByDefault("bench.sequencing");
    /** See {@link GoldfishConfig#aiEngineCoverage}. */
    public boolean aiEngineCoverage = GoldfishConfig.onByDefault("bench.engineCoverage");
    /** See {@link GoldfishConfig#aiComboPieces}. */
    public boolean aiComboPieces = GoldfishConfig.onByDefault("bench.comboPieces");
    /** See {@link GoldfishConfig#aiDamageAnyOpponent}. */
    public boolean aiDamageAnyOpponent = GoldfishConfig.onByDefault("bench.damageAnyOpponent");
    /**
     * Recorded by the run, not set: what every AI seat knew of the decks ("open decklists; Forge catalogue ... +
     * Commander Spellbook 7.4.4 (export ...)"), or "none" with deck knowledge off.
     */
    public String aiInformationAccess;
    /** See {@link GoldfishConfig#aiSearch}; applies to every seat. Not reproducible. */
    public boolean aiSearch = false;
    /** Stop request from the caller (not saved with results). */
    public transient Cancel cancel;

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
