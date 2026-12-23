package ru.practicum.gwint_backend.transport.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = false)
public record SessionRequest(String nickname) {
}
