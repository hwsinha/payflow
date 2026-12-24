package com.hwsinha.payflow.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateAccountRequest(
        @NotBlank String ownerName,
        @NotBlank @Email String email,
        @NotBlank @Size(min = 3, max = 3) String currency
) {
}
