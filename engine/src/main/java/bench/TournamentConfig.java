package bench;

import java.util.ArrayList;
import java.util.List;

/** Settings of a tournament. Field names are the JSON format of result.json. */
public class TournamentConfig {
    /** Every recorded game seed is derived from this (see TournamentRunner seeds). */
    public long baseSeed = 1;
    /**
     * Most qualification pods to play. When every 4-deck combination fits (C(n,4) <= this), the qualification is
     * exhaustive; otherwise a balanced sample of this many pods is played (rounded down so every deck plays the same
     * number of pods).
     */
    public int maxQualificationPods = 1820;
    /** Games per semifinal pod and in the final: seats rotate each game, so 4 = every deck sits in every seat once. */
    public int playoffGames = 4;
    /** A game with no winner after this many rounds ends at the turn limit; survivors are ranked by life. Zero: no turn limit. */
    public int maxRounds = 25;
    /**
     * A game whose battlefield passes this many permanents ends at the board limit (a runaway token loop would otherwise
     * exhaust memory). Zero switches the limit off. Older result files have no value and get the default.
     */
    public int maxPermanents = BoardLimit.MAX_PERMANENTS;
    /** A game with more than this many spells, abilities and land plays in one turn ends at the action limit (a loop). Zero: off. */
    public int maxActionsPerTurn = BoardLimit.MAX_ACTIONS_PER_TURN;
    /** Wall-clock safety net per game (load dependent; reported separately). Zero disables it. */
    public int gameTimeoutSeconds = 1800;
    public int threads = 1;
    public boolean keepLogs = true;
    /** See {@link GoldfishConfig#aiPlaysFlaggedCards}. */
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
    /** See {@link GoldfishConfig#aiSearch}. Not reproducible. */
    public boolean aiSearch = false;
    /**
     * See {@link GoldfishConfig#aiSearchRollouts}. Monte Carlo with a counted budget: at most this many rollouts a decision (four decisions' worth a turn) instead
     * of the wall-clock budget, so a game with Monte Carlo replays exactly from its seed. 0 = wall-clock budget.
     */
    public int aiSearchRollouts = 0;
    /** Selective Monte Carlo (prototype): rollouts only for decisions with a reason to look deeper. Off by default. */
    public boolean aiSearchSelective = false;
    /** Forge AI profile for every deck. */
    public String aiProfile = "Default";
    /** The decks, in entry order. */
    public List<Entry> entrants = new ArrayList<>();
    /** Stop request from the caller (not saved). */
    public transient Cancel cancel;

    /** A deck in the tournament: an official precon (by title) or a decklist. */
    public static class Entry {
        public String name;
        /** "precon" (title of a deck in Forge's res/quest/commanderprecons) or "list" (decklist text). */
        public String kind;
        public String precon;
        public String list;
        /** null follows the tournament default; true/false override Monte Carlo for this entrant. */
        public Boolean aiSearch;

        public boolean usesSearch(boolean defaultSearch) {
            return aiSearch == null ? defaultSearch : aiSearch;
        }

        public static Entry precon(String title) {
            Entry e = new Entry();
            e.kind = "precon";
            e.precon = title;
            e.name = title;
            return e;
        }

        public static Entry list(String name, String text) {
            Entry e = new Entry();
            e.kind = "list";
            e.name = name;
            e.list = text;
            return e;
        }
    }

    /**
     * Stock Forge heuristics: every AI improvement of the bench switched off (all {@code ai*} switches but Monte Carlo,
     * which stays as set). For comparisons with the improvements on, which is the default.
     */
    public void stockHeuristics() {
        for (java.lang.reflect.Field f : TournamentConfig.class.getFields()) {
            if (f.getType() == boolean.class && f.getName().startsWith("ai") && !f.getName().startsWith("aiSearch")) {
                try {
                    f.setBoolean(this, false);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    /** The game limits; zero switches each off. */
    public void validateLimits() {
        if (gameTimeoutSeconds < 0) {
            throw new IllegalArgumentException("gameTimeoutSeconds must be nonnegative (0 = never)");
        }
        if (maxRounds < 0 || maxPermanents < 0 || maxActionsPerTurn < 0) {
            throw new IllegalArgumentException("maxRounds, maxPermanents and maxActionsPerTurn must be nonnegative (0 = no limit)");
        }
        if (aiSearchRollouts < 0 || aiSearchRollouts == 1) {
            throw new IllegalArgumentException("aiSearchRollouts: 0 (wall-clock budget) or at least 2 (two lines to compare)");
        }
    }

    public void validate() {
        if (entrants.size() < 16) {
            throw new IllegalArgumentException("A tournament needs at least 16 decks (16 advance to the semifinals); got " + entrants.size() + ".");
        }
        validateLimits();
        if (maxQualificationPods < 1) {
            throw new IllegalArgumentException("maxQualificationPods must be at least 1");
        }
        if (playoffGames < 1 || playoffGames > 100) {
            throw new IllegalArgumentException("playoffGames must be 1..100");
        }
        threads = Math.max(1, Math.min(threads, 16));
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Entry e : entrants) {
            if (!names.add(e.name)) {
                throw new IllegalArgumentException("Two decks are named \"" + e.name + "\"; names must be unique.");
            }
        }
    }
}
