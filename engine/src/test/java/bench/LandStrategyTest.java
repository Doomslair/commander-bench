package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.game.zone.ZoneType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Lands as a strategic resource, from the Omnath (fetch landfall) and Necrobloom (dredge landfall) decks: whether the AI
 * gets the landfall triggers, land drops and graveyard value these decks are built around, not merely whether it plays a
 * land. One turn from P0's first main phase (or upkeep, for dredge), with the opponents idle.
 * <p>
 * Landfall land choice is patch 0046 (Game.AI_LANDFALL_LANDS): with a landfall payoff in play, a fetchland it can crack
 * this turn is played before a basic. The other cases already worked and are kept as regression checks, including the
 * negative ones where the fetchland must not be preferred (nothing to find, a life cost that would kill).
 */
class LandStrategyTest {

    /** Fetchable lands (Breeding Pool, Ketria Triome, basics) among spells. */
    private static final String LIBRARY = String.join(";", java.util.Collections.nCopies(2,
            "Hill Giant;Divination;Breeding Pool;Ketria Triome;Forest;Island;Plains;Mountain;Swamp;Grizzly Bears"));
    /** No Forest or Island card: Misty Rainforest finds nothing. */
    private static final String NO_FOREST_OR_ISLAND = String.join(";", java.util.Collections.nCopies(2,
            "Hill Giant;Divination;Plains;Mountain;Swamp;Grizzly Bears"));

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static String state(String phase, int life, String battlefield, String hand, String graveyard, String library) {
        return String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=" + phase,
                "p0life=" + life, "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=" + battlefield, "p0hand=" + hand, "p0graveyard=" + graveyard, "p0library=" + library,
                "p1battlefield=Hill Giant;Forest", "p2battlefield=Plains", "p3battlefield=Island",
                "p1library=" + Fixture.LIBRARY, "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
    }

    private static Fixture.Outcome play(String state, boolean landfallLands) throws Exception {
        return Fixture.play(state, 1, 7, true, true, false, g -> g.AI_LANDFALL_LANDS = landfallLands);
    }

    private static int triggers(Fixture.Outcome o, String payoff) {
        return o.count("P0 triggered " + java.util.regex.Pattern.quote(payoff) + "$");
    }

    private static boolean played(Fixture.Outcome o, String land) {
        return o.count("P0 played " + java.util.regex.Pattern.quote(land) + " \\(") > 0;
    }

    // ---- landfall land choice (patch 0046) ----

    @Test
    void omnathPlaysTheFetchlandForASecondLandfall() throws Exception {
        final String s = state("MAIN1", 40, "Omnath, Locus of Creation;Forest;Island;Plains;Mountain",
                "Forest;Misty Rainforest;Hill Giant", "", LIBRARY);
        final Fixture.Outcome off = play(s, false), on = play(s, true);
        System.out.println("=== Omnath, one land drop: landfall triggers stock " + triggers(off, "Omnath, Locus of Creation")
                + ", landfall lands " + triggers(on, "Omnath, Locus of Creation"));
        assertEquals(1, triggers(off, "Omnath, Locus of Creation"), "stock: the basic, one trigger");
        assertTrue(played(on, "Misty Rainforest"), on.dump());
        assertEquals(2, triggers(on, "Omnath, Locus of Creation"), on.dump());
        // the second trigger's {R}{G}{W}{U} paid for Hill Giant: every land P0 had stays untapped
        assertEquals(1, on.onBattlefield(0, "Hill Giant"), on.dump());
        assertEquals(0, on.player(0).getCardsIn(ZoneType.Battlefield).stream()
                .filter(c -> c.isBasicLand() && c.isTapped()).count(), on.dump());
    }

    @Test
    void necrobloomPlaysASelfSacrificingFetchland() throws Exception {
        final String s = state("MAIN1", 40, "The Necrobloom;Forest;Swamp;Plains", "Forest;Brokers Hideout;Grizzly Bears", "", LIBRARY);
        final Fixture.Outcome off = play(s, false), on = play(s, true);
        System.out.println("=== Necrobloom, Brokers Hideout or Forest: plants stock " + off.onBattlefield(0, "Plant Token")
                + ", landfall lands " + on.onBattlefield(0, "Plant Token"));
        assertEquals(1, off.onBattlefield(0, "Plant Token"));
        assertEquals(2, on.onBattlefield(0, "Plant Token"), on.dump());
    }

    @Test
    void lotusCobraPlaysTheFetchland() throws Exception {
        final String s = state("MAIN1", 40, "Lotus Cobra;Forest;Island;Mountain", "Forest;Misty Rainforest;Hill Giant", "", LIBRARY);
        final Fixture.Outcome off = play(s, false), on = play(s, true);
        assertEquals(1, triggers(off, "Lotus Cobra"));
        assertEquals(2, triggers(on, "Lotus Cobra"), on.dump());
    }

