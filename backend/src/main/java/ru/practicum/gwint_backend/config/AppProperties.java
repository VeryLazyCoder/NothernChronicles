package ru.practicum.gwint_backend.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(@NotNull @Valid Cors cors,
                            @NotNull @Valid Session session,
                            @NotNull @Valid Room room,
                            @NotNull @Valid Match match) {
    public record Cors(@NotNull List<String> allowedOrigins){
        public Cors{
            allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
            if (allowedOrigins.stream().anyMatch(origin -> origin.isBlank() || origin.trim().equals("*")))
                throw new IllegalArgumentException("CORS allowedOrigins must not contain blank values or '*'");
        }
    }

    public record Session(@Positive  int maxActive){ }

    public record Room(@NotNull @DurationMin(millis = 1) Duration ttl,@NotNull @DurationMin(millis = 1) Duration cleanupInterval){ }

    public record Match(@NotNull @DurationMin(millis = 1) Duration finishedTtl){ }
}
