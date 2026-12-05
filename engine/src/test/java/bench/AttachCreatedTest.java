package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import forge.game.card.Card;
import forge.game.zone.ZoneType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Attach to what the ability made (Forge's Game.AI_ATTACH_CREATED, patch 0044). Cloudform manifests the top card of the
 * library and attaches itself to it; Cryptic Coat cloaks it; Killer's Mask manifests dread. The attach step names the
 * card the step before remembers, which does not exist while the AI judges the trigger, so the AI held all three.
 * Probe's rich board; one turn.
 */
class AttachCreatedTest {

    @BeforeAll
    static void boot() {
        ForgeRuntime.init();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cloudform", "Cryptic Coat", "Killer's Mask"})
    void castAndAttachedToTheFaceDownCard(String card) throws Exception {
        final Fixture.Outcome off = Fixture.play(CardProbeTest.board("rich", card, ""), 1, 7, true, true, false, g -> g.AI_ATTACH_CREATED = false);
        final Fixture.Outcome on = Fixture.play(CardProbeTest.board("rich", card, ""), 1, 7, true, true, false, g -> g.AI_ATTACH_CREATED = true);
        System.out.println("=== " + card + ": stock " + off.onBattlefield(0, card) + ", attach created " + on.onBattlefield(0, card));
        assertEquals(0, off.onBattlefield(0, card), "the stock AI holds it");
        assertEquals(1, on.onBattlefield(0, card), on.dump());
        final Card c = on.player(0).getCardsIn(ZoneType.Battlefield).stream().filter(x -> x.getName().equals(card)).findFirst().orElseThrow();
        assertTrue(c.isAttachedToEntity() && c.getEntityAttachedTo() instanceof Card host && host.isFaceDown(),
                card + " is attached to the face-down card: " + c.getEntityAttachedTo());
    }
}
