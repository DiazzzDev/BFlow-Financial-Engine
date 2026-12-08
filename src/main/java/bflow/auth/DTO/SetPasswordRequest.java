package bflow.auth.DTO;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Password selected by a signed-in federated user. */
public record SetPasswordRequest(
        @NotBlank @Size(min = 8, max = 256) String password
) { }
