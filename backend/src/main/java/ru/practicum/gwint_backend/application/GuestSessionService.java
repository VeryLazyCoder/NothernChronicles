package ru.practicum.gwint_backend.application;

import org.springframework.stereotype.Service;
import ru.practicum.gwint_backend.application.exceptions.InvalidNicknameException;
import ru.practicum.gwint_backend.application.exceptions.SessionLimitExceededException;
import ru.practicum.gwint_backend.config.AppProperties;
import ru.practicum.gwint_backend.domain.model.PlayerId;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

@Service
public class GuestSessionService {
    public record SessionOutcome(GuestSession guestSession, boolean created) {
    }
    private final GuestSessionRepository repository;
    private final ActiveParticipationChecker checker;
    private final AppProperties appProperties;
    private final Clock clock;

    public GuestSessionService(GuestSessionRepository repository, ActiveParticipationChecker checker,
                               AppProperties appProperties, Clock clock) {
        this.repository = repository;
        this.clock = clock;
        this.checker = checker;
        this.appProperties = appProperties;
    }

    public String normalizeNickname(String nickname) {
        if (nickname == null || nickname.isEmpty())
            throw new InvalidNicknameException("Nickname cannot be null or empty");
        var trimmed = nickname.strip();
        var codePointCount = trimmed.codePointCount(0, trimmed.length());
        if (codePointCount > 24 || codePointCount < 2)
            throw new InvalidNicknameException("Nickname is too long or too short");

        var hasForbidden = trimmed.codePoints().anyMatch(cp ->
                Character.isISOControl(cp)
                        || Character.getType(cp) == Character.FORMAT
                        || Character.getType(cp) == Character.LINE_SEPARATOR
                        || Character.getType(cp) == Character.PARAGRAPH_SEPARATOR
        );
        if (hasForbidden)
            throw new InvalidNicknameException("Forbidden character in nickname");
        return trimmed;
    }

    public SessionOutcome createOrUpdateSession(String sessionId, String name) {
        var normalizedNickname = normalizeNickname(name);
        if (sessionId == null || sessionId.isBlank()) {
            return handleNewSession(normalizedNickname);
        }

        var existingOpt = repository.findBySessionId(sessionId);
        if (existingOpt.isEmpty()) {
            return handleNewSession(normalizedNickname);
        }

        var existing = existingOpt.get();
        if (checker.isBusy(existing.playerId())) {
            return new SessionOutcome(existing, false);
        }

        return repository.updateIfPresent(sessionId, current -> current.withNickname(normalizedNickname))
                .map(updated -> new SessionOutcome(updated, false))
                .orElseGet(() -> handleNewSession(normalizedNickname));
    }

    public void removeSession(String sessionId) {
        repository.deleteBySessionId(sessionId);
    }

    public Optional<GuestSession> findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return repository.findBySessionId(sessionId);
    }

    private SessionOutcome handleNewSession(String nickname) {
        var playerId = new PlayerId(UUID.randomUUID().toString());
        var sessionId = UUID.randomUUID().toString();

        var session = new GuestSession(sessionId, playerId, nickname, clock.instant());
        if (repository.tryCreateIfUnderLimit(session, appProperties.session().maxActive()))
            return new SessionOutcome(session, true);
        throw new SessionLimitExceededException("Session limit reached");
    }
}
