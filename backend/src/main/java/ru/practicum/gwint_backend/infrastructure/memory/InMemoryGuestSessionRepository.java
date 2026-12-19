package ru.practicum.gwint_backend.infrastructure.memory;

import org.springframework.stereotype.Repository;
import ru.practicum.gwint_backend.application.GuestSession;
import ru.practicum.gwint_backend.application.GuestSessionRepository;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

@Repository
public class InMemoryGuestSessionRepository implements GuestSessionRepository {
    private final Map<String, GuestSession> sessions = new HashMap<>();
    private final Object lock = new Object();

    @Override
    public Optional<GuestSession> findBySessionId(String sessionId) {
        synchronized (lock) {
            return Optional.ofNullable(sessions.get(sessionId));
        }
    }

    @Override
    public Optional<GuestSession> updateIfPresent(String sessionId, UnaryOperator<GuestSession> updater) {
        Objects.requireNonNull(updater, "updater cannot be null");
        if (sessionId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            var updated = sessions.computeIfPresent(sessionId, (id, current) ->
                    Objects.requireNonNull(updater.apply(current), "updated session cannot be null"));
            return Optional.ofNullable(updated);
        }
    }

    public void save(GuestSession guestSession) {
        Objects.requireNonNull(guestSession, "GuestSession cannot be null");
        synchronized (lock) {
            sessions.put(guestSession.sessionId(), guestSession);
        }
    }

    @Override
    public boolean tryCreateIfUnderLimit(GuestSession guestSession, int maxCount) {
        Objects.requireNonNull(guestSession, "GuestSession cannot be null");
        synchronized (lock) {
            if (count() >= maxCount || sessions.containsKey(guestSession.sessionId()))
                return false;
            save(guestSession);
            return true;
        }
    }

    @Override
    public void deleteBySessionId(String sessionId) {
        synchronized (lock) {
            if (sessionId == null)
                return;
            sessions.remove(sessionId);
        }
    }

    @Override
    public int count() {
        synchronized (lock) {
            return sessions.size();
        }
    }
}