    @Test
    void noFetchlandPreferenceWhenItCannotHelp() throws Exception {
        // nothing to find, a life cost that would kill, no landfall payoff: the basic, as before
        final String nothing = state("MAIN1", 40, "Omnath, Locus of Creation;Forest;Island;Plains;Mountain",
                "Forest;Misty Rainforest;Hill Giant", "", NO_FOREST_OR_ISLAND);
        final String oneLife = state("MAIN1", 1, "Omnath, Locus of Creation;Forest;Island;Plains;Mountain",
                "Forest;Misty Rainforest;Hill Giant", "", LIBRARY);
        final String noPayoff = state("MAIN1", 40, "Forest;Island;Plains;Mountain", "Forest;Misty Rainforest;Hill Giant", "", LIBRARY);
        for (String s : new String[] {nothing, oneLife, noPayoff}) {
            final Fixture.Outcome on = play(s, true);
            assertTrue(played(on, "Forest"), on.dump());
            assertEquals(0, on.count("P0 activated Misty Rainforest"), on.dump());
        }
    }

    // ---- land interactions that already worked (regression checks) ----

    @Test
    void exploreAndFetchGiveOmnathItsThirdTrigger() throws Exception {
        final Fixture.Outcome o = play(state("MAIN1", 40, "Omnath, Locus of Creation;Exploration;Forest;Island;Plains;Mountain",
                "Misty Rainforest;Forest;Hill Giant", "", LIBRARY), true);
        assertEquals(3, triggers(o, "Omnath, Locus of Creation"), o.dump());
        for (int seat = 1; seat < 4; seat++) {
            assertTrue(o.player(seat).getLife() <= 36, "the third trigger deals 4 to each opponent\n" + o.dump());
        }
    }

    @Test
    void azusaPlaysThreeLands() throws Exception {
        final Fixture.Outcome o = play(state("MAIN1", 40, "Azusa, Lost but Seeking;Forest;Island",
                "Forest;Island;Plains;Hill Giant", "", LIBRARY), true);
        assertEquals(3, o.count("P0 played "), o.dump());
    }

    @Test
    void fetchlandsAreReplayedFromTheGraveyard() throws Exception {
        final Fixture.Outcome crucible = play(state("MAIN1", 40,
                "Omnath, Locus of Creation;Crucible of Worlds;Forest;Island;Plains;Mountain", "Hill Giant",
                "Misty Rainforest;Divination", LIBRARY), true);
        assertEquals(2, triggers(crucible, "Omnath, Locus of Creation"), crucible.dump());
        final Fixture.Outcome ramunap = play(state("MAIN1", 40,
                "The Necrobloom;Ramunap Excavator;Forest;Swamp;Plains;Forest", "Hill Giant",
                "Verdant Catacombs;Divination", LIBRARY), true);
        assertEquals(2, ramunap.onBattlefield(0, "Plant Token"), ramunap.dump());
    }

    @Test
    void lifeFromTheLoamIsDredgedAndCast() throws Exception {
        final Fixture.Outcome o = play(state("UPKEEP", 40, "Forest;Forest;Swamp", "Hill Giant",
                "Life from the Loam;Forest;Island;Swamp", LIBRARY), true);
        assertEquals(1, o.count("P0 milled .* and "), "dredged instead of drawing\n" + o.dump());
        assertEquals(1, o.count("P0 cast Life from the Loam"), o.dump());
        assertEquals(1, o.count("P0 played "), "and played a land it returned\n" + o.dump());
    }

    @Test
    void necrobloomDredgesALandAndPlaysIt() throws Exception {
        final Fixture.Outcome o = play(state("UPKEEP", 40, "The Necrobloom;Forest;Swamp;Plains;Forest;Forest", "Grizzly Bears",
                "Forest;Plains;Swamp;Hill Giant", LIBRARY), true);
        assertEquals(1, o.count("P0 milled "), "dredge 2 instead of drawing\n" + o.dump());
        assertEquals(1, o.onBattlefield(0, "Plant Token"), o.dump());
    }

    @Test
    void noFetchAtOneLife() throws Exception {
        final Fixture.Outcome o = play(state("MAIN1", 1, "Forest;Island;Plains;Misty Rainforest", "Hill Giant", "", LIBRARY), true);
        assertEquals(0, o.count("P0 activated Misty Rainforest"), o.dump());
        assertEquals(1, o.player(0).getLife());
    }
}
