package com.reverde.firerisk.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CalculateRiskRequest(@NotNull @Positive Long weatherRecordId) {}
