package bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import forge.card.CardRules;
import forge.deck.CardPool;
import forge.deck.DeckSection;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;

/**
 * Card probe (opt-in): does the AI use a card when it has every chance to? Each distinct nonland card of a config's
 * decks is put in P0's hand on a rich board (fifteen lands of all colours, creatures and tokens to sacrifice, cards in
 * the graveyard and the library, opponents with creatures, an artifact and an enchantment to target), and P0's turn is
 * played by the AI with the bench's default settings. A permanent is also put on the battlefield, to see whether its
 * abilities are activated. The result is a lead, not a verdict: on this board some cards are rightly left alone.
 *
 * Options: {@code bench.probe.cards} (a file of card names: probe only those), {@code bench.probe.turns} (turns to
 * play, default 1: P0's own; 4 is a full round, for instant-speed plays on the opponents' turns).
 *
 * <pre>mvn -f engine/pom.xml test -Dtest=CardProbeTest -Dbench.probe=bench/engine-population/config.json \
 *     -Dbench.probe.from=0 -Dbench.probe.to=200 -Dbench.probe.out=/tmp/probe.tsv</pre>
 */
@EnabledIfSystemProperty(named = "bench.probe", matches = ".+")
class CardProbeTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    static final String LANDS = String.join(";", "Plains", "Plains", "Plains", "Island", "Island", "Island", "Swamp", "Swamp", "Swamp",
            "Mountain", "Mountain", "Mountain", "Forest", "Forest", "Forest");
    static final String LIBRARY = String.join(";", java.util.Collections.nCopies(4,
            "Forest;Island;Grizzly Bears;Hill Giant;Llanowar Elves;Swamp;Divination;Plains;Sol Ring;Mountain"));

    static String board(String hand, String battlefield) {
        return board("rich", hand, battlefield);
    }

    /**
     * Prepared states ({@code bench.probe.state}, comma-separated; default "rich"). Each changes one thing about the rich
     * board, so a card that is used on one and not on another points at what the AI's decision depends on.
     * <ul>
     * <li>rich: fifteen lands, a Grizzly Bears and two Saprolings; a Hill Giant in hand; five cards in the graveyard</li>
     * <li>starved: five lands, one of each colour</li>
     * <li>fullhand: seven more cards in hand (lands and creatures): discarding and hand size matter</li>
     * <li>emptyhand: the probed card is the only card in hand</li>
     * <li>graveyard: a graveyard worth using (Craw Wurm, Serra Angel, Sol Ring, lands, Lightning Bolt)</li>
     * <li>artifacts: three Treasures and two Clues, expendable artifact tokens</li>
     * <li>threat: P0 at 10 life, P1 attacking next with Craw Wurm, Serra Angel and Baneslayer Angel</li>
     * </ul>
     */
    static String board(String state, String hand, String battlefield) {
        String lands = LANDS, inHand = "Hill Giant", graveyard = "Grizzly Bears;Lightning Bolt;Hill Giant;Divination;Llanowar Elves";
        String extra = "", p1 = "Serra Angel;Hill Giant;Sol Ring;Glorious Anthem;Forest;Forest";
        int life = 40;
        switch (state) {
            case "rich" -> { }
            case "starved" -> lands = "Plains;Island;Swamp;Mountain;Forest";
            case "fullhand" -> inHand = "Hill Giant;Forest;Island;Mountain;Grizzly Bears;Llanowar Elves;Swamp;Craw Wurm";
            case "emptyhand" -> inHand = "";
            case "graveyard" -> graveyard = "Craw Wurm;Serra Angel;Sol Ring;Forest;Island;Lightning Bolt;Llanowar Elves;Swamp";
            case "artifacts" -> extra = ";T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_clue_draw;T:c_a_clue_draw";
            case "threat" -> {
                life = 10;
                p1 = "Craw Wurm;Serra Angel;Baneslayer Angel;Forest;Forest";
            }
            default -> throw new IllegalArgumentException("unknown probe state " + state);
        }
        final String fullHand = String.join(";", java.util.stream.Stream.of(hand, inHand).filter(x -> !x.isEmpty()).toList());
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=" + life, "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + lands + ";Grizzly Bears;T:g_1_1_saproling;T:g_1_1_saproling" + extra
                        + (battlefield.isEmpty() ? "" : ";" + battlefield),
                "p0hand=" + fullHand,
                "p0graveyard=" + graveyard,
                "p0library=" + LIBRARY,
                "p1battlefield=" + p1,
                "p2battlefield=Baneslayer Angel;Plains;Plains",
                "p3battlefield=Island;Island",
                "p1library=" + Fixture.LIBRARY, "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    /**
     * At P0's first priority: for each of the probed card's spells or (non-mana) abilities that P0 could legally play and
     * pay for right now, the AI's verdict ({@code AiController.canPlaySa}); "illegal" or "unaffordable" otherwise.
     */
    static final class Verdicts {
        private final String name;
        private final ZoneType zone;
        /** The latest verdicts in each main phase, in the card's ability order. */
        private final Map<String, List<String>> byPhase = new java.util.LinkedHashMap<>();

        Verdicts(String name, ZoneType zone) {
            this.name = name;
            this.zone = zone;
        }

        void watch(forge.game.Game g) {
            g.subscribeToEvents(new Object() {
                @com.google.common.eventbus.Subscribe
                public void on(forge.game.event.GameEvent ev) {
                    if (!(ev instanceof forge.game.event.GameEventPlayerPriority pp) || pp.priority() == null || pp.phase() == null
                            || !pp.phase().isMain() || !g.getStack().isEmpty()) {
                        return;
                    }
                    final forge.game.player.Player p0 = g.getRegisteredPlayers().get(0);
                    if (!pp.priority().equals(p0.getView()) || !pp.turn().equals(p0.getView())
                            || !(p0.getController() instanceof forge.ai.PlayerControllerAi ai)) {
                        return;
                    }
                    final List<String> found = new ArrayList<>();
                    for (forge.game.card.Card c : p0.getCardsIn(zone)) {
                        if (!c.getName().equals(name)) {
                            continue;
                        }
                        for (forge.game.spellability.SpellAbility sa : c.getAllSpellAbilities()) {
                            if (sa.isManaAbility() || (zone == ZoneType.Battlefield && !sa.isActivatedAbility())
                                    || (zone == ZoneType.Hand && !sa.isSpell())) {
                                continue;
                            }
                            sa.setActivatingPlayer(p0);
                            final String api = sa.getApi() == null ? "?" : sa.getApi().name();
                            if (!sa.checkRestrictions(p0) || !sa.canPlay()) {
                                found.add(api + ":illegal");
                            } else if (!forge.ai.ComputerUtilCost.canPayCost(sa, p0, false)) {
                                found.add(api + ":unaffordable");
                            } else {
                                final forge.ai.AiPlayDecision d = ai.getAi().canPlaySa(sa);
                                String why = d.toString();
                                if (d == forge.ai.AiPlayDecision.CantPlayAi) {
                                    // canPlaySa folds every refusal of the API's logic into CantPlayAi: say which
                                    why += "/" + (ai.getAi().hasFailedToCast(sa) ? "FailedToCast"
                                            : forge.ai.SpellApiToAi.Converter.get(sa).canPlayWithSubs(p0, sa).decision());
                                }
                                found.add(api + ":" + why);
                            }
                        }
                    }
                    if (!found.isEmpty()) {
                        byPhase.put(pp.phase() == forge.game.phase.PhaseType.MAIN1 ? "M1" : "M2", found);
                    }
                }
            });
        }

        @Override
        public String toString() {
            if (byPhase.isEmpty()) {
                return "-";
            }
            final List<String> parts = new ArrayList<>();
            byPhase.forEach((ph, v) -> parts.add(ph + " " + String.join(",", v)));
            return String.join(" | ", parts);
        }
    }

    /** An activated ability other than a mana ability, on the card's front face. */
    private static boolean hasActivated(CardRules r) {
        for (String a : r.getMainPart().getAbilities()) {
            if (a.startsWith("AB$") && !a.startsWith("AB$ Mana")) {
                return true;
            }
        }
        return false;
    }

    /** With {@code bench.probe.logs} set to a directory, each game's log is written there (to compare two probe runs). */
    private static void keepLog(String state, String name, String zone, Fixture.Outcome o) throws java.io.IOException {
        final String dir = System.getProperty("bench.probe.logs");
        if (dir != null) {
            Files.createDirectories(Path.of(dir));
            Files.write(Path.of(dir, (state + "-" + name + "-" + zone).replaceAll("[^A-Za-z0-9.-]", "_") + ".txt"), o.log());
        }
    }

    private static boolean used(Fixture.Outcome o, String verb, String name) {
        return o.count("P0 " + verb + " " + Pattern.quote(name) + "($|[ (])") > 0;
    }

    /**
     * Cast from hand: the log names the spell, except a face-down one ("cast Morph", or no name for disguise and cloak),
     * so a permanent of that name on P0's battlefield, face down included, counts too.
     */
    private static boolean cast(Fixture.Outcome o, String name) {
        if (used(o, "cast", name)) {
            return true;
        }
        for (forge.game.card.Card c : o.player(0).getCardsIn(ZoneType.Battlefield)) {
            if (c.getPaperCard() != null && c.getPaperCard().getName().split(" // ")[0].equals(name)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void probe() throws Exception {
        final Path root = Path.of(System.getProperty("bench.root", ".."));
        final TournamentConfig cfg = Json.read(root.resolve(System.getProperty("bench.probe")), TournamentConfig.class);
        final TreeSet<String> names = new TreeSet<>();
        final java.util.Map<String, CardRules> rules = new java.util.HashMap<>();
        for (TournamentRunner.Entrant e : TournamentRunner.loadEntrants(cfg)) {
            for (Map.Entry<DeckSection, CardPool> s : e.deck) {
                for (Map.Entry<PaperCard, Integer> c : s.getValue()) {
                    final CardRules r = c.getKey().getRules();
                    if (!r.getType().isLand()) {
                        final String n = c.getKey().getName().split(" // ")[0];
                        names.add(n);
                        rules.put(n, r);
                    }
                }
            }
        }
        final String only = System.getProperty("bench.probe.cards");
        if (only != null) {
            names.retainAll(Files.readAllLines(Path.of(only)));
        }
        final int turns = Integer.getInteger("bench.probe.turns", 1);
        final List<String> states = List.of(System.getProperty("bench.probe.state", "rich").split(","));
        final List<String> all = new ArrayList<>(names);
        final int from = Integer.getInteger("bench.probe.from", 0);
        final int to = Math.min(all.size(), Integer.getInteger("bench.probe.to", all.size()));
        final List<String> todo = all.subList(from, to);
        final ExecutorService pool = Executors.newFixedThreadPool(Integer.getInteger("bench.probe.threads", 4));
        final List<Future<String>> rows = new ArrayList<>();
        for (String state : states) {
            for (String name : todo) {
                rows.add(pool.submit(() -> probeOne(state, name, rules.get(name), turns)));
            }
        }
        pool.shutdown();
        final List<String> out = new ArrayList<>();
        out.add("state\tcard\ttype\tcost\tcast_from_hand\tactivated_on_battlefield\tai_verdict_hand\tai_verdict_battlefield");
        for (Future<String> f : rows) {
            out.add(f.get());
        }
        final Path file = Path.of(System.getProperty("bench.probe.out", "target/card-probe.tsv"));
        Files.write(file, out);
        System.out.println("card probe: " + todo.size() + " of " + all.size() + " cards (" + from + ".." + to + "), states "
                + states + " -> " + file);
    }

    static String probeOne(String state, String name, CardRules r, int turns) {
        final boolean permanent = r.getType().isPermanent() && hasActivated(r);
        String cast = "-", activated = "-";
        final Verdicts handV = new Verdicts(name, ZoneType.Hand), playV = new Verdicts(name, ZoneType.Battlefield);
        try {
            final Fixture.Outcome inHand = Fixture.play(board(state, name, ""), turns, 7, true, true, false, handV::watch);
            cast = cast(inHand, name) ? "1" : "0";
            keepLog(state, name, "hand", inHand);
            if (permanent) {
                final Fixture.Outcome inPlay = Fixture.play(board(state, "", name), turns, 7, true, true, false, playV::watch);
                activated = used(inPlay, "activated", name) ? "1" : "0";
                keepLog(state, name, "battlefield", inPlay);
            }
        } catch (Throwable t) {
            cast = "error " + t.getClass().getSimpleName();
        }
        return state + "\t" + name + "\t" + r.getType() + "\t" + r.getManaCost() + "\t" + cast + "\t" + activated
                + "\t" + handV + "\t" + (permanent ? playV.toString() : "-");
    }
}
