package bench;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Settings of a capacity-goldfish run. Field names are the JSON API. */
public class GoldfishConfig {
    /** Seeded trials. Trial i uses seed baseSeed + i. */
    public int trials = 100;
    public long baseSeed = 1;
    /** Passive opponents: 3 (four-player pod) or 2. */
    public int opponents = 3;
    public List<Integer> checkpoints = new ArrayList<>(Arrays.asList(1, 3, 5, 10, 20));
    public List<String> objectives = new ArrayList<>(Arrays.asList("damage", "mana", "cards", "interaction", "board"));
    /**
     * Plan variants searched per objective: the pilot plays Forge's default AI plan until this turn of its own,
     * then steers toward the objective. The best value found at each checkpoint over all variants is reported.
     * 1 = steer from the first turn.
     */
    public List<Integer> switchTurns = new ArrayList<>(Arrays.asList(1, 5));
    /** "forge-ai": Forge's AI mulligan decision. "keep7": always keep the opening seven. */
    public String mulligan = "forge-ai";
    /** "block": refuse to run when Forge lacks a card. "remove": run without those cards (reported on the result). */
    public String unsupportedPolicy = "block";
    /** Optional commander name(s) when the list has no commander section. */
    public String commander;
    /**
     * Let Forge's heuristic AI play cards marked AI:RemoveDeck:All ("hard for the AI"). Stock Forge only lets its
     * Monte Carlo search play them, and that search is off in the bench (it is time-budgeted), so without this such
     * cards are never cast or activated (patches/forge/0004).
     */
    public boolean aiPlaysFlaggedCards = true;
    /**
     * The AI improvements that met the acceptance rule (fixtures, tests, reproducibility, budget; research/AI_COMPETENCY.md)
     * are on unless turned off: {@code -Dbench.engines=false}, {@code -Dbench.comboTargeting=false},
     * {@code -Dbench.deckKnowledge=false}, {@code -Dbench.multiplayerWipes=false}, {@code -Dbench.tokenFodder=false}, {@code -Dbench.optionalSubs=false},
     * {@code -Dbench.lifeX=false}, {@code -Dbench.harmlessEtb=false},
     * {@code -Dbench.repeatModes=false}, {@code -Dbench.madnessPlays=false}, {@code -Dbench.freeTriggers=false},
     * {@code -Dbench.sharedDraw=false}, {@code -Dbench.upToTargets=false},
     * {@code -Dbench.attachCreated=false}, {@code -Dbench.landfallLands=false},
     * {@code -Dbench.openDefender=false}, {@code -Dbench.thresholds=false},
     * {@code -Dbench.tapAbilityValue=false}, {@code -Dbench.triggerTargets=false},
     * {@code -Dbench.costBenefits=false}, {@code -Dbench.sequencing=false},
     * {@code -Dbench.engineCoverage=false}, {@code -Dbench.comboPieces=false},
     * {@code -Dbench.damageAnyOpponent=false}.
     */
    static boolean onByDefault(String property) {
        return Boolean.parseBoolean(System.getProperty(property, "true"));
    }

