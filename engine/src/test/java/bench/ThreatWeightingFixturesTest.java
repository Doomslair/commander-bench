package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import forge.ai.simulation.ComboCatalog;
import forge.ai.simulation.ComboTargeting;
import forge.ai.simulation.DeckCombos;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.zone.ZoneType;

/**
 * Combo threat weights by kind, competing threats, overlapping combo definitions and combo-completing counters
 * (patch 0033, with deck knowledge from patch 0032). The decks' combos are given to the game directly
 * ({@link DeckCombos}), so each board says exactly what the seats know.
 */
class ThreatWeightingFixturesTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    @AfterEach
    void reset() {
        Fixture.setup = g -> {
        };
    }

    static final String GHAVE = "Ghave, Guru of Spores", ALTAR = "Ashnod's Altar", VIGOR = "Primal Vigor", SEASON = "Doubling Season";

    static DeckCombos.Combo combo(ComboCatalog.Type type, String... cards) {
        return new DeckCombos.Combo(type + " " + String.join("+", cards), type, List.of(cards));
    }

    /** The seats know these combos of P1's and P2's decks. */
    static void know(List<DeckCombos.Combo> p1, List<DeckCombos.Combo> p2) {
        Fixture.setup = g -> g.AI_DECK_COMBOS = new DeckCombos(Map.of(g.getRegisteredPlayers().get(1).getId(), p1,
                g.getRegisteredPlayers().get(2).getId(), p2), "test");
    }

    static String board(String p1battlefield, String p2battlefield) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + ComboTargetingFixturesTest.LANDS,
                "p0hand=Beast Within",
                "p1battlefield=" + p1battlefield,
                "p2battlefield=" + p2battlefield,
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static String target(String name, String state) throws Exception {
        Fixture.Outcome o = Fixture.play(state, 1, 7, false, true);
        List<String> cast = o.lines("cast Beast Within");
        String t = cast.isEmpty() ? "" : cast.get(0).replaceAll(".*targeting \\[", "").replaceAll(" \\(\\d+\\)\\]$", "");
        System.out.println("=== " + name + ": " + (t.isEmpty() ? "no removal cast" : t));
        return t;
    }

    /**
     * Ghave (one counter) + Ashnod's Altar + Primal Vigor is assembled next to Craterhoof Behemoth. Known as a winning
     * combo, a piece is the target. Known as what Spellbook says it is, a loop of tokens and counters with no outlet,
     * it is worth less than the Behemoth, which keeps its own (lethal) evaluation.
     */
    @Test
    void aResourceLoopDoesNotOutrankALethalCreature() throws Exception {
        String state = board("Craterhoof Behemoth;" + GHAVE + "|Counters:P1P1=1;" + ALTAR + ";" + VIGOR + ";Forest;Forest", "");
        know(List.of(combo(ComboCatalog.Type.WIN, GHAVE, ALTAR, VIGOR)), List.of());
        String asWin = target("loop known as a win", state);
        know(List.of(combo(ComboCatalog.Type.RESOURCE, GHAVE, ALTAR, VIGOR)), List.of());
        String asResource = target("loop known as a resource loop", state);
        Fixture.Outcome probe = Fixture.play(state.replace("p0hand=Beast Within", "p0hand="), 1, 7, false, true);
        for (Card c : probe.player(1).getCardsIn(ZoneType.Battlefield)) {
            System.out.println("  " + c.getName() + ": creature evaluation " + (c.isCreature() ? forge.ai.ComputerUtilCard.evaluateCreature(c) : 50 + 30 * c.getCMC())
                    + ", combo bonus " + ComboTargeting.bonuses(probe.player(0), List.of(c)).getOrDefault(c, 0));
        }
        assertTrue(List.of(GHAVE, ALTAR, VIGOR).contains(asWin), asWin);
        assertEquals("Craterhoof Behemoth", asResource);
    }

    /** P1 has an assembled winning pair, P2 an assembled resource loop: the removal goes to the winning combo. */
    @Test
    void theWinningComboOfOneOpponentBeforeTheResourceLoopOfAnother() throws Exception {
        String state = board("Exquisite Blood;Sanguine Bond;Swamp;Swamp", GHAVE + "|Counters:P1P1=1;" + ALTAR + ";" + VIGOR + ";Forest");
        know(List.of(combo(ComboCatalog.Type.WIN, "Exquisite Blood", "Sanguine Bond")),
                List.of(combo(ComboCatalog.Type.RESOURCE, GHAVE, ALTAR, VIGOR)));
        String t = target("P1 win pair vs P2 resource loop", state);
        assertTrue(List.of("Exquisite Blood", "Sanguine Bond").contains(t), t);
    }

    /**
     * The same combo listed twice (catalogue and Spellbook), plus a four card version that contains it, and a second
     * combo sharing a piece: each piece's bonus is that of the best combo it is in, never a sum.
     */
    @Test
    void overlappingDefinitionsDoNotAddUp() throws Exception {
        String state = board(GHAVE + "|Counters:P1P1=1;" + ALTAR + ";" + SEASON + ";Mirkwood Bats;Forest", "")
                .replace("p0hand=Beast Within", "p0hand=");
        know(List.of(combo(ComboCatalog.Type.WIN, GHAVE, ALTAR, SEASON),
                combo(ComboCatalog.Type.WIN, SEASON, GHAVE, ALTAR),
                combo(ComboCatalog.Type.WIN, GHAVE, ALTAR, SEASON, "Mirkwood Bats"),
                combo(ComboCatalog.Type.MANA, GHAVE, ALTAR, VIGOR),
                combo(ComboCatalog.Type.RESOURCE, GHAVE, SEASON)), List.of());
        Fixture.Outcome o = Fixture.play(state, 1, 7, false, true);
        Game g = o.game();
        List<Card> pieces = new ArrayList<>(o.player(1).getCardsIn(ZoneType.Battlefield));
        Map<Card, Integer> bonus = ComboTargeting.bonuses(o.player(0), pieces);
        System.out.println("=== overlapping definitions: " + bonus);
        for (Card c : pieces) {
            final int expected = c.getName().equals("Forest") ? 0 : ComboTargeting.ASSEMBLED_BONUS;
            assertEquals(expected, bonus.getOrDefault(c, 0).intValue(), c.getName());
        }
        assertTrue(g.AI_DECK_COMBOS instanceof DeckCombos);
    }

    /**
     * P1 has Warren Soultrader and Blood Artist out and casts Gravecrawler, the last card of a winning combo (Spellbook:
     * a Zombie that can be sacrificed and recast forever, each death draining). P0 holds Counterspell. With combo
     * weights the one-mana Gravecrawler is countered every time; the stock AI counters a one-mana spell 30% of the time.
     */
    @Test
    void theLastPieceOfAWinningComboIsCountered() throws Exception {
        String state = String.join("\n",
                "turn=3", "activeplayer=p1", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Island;Island;Island",
                "p0hand=Counterspell",
                "p1battlefield=Warren Soultrader;Blood Artist;Swamp;Swamp;Swamp",
                "p1hand=Gravecrawler",
                "p0library=" + Fixture.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
        know(List.of(combo(ComboCatalog.Type.WIN, "Warren Soultrader", "Gravecrawler", "Blood Artist")), List.of());
        // over 8 seeds: the stock AI's counter decision for a one-mana spell is a 30% draw
        int stock = 0, weighted = 0, cast = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Fixture.Outcome off = Fixture.play(state, 1, seed, false, false);
            Fixture.Outcome on = Fixture.play(state, 1, seed, false, true);
            cast += on.lines("cast Gravecrawler").isEmpty() ? 0 : 1;
            stock += off.lines("cast Counterspell").isEmpty() ? 0 : 1;
            weighted += on.lines("cast Counterspell").isEmpty() ? 0 : 1;
        }
        System.out.println("=== last piece of a winning combo (Gravecrawler), 8 seeds: P1 cast it " + cast + " times; countered by the stock AI "
                + stock + ", with combo weights " + weighted);
        assertTrue(cast > 0, "P1 casts Gravecrawler");
        assertEquals(cast, weighted, "every cast of the last piece is countered");
    }
}
