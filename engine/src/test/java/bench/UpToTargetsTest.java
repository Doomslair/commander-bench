package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import forge.game.zone.ZoneType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Up-to targets (Forge's Game.AI_UP_TO_TARGETS, patch 0043). Seven of Nine, Tertiary Adjunct loots for {T}; discarding a
 * nonland card adds a reflexive trigger that puts charge counters on "up to one target artifact". With no artifact worth
 * charging that trigger fails targeting, and Forge's AI let it veto the whole loot, though choosing no target is legal.
 * About 225 card scripts have such an up-to-target sub-effect. P0's main phase with a nonland card in hand; one turn.
 * The same holds for the enters trigger of a noncreature permanent that is worth having without it: Communal Brewing
 * ("any number of target opponents each draw"), Chainsaw (3 damage to up to one target creature), Warbriar Blessing
 * (the enchanted creature fights up to one target creature) were held on the probe's rich board.
 */
class UpToTargetsTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    private static Fixture.Outcome play(boolean upTo) throws Exception {
        final String state = String.join("\n",
                "turn=3", "activeplayer=p0", "activephase=MAIN1",
                "p0life=40", "p1life=40", "p2life=40", "p3life=40",
                "p0battlefield=Island;Island;Swamp;Seven of Nine, Tertiary Adjunct",
                "p0hand=Hill Giant;Plains;Mountain",
                "p1battlefield=Plains", "p2battlefield=Hill Giant;Plains", "p3battlefield=Island",
                "p0library=" + CardProbeTest.LIBRARY, "p1library=" + Fixture.LIBRARY,
                "p2library=" + Fixture.LIBRARY, "p3library=" + Fixture.LIBRARY);
        return Fixture.play(state, 1, 7, true, true, false, g -> { g.AI_UP_TO_TARGETS = upTo; g.AI_OPEN_DEFENDER = false; }); // Seven of Nine would attack the open P1 instead of looting
    }

    @Test
    void lootsWithoutAnArtifactToCharge() throws Exception {
        final Fixture.Outcome off = play(false);
        final Fixture.Outcome on = play(true);
        final int offDrawn = 40 - off.player(0).getCardsIn(ZoneType.Library).size();
        final int onDrawn = 40 - on.player(0).getCardsIn(ZoneType.Library).size();
        System.out.println("=== Seven of Nine: cards drawn stock " + offDrawn + ", up-to targets " + onDrawn
                + "; graveyard " + off.player(0).getCardsIn(ZoneType.Graveyard).size() + " / " + on.player(0).getCardsIn(ZoneType.Graveyard).size());
        assertEquals(0, offDrawn, "the stock AI never loots");
        assertEquals(1, onDrawn, on.dump());
        assertEquals(1, on.player(0).getCardsIn(ZoneType.Graveyard).size(), "it discards a card");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Communal Brewing", "Chainsaw", "Warbriar Blessing"})
    void castWithoutATargetForItsEntersTrigger(String card) throws Exception {
        final Fixture.Outcome off = Fixture.play(CardProbeTest.board("rich", card, ""), 1, 7, true, true, false, g -> g.AI_UP_TO_TARGETS = false);
        final Fixture.Outcome on = Fixture.play(CardProbeTest.board("rich", card, ""), 1, 7, true, true, false, g -> g.AI_UP_TO_TARGETS = true);
        System.out.println("=== " + card + ": stock " + off.onBattlefield(0, card) + ", up-to targets " + on.onBattlefield(0, card));
        assertEquals(0, off.onBattlefield(0, card), "the stock AI holds it");
        assertEquals(1, on.onBattlefield(0, card), on.dump());
    }
}
