package ru.practicum.gwint_backend.application;

import ru.practicum.gwint_backend.domain.model.PlayerId;

import java.time.Instant;
import java.util.Objects;

public record GuestSession(String sessionId, PlayerId playerId, String nickname, Instant createdAt) {
    public GuestSession{
        Objects.requireNonNull(sessionId, "sessionId cannot be null");
        Objects.requireNonNull(playerId, "playerId cannot be null");
        Objects.requireNonNull(nickname, "nickname cannot be null");
        Objects.requireNonNull(createdAt, "createdAt cannot be null");
    }

    public GuestSession withNickname(String newNickname) {
        return new GuestSession(sessionId, playerId, newNickname, createdAt);
    }
}
