package ru.practicum.gwint_backend.application;

import ru.practicum.gwint_backend.domain.model.PlayerId;

public interface ActiveParticipationChecker {
    boolean isBusy(PlayerId playerId);
}
