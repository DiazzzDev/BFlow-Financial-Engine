package bflow.auth.DTO;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SessionEstablishRequest(
        @NotBlank @Size(max = 8192) String idToken,
        @NotBlank @Size(max = 4096) String refreshToken
) { }
