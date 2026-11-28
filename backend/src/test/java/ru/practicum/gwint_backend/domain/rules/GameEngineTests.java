package ru.practicum.gwint_backend.domain.rules;
import org.junit.jupiter.api.*;
import ru.practicum.gwint_backend.domain.command.PassCommand;
import ru.practicum.gwint_backend.domain.command.PlayCardCommand;
import ru.practicum.gwint_backend.domain.command.ReadyNextRoundCommand;
import ru.practicum.gwint_backend.domain.error.ErrorCode;
import ru.practicum.gwint_backend.domain.error.RuleViolationException;
import ru.practicum.gwint_backend.domain.model.*;
import ru.practicum.gwint_backend.infrastructure.catalog.JsonCardCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class GameEngineTests {
    private final DeckFactory deckFactory = new DeckFactory();
    private final CardCatalog catalog = new JsonCardCatalog();
    private final ScoreCalculator calculator = new ScoreCalculator(catalog);

    private GameEngine gameEngine;
    private MatchState match;
    private PlayerId  player1;
    private PlayerId player2;
    @BeforeEach
    public void setUp()
    {
        gameEngine = new GameEngine(catalog, calculator, deckFactory);
        player1 = new PlayerId("Player 1");
        player2 = new PlayerId("Player 2");
        match = gameEngine.start(new MatchId("Test match"), player1,
                player2, "Geralt","Yen", new Random(67), player1);
    }
    @Test
    @DisplayName("Проверка корректности ходов для всех 4-х типов карт и возможности совершать несколько ходов после паса соперника")
    void checkCorrectActionsAndPossibilityToActMultipleTimesAfterOpponentPassed()
    {
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(1, match.revision());
        assertTrue(match.players().get(0).isPassed());

        match = ensureInHand(new CardId("wolf"), match, player2);
        var instanceId = getCardInstanceIdFromPlayerHand(new CardId("wolf"), match, player2);
        match = gameEngine.apply(match, player2, new PlayCardCommand(instanceId, Row.MELEE));
        var p2 = getPlayer(match, player2);
        assertEquals(2, match.revision());
        assertEquals(9, p2.hand().size());
        assertEquals(1, p2.board().totalSize());
        assertTrue(p2.board().meleeRow().contains(new CardInstance(new CardId("wolf"), instanceId)));

        match = playCard(match, player2, "horn", Row.MELEE);
        p2 = getPlayer(match, player2);
        assertEquals(3, match.revision());
        assertEquals(8, p2.hand().size());
        assertEquals(1, p2.board().totalSize());
        assertEquals(1, p2.horns().size());
        assertEquals(Row.MELEE, p2.horns().get(0).row());

        match = playCard(match, player2, "frost", null);
        p2 = getPlayer(match, player2);
        assertEquals(4, match.revision());
        assertEquals(7, p2.hand().size());
        assertEquals(1, p2.discardedCards().size());
        assertEquals(1, match.weather().size());
        assertTrue(match.weather().contains(Row.MELEE));

        match = playCard(match, player2, "clear", null);
        p2 = getPlayer(match, player2);
        assertEquals(5, match.revision());
        assertEquals(6, p2.hand().size());
        assertEquals(2, p2.discardedCards().size());
        assertEquals(0, match.weather().size());
    }

    @DisplayName("Проверка автопаса после розыгрыша всех карт")
    @Test
    void checkAutoPassWithEmptyHand()
    {
        match = gameEngine.apply(match, player1, new PassCommand());
        match = playCard(match, player2, "wolf", Row.MELEE);
        match = playCard(match, player2, "wolf", Row.MELEE);
        match = playCard(match, player2, "wolf", Row.MELEE);
        match = playCard(match, player2, "rider", Row.MELEE);
        match = playCard(match, player2, "rider", Row.MELEE);
        match = playCard(match, player2, "rider", Row.MELEE);
        match = playCard(match, player2, "warden", Row.MELEE);
        match = playCard(match, player2, "warden", Row.MELEE);
        match = playCard(match, player2, "warden", Row.MELEE);
        match = playCard(match, player2, "catapult", Row.SIEGE);
        var p2 = getPlayer(match, player2);
        assertTrue(p2.isPassed());
        assertNull(match.activePlayerId());
    }

    @DisplayName("Проверка выброса ошибки при попытке пойти не в свой ход")
    @Test
    void checkRaisingNotYourTurnException()
    {
        var exception = assertThrows(RuleViolationException.class, () -> gameEngine.apply(match, player2, new PassCommand()));
        assertEquals(ErrorCode.NOT_YOUR_TURN, exception.getErrorCode());
    }

    @DisplayName("Проверка выброса ошибки при попытке сыграть не свою карту")
    @Test
    void checkRaisingNotYourCardException()
    {
        var exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new PlayCardCommand(new InstanceId("unexisting"), Row.MELEE)));
        assertEquals(ErrorCode.CARD_NOT_IN_HAND, exception.getErrorCode());
    }

    @DisplayName("Проверка выброса ошибки при попытке сыграть ясное небо на стол без погоды. Изначальное состояние матча " +
            "не должно измениться")
    @Test
    void checkRaisingNothingWeatherToClearException()
    {
        var card = new CardId("clear");
        match = ensureInHand(card, match, player1);
        var originalMatch = match;
        var instanceId = getCardInstanceIdFromPlayerHand(card, match, player1);
        var exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new PlayCardCommand(instanceId, null)));
        assertEquals(ErrorCode.INVALID_TARGET, exception.getErrorCode());
        assertEquals(originalMatch, match);
    }

    @DisplayName("Проверка выброса ошибки при попытке сыграть одну и ту же погоду")
    @Test
    void checkRaisingAlreadyContainsWeatherException()
    {
        var card = new CardId("frost");
        match = ensureInHand(card, match, player1);
        var instanceId1 = getCardInstanceIdFromPlayerHand(card, match, player1);
        match = ensureInHand(card, match, player2);
        var instanceId2 = getCardInstanceIdFromPlayerHand(card, match, player2);
        match = gameEngine.apply(match, player1, new PlayCardCommand(instanceId1, Row.MELEE));
        var exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player2, new PlayCardCommand(instanceId2, Row.MELEE)));
        assertEquals(ErrorCode.EFFECT_ALREADY_ACTIVE, exception.getErrorCode());
    }

    @DisplayName("Проверка выброса ошибки при попытке выставить карту не в свой ряд")
    @Test
    void checkRaisingInvalidRowException()
    {
        var card = new CardId("wolf");
        match = ensureInHand(card, match, player1);
        var instanceId = getCardInstanceIdFromPlayerHand(card, match, player1);
        var exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new PlayCardCommand(instanceId, Row.RANGED)));
        assertEquals(ErrorCode.INVALID_TARGET, exception.getErrorCode());
    }

    @DisplayName("Две победы одной стороны, проверка корректного перехода между раундами")
    @Test
    void checkVictoryAfterWinningTwoRoundsByOnePlayer()
    {
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.ROUND_OVER, match.phase());
        assertEquals(1, match.results().size());
        assertEquals(2, match.players().getFirst().lives());
        assertEquals(1, match.players().get(1).lives());
        assertThrows(RuleViolationException.class, () -> gameEngine.apply(match, player2, new PassCommand()));

        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());
        assertEquals(MatchPhase.ROUND_OVER, match.phase());
        assertEquals(1, match.players().getFirst().board().allCards().size());
        assertEquals(1, match.round());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        assertEquals(MatchPhase.PLAYING, match.phase());
        assertEquals(2, match.round());
        assertEquals(match.activePlayerId(), match.starterId());
        assertEquals(player2, match.starterId());
        assertEquals(0, match.players().getFirst().board().allCards().size());

        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.MATCH_OVER, match.phase());
        assertEquals(player1, match.winner());
        assertEquals(0, match.players().get(1).lives());
        assertEquals(2, match.results().size());
    }

    @DisplayName("Проверка победы в 3м раунде при счёте 1-1")
    @Test
    void checkVictoryInThirdRoundAfterOneOneScore(){
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        assertEquals(1, getPlayer(match, player2).lives());
        assertEquals(2, getPlayer(match, player1).lives());

        match = playCard(match, player2, "wolf", Row.MELEE);
        match = playCard(match, player1, "warden", Row.MELEE);
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        assertEquals(1, getPlayer(match, player2).lives());
        assertEquals(1, getPlayer(match, player1).lives());

        match = playCard(match, player1, "wolf", Row.MELEE);
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.MATCH_OVER, match.phase());
        assertNotNull(match.winner());
        assertEquals(player1, match.winner());
    }

    @DisplayName("Проверка смены начинающего раунд при изначальном пасе и взаимный проигрыш после взаимных пасов" +
            " во втором раунде")
    @Test
    void checkChangingActivePlayerAfterDrawInRoundAndMutualDefeat(){
        match = gameEngine.apply(match, player1, new PassCommand());
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());
        assertEquals(1, getPlayer(match, player2).lives());
        assertEquals(1, getPlayer(match, player1).lives());
        assertTrue(match.results().getFirst().winner().isEmpty());
        assertEquals(player2, match.starterId());

        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.MATCH_OVER, match.phase());
        assertEquals(2, match.results().size());
        assertNull(match.winner());
    }

    @DisplayName("Проверка выдачи автопаса и перехода хода при пустой руке в начале раунда.")
    @Test
     void checkAutoPassAndChangeTurnIfPlayerHasEmptyHand(){
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = playCard(match, player2, "hero", Row.MELEE);
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = playCard(match, player2, "catapult", Row.SIEGE);
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = gameEngine.apply(match, player2, new PassCommand());
        match = playCard(match, player1, "warden", Row.MELEE);
        match = playCard(match, player1, "warden", Row.MELEE);
        match = playCard(match, player1, "warden", Row.MELEE);
        match = playCard(match, player1, "rider", Row.MELEE);
        match = playCard(match, player1, "rider", Row.MELEE);
        match = playCard(match, player1, "rider", Row.MELEE);
        match = playCard(match, player1, "frost", null);
        assertEquals(MatchPhase.ROUND_OVER, match.phase());
        assertEquals(1, getPlayer(match, player1).lives());

        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());
        assertEquals(player1, match.starterId());
        assertTrue(getPlayer(match, player1).isPassed());
        assertEquals(player2, match.activePlayerId());
        assertEquals(MatchPhase.PLAYING, match.phase());
    }

    @DisplayName("Проверка авторассчёта раунда и его завершении при пустой руке у обоих игроков")
    @Test
    void checkAutoEndingRoundIfItStartedEmptyHanded(){
        match = playCard(match, player1, "wolf", Row.MELEE);
        match = match.withUpdatedPlayer(getPlayerWithEmptyHand(match, player1));
        match = match.withUpdatedPlayer(getPlayerWithEmptyHand(match, player2));
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.ROUND_OVER, match.phase());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());

        assertEquals(MatchPhase.MATCH_OVER, match.phase());
        assertNotNull(match.winner());
        assertEquals(player1, match.winner());
    }

    @DisplayName("Проверка обработки различных ошибок")
    @Test
    void checkCorrectHandlingDifferentCommandExceptions(){
        var exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, new PlayerId("Unexisting"), new PassCommand()));
        assertEquals(ErrorCode.FORBIDDEN, exception.getErrorCode());

        assertEquals(MatchPhase.PLAYING, match.phase());
        exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new ReadyNextRoundCommand()));
        assertEquals(ErrorCode.INVALID_PHASE, exception.getErrorCode());

        match = gameEngine.apply(match, player1, new PassCommand());
        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new ReadyNextRoundCommand());
        exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new ReadyNextRoundCommand()));
        assertEquals(ErrorCode.ALREADY_READY, exception.getErrorCode());
        match = gameEngine.apply(match, player2, new ReadyNextRoundCommand());

        match = gameEngine.apply(match, player2, new PassCommand());
        match = gameEngine.apply(match, player1, new PassCommand());
        assertEquals(MatchPhase.MATCH_OVER, match.phase());
        exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new PassCommand()));
        assertEquals(ErrorCode.INVALID_PHASE, exception.getErrorCode());
        exception = assertThrows(RuleViolationException.class,
                () -> gameEngine.apply(match, player1, new PlayCardCommand(new InstanceId(""), Row.MELEE)));
        assertEquals(ErrorCode.INVALID_PHASE, exception.getErrorCode());
    }

    private MatchState playCard(MatchState state, PlayerId playerId, String cardName, Row row) {
        var cardId = new CardId(cardName);
        var stateWithCard = ensureInHand(cardId, state, playerId);
        var instanceId = getCardInstanceIdFromPlayerHand(cardId, stateWithCard, playerId);
        return gameEngine.apply(stateWithCard, playerId, new PlayCardCommand(instanceId, row));
    }

    private MatchState ensureInHand(CardId cardToEnsure, MatchState state, PlayerId playerId){
        var player = getPlayer(state, playerId);

        if (player.hand().stream().anyMatch(cd -> cd.cardId().equals(cardToEnsure)))
            return state;

        var cardToReplaceFromDeck = player.deck().stream().filter(cd -> cd.cardId().equals(cardToEnsure))
                .findFirst().orElseThrow();
        var newDeck = new ArrayList<>(player.deck());
        newDeck.remove(cardToReplaceFromDeck);
        var newHand = new ArrayList<>(player.hand());
        var cardToReplaceFromHand = newHand.removeFirst();
        newHand.add(cardToReplaceFromDeck);
        newDeck.add(cardToReplaceFromHand);

        player = player.withHand(newHand).withDeck(newDeck);
        return state.withUpdatedPlayer(player);
    }

    private static PlayerState getPlayer(MatchState state, PlayerId playerId) {
        return state.players().stream()
                .filter(p -> p.id().equals(playerId))
                .findFirst()
                .orElseThrow();
    }

    private InstanceId getCardInstanceIdFromPlayerHand(CardId cardToFind, MatchState state, PlayerId playerId)
    {
        var player = getPlayer(state, playerId);

        return player.hand().stream()
                .filter(c -> c.cardId().equals(cardToFind))
                .findFirst()
                .orElseThrow()
                .instanceId();
    }

    private PlayerState getPlayerWithEmptyHand(MatchState state, PlayerId playerId)
    {
        var player = getPlayer(state, playerId);
        var newDeck = new ArrayList<>(player.deck());
        newDeck.addAll(player.hand());
        return player.withDeck(newDeck).withHand(List.of());
    }
}
