package ru.practicum.gwint_backend.domain.rules;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.practicum.gwint_backend.domain.command.DomainCommand;
import ru.practicum.gwint_backend.domain.command.PassCommand;
import ru.practicum.gwint_backend.domain.command.PlayCardCommand;
import ru.practicum.gwint_backend.domain.command.ReadyNextRoundCommand;
import ru.practicum.gwint_backend.domain.model.*;
import ru.practicum.gwint_backend.infrastructure.catalog.JsonCardCatalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

public class GameEngineDeterminismTests {
    private final DeckFactory deckFactory = new DeckFactory();
    private final CardCatalog catalog = new JsonCardCatalog();
    private final ScoreCalculator calculator = new ScoreCalculator(catalog);

    private GameEngine gameEngine;
    private PlayerId player1;
    private PlayerId player2;

    @BeforeEach
    void setUp() {
        gameEngine = new GameEngine(catalog, calculator, deckFactory);
        player1 = new PlayerId("Player 1");
        player2 = new PlayerId("Player 2");
    }

    @DisplayName("Стресс-тест детерминизма и инвариантов на 100 случайных партиях")
    @Test
    void checkDeterminismAndInvariantsAcross100RandomMatches() {
        for (int i = 0; i < 100; i++) {
            var firstRun = simulateRandomMatch(i);
            var secondRun = simulateRandomMatch(i);

            assertEquals(firstRun, secondRun,
                    "Матч с одинаковым seed=" + i + " должен воспроизводиться детерминированно");
        }
    }

    private MatchState simulateRandomMatch(long seed) {
        var dealRng = new Random(seed);
        var moveRng = new Random(seed + 10_000L);
        var starter = dealRng.nextBoolean() ? player1 : player2;
        var state = gameEngine.start(
                new MatchId("Stress match " + seed),
                player1,
                player2,
                "Geralt",
                "Yen",
                dealRng,
                starter
        );

        int steps = 0;
        long expectedRevision = 0;
        assertMatchStepInvariants(state, expectedRevision, seed);

        while (state.phase() != MatchPhase.MATCH_OVER) {
            assertTrue(++steps < 100, "Партия превысила лимит в 100 шагов, seed=" + seed);

            if (state.phase() == MatchPhase.ROUND_OVER) {
                var readyPlayers = state.ready();
                var readyActor = state.players().stream()
                        .map(PlayerState::id)
                        .filter(id -> !readyPlayers.contains(id))
                        .findFirst()
                        .orElseThrow();
                state = gameEngine.apply(state, readyActor, new ReadyNextRoundCommand());
            } else {
                var actorId = state.activePlayerId();
                assertNotNull(actorId, "В фазе PLAYING activePlayerId не должен быть null, seed=" + seed);
                var actor = getPlayer(state, actorId);
                var validCommands = collectValidInRoundCommands(state, actor);
                var chosenCommand = validCommands.get(moveRng.nextInt(validCommands.size()));
                state = gameEngine.apply(state, actorId, chosenCommand);
            }

            expectedRevision++;
            assertMatchStepInvariants(state, expectedRevision, seed);
        }

        assertEquals(MatchOutcome.COMPLETED, state.outcome());
        assertFalse(state.results().isEmpty());
        assertTrue(state.results().size() <= 3);
        assertTrue(state.players().stream().anyMatch(p -> p.lives() == 0));
        if (state.players().stream().allMatch(p -> p.lives() == 0)) {
            assertNull(state.winner());
        } else {
            assertNotNull(state.winner());
            assertTrue(getPlayer(state, state.winner()).lives() > 0);
        }

        return state;
    }

    private List<DomainCommand> collectValidInRoundCommands(MatchState state, PlayerState actor) {
        var commands = new ArrayList<DomainCommand>();
        commands.add(new PassCommand());

        for (var card : actor.hand()) {
            var def = catalog.get(card.cardId());
            switch (def.cardType()) {
                case UNIT -> commands.add(new PlayCardCommand(card.instanceId(), def.row()));
                case WEATHER -> {
                    if (!state.weather().contains(def.row())) {
                        commands.add(new PlayCardCommand(card.instanceId(), null));
                    }
                }
                case CLEAR -> {
                    if (!state.weather().isEmpty()) {
                        commands.add(new PlayCardCommand(card.instanceId(), null));
                    }
                }
                case HORN -> {
                    for (var row : Row.values()) {
                        boolean hasHornInRow = actor.horns().stream().anyMatch(h -> h.row() == row);
                        if (!hasHornInRow) {
                            commands.add(new PlayCardCommand(card.instanceId(), row));
                        }
                    }
                }
            }
        }
        return commands;
    }

    private void assertMatchStepInvariants(MatchState state, long expectedRevision, long seed) {
        assertTrue(MatchInvariants.validate(state, catalog), "Нарушены инварианты на seed=" + seed);
        assertEquals(expectedRevision, state.revision(), "Неверная ревизия на seed=" + seed);
        assertTrue(state.round() >= 1 && state.round() <= 3, "Раунд вне [1..3], seed=" + seed);

        var matchCardIds = new HashSet<InstanceId>();
        for (var p : state.players()) {
            assertTrue(p.lives() >= 0 && p.lives() <= 2, "Жизни вне [0..2], seed=" + seed);

            var playerCards = new ArrayList<CardInstance>();
            playerCards.addAll(p.hand());
            playerCards.addAll(p.deck());
            playerCards.addAll(p.discardedCards());
            playerCards.addAll(p.board().allCards());
            p.horns().forEach(h -> playerCards.add(h.card()));

            assertEquals(30, playerCards.size(), "У игрока должно быть ровно 30 карт, seed=" + seed);
            var uniqueIds = playerCards.stream().map(CardInstance::instanceId).collect(Collectors.toSet());
            assertEquals(30, uniqueIds.size(), "У игрока должны быть 30 уникальных instanceId, seed=" + seed);
            matchCardIds.addAll(uniqueIds);
        }
        assertEquals(60, matchCardIds.size(), "В матче должно быть 60 уникальных карт, seed=" + seed);
    }

    private static PlayerState getPlayer(MatchState state, PlayerId playerId) {
        return state.players().stream()
                .filter(p -> p.id().equals(playerId))
                .findFirst()
                .orElseThrow();
    }
}
