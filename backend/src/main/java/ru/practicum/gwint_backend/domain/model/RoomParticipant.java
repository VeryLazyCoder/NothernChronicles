package ru.practicum.gwint_backend.domain.model;

import java.util.Objects;

public record RoomParticipant(PlayerId playerId, String name) {
    public RoomParticipant{
        Objects.requireNonNull(playerId, "Player id cannot be null");
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("Name cannot be null or blank");
    }
}