    /** Forge AI seats look for repeatable resource engines on their board and run them ({@link ResourceEngine}). On by default; -Dbench.engines=false turns it off. */
    public boolean aiEngines = GoldfishConfig.onByDefault("bench.engines");
    /**
     * Combo-aware removal targets (Forge's Game.AI_COMBO_TARGETING, patch 0030): the AI's removal aims first at an
     * opponent's permanent that is part of a combo that opponent has assembled, or nearly, on the battlefield. On by
     * default; {@code -Dbench.comboTargeting=false} turns it off.
     */
    public boolean aiComboTargeting = GoldfishConfig.onByDefault("bench.comboTargeting");
    /**
     * Forge's deterministic combo plays without Monte Carlo (Game.AI_SURE_PLAYS, patch 0031): the loops of ai-combos.txt,
     * assembling a catalogued combo, the sure wins. Off by default; {@code -Dbench.surePlays=true} turns it on.
     */
    public boolean aiSurePlays = Boolean.getBoolean("bench.surePlays");
    /** With {@link #aiSurePlays}: also assemble catalogued combos (Game.AI_COMBO_ASSEMBLY). {@code -Dbench.comboAssembly=true}. */
    public boolean aiComboAssembly = Boolean.getBoolean("bench.comboAssembly");
    /**
     * Deck knowledge for the AI seats ({@code DeckCombos}, patch 0032): every seat knows every deck's combos, from the
     * decklists, Forge's combo catalogue and, when it has been generated, the local Commander Spellbook snapshot
     * ({@code data/spellbook}, see {@link DeckKnowledge}). Same knowledge for every seat; on by default
     * ({@code -Dbench.deckKnowledge=false} turns it off).
     */
    public boolean aiDeckKnowledge = GoldfishConfig.onByDefault("bench.deckKnowledge");
    /**
     * Board wipes judged against every opponent (Forge's Game.AI_MULTIPLAYER_WIPES, patch 0034): a wipe is weighed
     * against the opponent who loses the most, not one picked without looking at the board. On by default;
     * {@code -Dbench.multiplayerWipes=false} turns it off.
     */
    public boolean aiMultiplayerWipes = GoldfishConfig.onByDefault("bench.multiplayerWipes");
    /**
     * Tokens as sacrifice fodder (Forge's Game.AI_TOKEN_FODDER, patch 0035): a sacrifice cost with no card-specific
     * preference may be paid with a small creature token or a Treasure-like token, so Deadly Dispute, Carnage Altar or
     * Stronghold Assassin get used. {@code -Dbench.tokenFodder=false} turns it off.
     */
    public boolean aiTokenFodder = GoldfishConfig.onByDefault("bench.tokenFodder");
    /**
     * Optional sub-effects don't veto (Forge's Game.AI_OPTIONAL_SUBS, patch 0036): a part of a spell its controller may
     * decline when it resolves (proliferate, "you may") no longer stops the AI from casting the spell when that part
     * has nothing to do. {@code -Dbench.optionalSubs=false} turns it off.
     */
    public boolean aiOptionalSubs = GoldfishConfig.onByDefault("bench.optionalSubs");
    /**
     * X paid in life (Forge's Game.AI_LIFE_X, patch 0037): X is chosen within the life the AI keeps for life costs, so
     * spells such as Fire Covenant are cast instead of refused; a divided X pays only what its targets need.
     * {@code -Dbench.lifeX=false} turns it off.
     */
    public boolean aiLifeX = GoldfishConfig.onByDefault("bench.lifeX");
    /**
     * Harmless enters triggers (Forge's Game.AI_HARMLESS_ETB, patch 0038): a creature is cast even when the AI's logic
     * says no to its mandatory enters trigger, if that trigger can't cost anything (zero targets allowed, or a helpful
     * effect with only the AI's own things to target). {@code -Dbench.harmlessEtb=false} turns it off.
     */
    public boolean aiHarmlessEtb = GoldfishConfig.onByDefault("bench.harmlessEtb");
    /**
     * Repeated modes (Forge's Game.AI_REPEAT_MODES, patch 0039): a modal spell that may choose a mode more than once
     * (Fiery Confluence) fills the choices it is short of by repeating a mode it approved that only helps the AI or only
     * hurts its opponents. {@code -Dbench.repeatModes=false} turns it off.
     */
    public boolean aiRepeatModes = GoldfishConfig.onByDefault("bench.repeatModes");
    /**
     * Madness without Monte Carlo (Forge's Game.AI_MADNESS_PLAYS, patch 0040): in a madness deck, a discard outlet that
     * turns a madness card into a cheap spell is played in the AI's main phase instead of the card being hard-cast.
     * {@code -Dbench.madnessPlays=false} turns it off.
     */
    public boolean aiMadnessPlays = GoldfishConfig.onByDefault("bench.madnessPlays");
    /**
     * Free triggers (Forge's Game.AI_FREE_TRIGGERS, patch 0041): free venture triggers are taken, and a creature is not
     * held for an untargeted enters trigger that only does something for the AI. {@code -Dbench.freeTriggers=false}
     * turns it off.
     */
    public boolean aiFreeTriggers = GoldfishConfig.onByDefault("bench.freeTriggers");
    /**
     * Shared draws (Forge's Game.AI_SHARED_DRAW, patch 0042): "you and target opponent each draw" is used when the AI
     * draws more, or as many with several opponents. {@code -Dbench.sharedDraw=false} turns it off.
     */
    public boolean aiSharedDraw = GoldfishConfig.onByDefault("bench.sharedDraw");
    /**
     * Up-to targets (Forge's Game.AI_UP_TO_TARGETS, patch 0043): a sub-effect aimed at "up to N" targets that finds none
     * it likes does nothing instead of vetoing the ability. {@code -Dbench.upToTargets=false} turns it off.
     */
    public boolean aiUpToTargets = GoldfishConfig.onByDefault("bench.upToTargets");
    /**
     * Attach to what the ability made (Forge's Game.AI_ATTACH_CREATED, patch 0044): an Aura or Equipment that attaches
     * itself to a card an earlier step manifested, cloaked or created is no longer vetoed by that step.
     * {@code -Dbench.attachCreated=false} turns it off.
     */
    public boolean aiAttachCreated = GoldfishConfig.onByDefault("bench.attachCreated");
    /**
     * Land drops with landfall payoffs (Forge's Game.AI_LANDFALL_LANDS, patch 0046): while the player has a "whenever a
     * land you control enters" permanent (Omnath, Lotus Cobra, The Necrobloom), a fetchland it can crack this turn is
     * played before a land that brings no second landfall. On by default; {@code -Dbench.landfallLands=false} turns it off.
     */
    public boolean aiLandfallLands = GoldfishConfig.onByDefault("bench.landfallLands");
    /**
     * Attack an open opponent (Forge's Game.AI_OPEN_DEFENDER, patch 0047): when the attack planned against the opponent
     * the AI prefers comes out empty because that opponent has blockers, it is planned once more against an opponent with
     * no untapped creature that can block. On by default; {@code -Dbench.openDefender=false} turns it off.
     */
    public boolean aiOpenDefender = GoldfishConfig.onByDefault("bench.openDefender");

