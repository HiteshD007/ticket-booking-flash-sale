package com.cricket.ticketing.seat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateStadiumRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Size(max = 100) String country,
        @Size(max = 100) String state) {
}
