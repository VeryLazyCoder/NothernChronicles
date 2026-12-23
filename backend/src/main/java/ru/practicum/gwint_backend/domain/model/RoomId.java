package ru.practicum.gwint_backend.domain.model;

public record RoomId(String id) {
    public RoomId {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("Id cannot be null or blank");
    }
}
