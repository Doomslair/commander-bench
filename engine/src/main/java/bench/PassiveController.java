package bench;

import java.util.List;
import java.util.Map;

import forge.LobbyPlayer;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.spellability.SpellAbility;
import forge.util.collect.FCollectionView;

/**
 * A passive opponent: never plays lands or spells, never activates abilities, never attacks or blocks, never
 * pays optional costs ("unless that player pays ...") and declines every optional action. Choices the rules force
 * on it (which card to discard or sacrifice to the pilot's effect) are made by Forge's AI.
 */
public class PassiveController extends PlayerControllerAi {
    private final TrialContext ctx;

    public PassiveController(Game game, Player p, LobbyPlayer lp, TrialContext ctx) {
        super(game, p, lp);
        this.ctx = ctx;
    }

    @Override
    public Player chooseStartingPlayer(boolean isFirstGame) {
        if (ctx != null && !getGame().isSimulationCopy()) {
            return TrialSetup.setupOnce(ctx, getGame());
        }
        return super.chooseStartingPlayer(isFirstGame);
    }

    @Override
    public boolean mulliganKeepHand(Player firstPlayer, int cardsToReturn) {
        return true;
    }

    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        return null;
    }

    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        // never attacks
    }

    @Override
    public void declareBlockers(Player defender, Combat combat) {
        // never blocks
    }

    @Override
    public boolean confirmAction(SpellAbility sa, PlayerActionConfirmMode mode, String message, List<String> options,
                                 Card cardToShow, Map<String, Object> params) {
        return false;
    }

    @Override
    public boolean confirmPayment(CostPart costPart, String prompt, SpellAbility sa) {
        return false;
    }

    @Override
    public boolean payCostToPreventEffect(Cost cost, SpellAbility sa, boolean alreadyPaid, FCollectionView<Player> allPayers) {
        return false;
    }

    @Override
    public boolean playSaFromPlayEffect(SpellAbility tgtSA) {
        return false;
    }
}