    /**
     * Thresholds (Forge's Game.AI_THRESHOLDS, patch 0048): an action that completes a threshold now is taken now. Maze's
     * End is activated when its Gate makes ten; the last instant or sorcery an end-step condition counts (Case of the
     * Ransacked Lab) is cast in the main phase. On by default; {@code -Dbench.thresholds=false} turns it off.
     */
    public boolean aiThresholds = GoldfishConfig.onByDefault("bench.thresholds");

    /**
     * Tap abilities against attacking (Forge's Game.AI_TAP_ABILITY_VALUE, patch 0048): a creature without Forge's
     * NonCombatPriority hint stays home when its tap ability is worth at least the damage it would deal and that damage
     * would not kill the weakest opponent. On by default; {@code -Dbench.tapAbilityValue=false} turns it off.
     */
    public boolean aiTapAbilityValue = GoldfishConfig.onByDefault("bench.tapAbilityValue");

    /**
     * Targets for the AI's steal triggers (Forge's Game.AI_TRIGGER_TARGETS, patch 0048): with Willbreaker, a harmless
     * targeted ability is aimed at the best opposing creature; with Eriette, the Beguiler, an Aura goes on the best
     * opposing permanent it can take. On by default; {@code -Dbench.triggerTargets=false} turns it off.
     */
    public boolean aiTriggerTargets = GoldfishConfig.onByDefault("bench.triggerTargets");

    /**
     * Costs with a benefit of their own (Forge's Game.AI_COST_BENEFITS, patch 0049): a creature whose tap trigger is worth
     * having is the one a cost taps, and is tapped for mana at the end step before the AI's turn (Relic of Legends taps
     * Kilo to proliferate); an untap that the tap pays for is gone round while the trigger is worth it (Freed from the
     * Real on Kilo); a permanent sacrificed for its own ability taps for mana toward it first (a Clue with Jaheira). On by
     * default; {@code -Dbench.costBenefits=false} turns it off.
     */
    public boolean aiCostBenefits = GoldfishConfig.onByDefault("bench.costBenefits");

    /**
     * Sequencing (Forge's Game.AI_SEQUENCING, patch 0049): on its own turn before combat the AI taps an opponent's only
     * blocker when that opens the opponent to its attackers (Hylda of the Icy Crown with Icy Manipulator). On by default;
     * {@code -Dbench.sequencing=false} turns it off.
     */
    public boolean aiSequencing = GoldfishConfig.onByDefault("bench.sequencing");

    /**
     * Engine coverage (Forge's Game.AI_ENGINE_COVERAGE, patch 0050): engine effects the AI refused for want of any logic
     * (Alaundo the Seer's "remove a time counter from each other card you own in exile"). On by default;
     * {@code -Dbench.engineCoverage=false} turns it off.
     */
    public boolean aiEngineCoverage = GoldfishConfig.onByDefault("bench.engineCoverage");

