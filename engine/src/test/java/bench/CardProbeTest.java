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
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + LANDS + ";Grizzly Bears;T:g_1_1_saproling;T:g_1_1_saproling" + (battlefield.isEmpty() ? "" : ";" + battlefield),
                "p0hand=" + hand + (hand.isEmpty() ? "" : ";") + "Hill Giant",
                "p0graveyard=Grizzly Bears;Lightning Bolt;Hill Giant;Divination;Llanowar Elves",
                "p0library=" + LIBRARY,
                "p1battlefield=Serra Angel;Hill Giant;Sol Ring;Glorious Anthem;Forest;Forest",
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

    private static boolean used(Fixture.Outcome o, String verb, String name) {
        return o.count("P0 " + verb + " " + Pattern.quote(name) + "($|[ (])") > 0;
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
        final List<String> all = new ArrayList<>(names);
        final int from = Integer.getInteger("bench.probe.from", 0);
        final int to = Math.min(all.size(), Integer.getInteger("bench.probe.to", all.size()));
        final List<String> todo = all.subList(from, to);
        final ExecutorService pool = Executors.newFixedThreadPool(Integer.getInteger("bench.probe.threads", 4));
        final List<Future<String>> rows = new ArrayList<>();
        for (String name : todo) {
            rows.add(pool.submit(() -> {
                final CardRules r = rules.get(name);
                final boolean permanent = r.getType().isPermanent() && hasActivated(r);
                String cast = "-", activated = "-";
                final Verdicts handV = new Verdicts(name, ZoneType.Hand), playV = new Verdicts(name, ZoneType.Battlefield);
                try {
                    final Fixture.Outcome inHand = Fixture.play(board(name, ""), turns, 7, true, true, false, handV::watch);
                    cast = used(inHand, "cast", name) ? "1" : "0";
                    if (permanent) {
                        final Fixture.Outcome inPlay = Fixture.play(board("", name), turns, 7, true, true, false, playV::watch);
                        activated = used(inPlay, "activated", name) ? "1" : "0";
                    }
                } catch (Throwable t) {
                    cast = "error " + t.getClass().getSimpleName();
                }
                return name + "\t" + r.getType() + "\t" + r.getManaCost() + "\t" + cast + "\t" + activated
                        + "\t" + handV + "\t" + (permanent ? playV.toString() : "-");
            }));
        }
        final List<String> out = new ArrayList<>();
        out.add("card\ttype\tcost\tcast_from_hand\tactivated_on_battlefield\tai_verdict_hand\tai_verdict_battlefield");
        for (Future<String> f : rows) {
            out.add(f.get());
        }
        pool.shutdown();
        final Path file = Path.of(System.getProperty("bench.probe.out", "target/card-probe.tsv"));
        Files.write(file, out);
        System.out.println("card probe: " + todo.size() + " of " + all.size() + " cards (" + from + ".." + to + ") -> " + file);
    }
}
