package ru.practicum.gwint_backend.application;

import java.util.Optional;
import java.util.function.UnaryOperator;

public interface GuestSessionRepository {
    Optional<GuestSession> findBySessionId(String sessionId);

    Optional<GuestSession> updateIfPresent(String sessionId, UnaryOperator<GuestSession> updater);

    boolean tryCreateIfUnderLimit(GuestSession guestSession, int maxCount);

    void deleteBySessionId(String sessionId);

    int count();
}