    /**
     * Combo pieces from the deck's own combo list (Forge's Game.AI_COMBO_PIECES, patch 0051; needs {@code aiDeckKnowledge}):
     * a tutor fetches the missing card of a combo one card short, and the last piece of a winning combo is cast once the
     * others are in play. On by default; {@code -Dbench.comboPieces=false} turns it off.
     */
    public boolean aiComboPieces = GoldfishConfig.onByDefault("bench.comboPieces");

    /**
     * Damage aimed at any opponent's creatures (Forge's Game.AI_DAMAGE_ANY_OPPONENT, patch 0051): Forge looks for creature
     * targets only among the creatures of the opponent with the least life; when that one has none worth hitting, the
     * others' creatures are considered. On by default; {@code -Dbench.damageAnyOpponent=false} turns it off.
     */
    public boolean aiDamageAnyOpponent = GoldfishConfig.onByDefault("bench.damageAnyOpponent");
    /**
     * Forge's full AI search (flat Monte Carlo rollouts), as in Forge's own games. Stronger, but its budget is
     * wall-clock time, so results depend on machine load and are NOT reproducible. Off by default.
     */
    public boolean aiSearch = false;
    /**
     * Monte Carlo with a counted budget: at most this many rollouts a decision (four decisions' worth a turn) instead
     * of the wall-clock budget, so a game with Monte Carlo replays exactly from its seed. 0 = wall-clock budget.
     */
    public int aiSearchRollouts = 0;
    /** Selective Monte Carlo (prototype): rollouts only for decisions with a reason to look deeper. Off by default. */
    public boolean aiSearchSelective = false;
    /** Stop request from the caller (not saved with results). */
    public transient Cancel cancel;

    /** Interaction fixture: what each passive opponent controls in the interaction run. */
    public Dummies dummies = new Dummies();

    /** Simulations (game copies) used to verify the top objective candidates at each steering decision. */
    public int verifyCandidates = 3;
    /** Same ability chosen this many times in one turn ends the activation streak and flags a possible loop. */
    public int loopCap = 60;
    /** Seconds before one game is abandoned (reported, not silently dropped). */
    public int gameTimeoutSeconds = 120;
    /** Parallel games. Each game is single-threaded and seeded, so results do not depend on this. */
    public int threads = 1;
    /** Keep the full play log of every game (needed for the sample play sequence). */
    public boolean keepLogs = true;
    /**
     * Test/fixture only: use the list order as library order (top first) instead of a seeded shuffle.
     */
    public boolean fixedLibraryOrder = false;
    /** Test/fixture only: card names put onto the pilot's battlefield before turn 1 (labelled on the result). */
    public List<String> startingBattlefield = new ArrayList<>();

    public static class Dummies {
        public int creatures = 3;
        public int power = 2;
        public int toughness = 2;
        public int artifacts = 1;
        public int enchantments = 1;
        /** Top the fixture back up at the start of each of the pilot's turns. */
        public boolean refill = true;
    }

    public void validate() {
        if (trials < 1 || trials > 2000) {
            throw new IllegalArgumentException("trials must be 1..2000");
        }
        if (opponents < 1 || opponents > 3) {
            throw new IllegalArgumentException("opponents must be 1..3 (2 or 3 for Commander pods)");
        }
        if (checkpoints.isEmpty()) {
            throw new IllegalArgumentException("at least one checkpoint is needed");
        }
        checkpoints.sort(Integer::compare);
        if (checkpoints.get(0) < 1 || checkpoints.get(checkpoints.size() - 1) > 40) {
            throw new IllegalArgumentException("checkpoints must be turns 1..40");
        }
        for (String o : objectives) {
            Objective.parse(o);
        }
        if (switchTurns.isEmpty()) {
            switchTurns.add(1);
        }
        switchTurns.sort(Integer::compare);
        if (!mulligan.equals("forge-ai") && !mulligan.equals("keep7")) {
            throw new IllegalArgumentException("mulligan must be forge-ai or keep7");
        }
        if (!unsupportedPolicy.equals("block") && !unsupportedPolicy.equals("remove")) {
            throw new IllegalArgumentException("unsupportedPolicy must be block or remove");
        }
        threads = Math.max(1, Math.min(threads, 16));
    }

    public int lastCheckpoint() {
        return checkpoints.get(checkpoints.size() - 1);
    }
}
