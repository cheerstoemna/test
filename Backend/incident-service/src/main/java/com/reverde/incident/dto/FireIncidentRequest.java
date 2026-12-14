package com.reverde.incident.dto;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

/**
 * ReVerde only covers Tunisian forests, so the fire must be inside Tunisia's bounding box
 * (latitude 30.2 to 37.6, longitude 7.5 to 11.6, islands included).
 */
public record FireIncidentRequest(

        @NotNull(message = "Forest zone ID is required")
        @Positive(message = "Forest zone ID must be positive")
        Long forestZoneId,

        @NotNull(message = "Fire date is required")
        @PastOrPresent(message = "Fire date cannot be in the future")
        LocalDate fireDate,

        @NotNull(message = "Latitude is required")
        @DecimalMin(value = "30.2", message = "The location must be in Tunisia (latitude 30.2 to 37.6)")
        @DecimalMax(value = "37.6", message = "The location must be in Tunisia (latitude 30.2 to 37.6)")
        Double latitude,

        @NotNull(message = "Longitude is required")
        @DecimalMin(value = "7.5", message = "The location must be in Tunisia (longitude 7.5 to 11.6)")
        @DecimalMax(value = "11.6", message = "The location must be in Tunisia (longitude 7.5 to 11.6)")
        Double longitude

) {
}