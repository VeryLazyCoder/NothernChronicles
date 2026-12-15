package ru.practicum.gwint_backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.practicum.gwint_backend.domain.rules.CardCatalog;
import ru.practicum.gwint_backend.domain.rules.DeckFactory;
import ru.practicum.gwint_backend.domain.rules.GameEngine;
import ru.practicum.gwint_backend.domain.rules.ScoreCalculator;
import ru.practicum.gwint_backend.infrastructure.catalog.JsonCardCatalog;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.random.RandomGenerator;

@Configuration
public class DomainConfig {
    @Bean
    public CardCatalog cardCatalog() {
        return new JsonCardCatalog();
    }

    @Bean
    public ScoreCalculator scoreCalculator(CardCatalog cardCatalog) {
        return new ScoreCalculator(cardCatalog);
    }

    @Bean
    public DeckFactory deckFactory(CardCatalog cardCatalog) {
        return new DeckFactory(cardCatalog);
    }

    @Bean
    public GameEngine gameEngine(CardCatalog cardCatalog, ScoreCalculator scoreCalculator, DeckFactory deckFactory) {
        return new GameEngine(cardCatalog, scoreCalculator, deckFactory);
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public RandomGenerator secureRandomGenerator() {
        return new SecureRandom();
    }
}
