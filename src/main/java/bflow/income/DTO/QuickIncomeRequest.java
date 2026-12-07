package bflow.income.DTO;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** Minimal request for immediately recording an income in the default wallet. */
@Getter
@Setter
public class QuickIncomeRequest {
    @NotNull(message = "{transaction.amount.required}")
    @Digits(integer = 13, fraction = 2,
            message = "{transaction.amount.invalidFormat}")
    @DecimalMin(value = "0.01", message = "{transaction.amount.tooSmall}")
    @Schema(description = "Positive income amount.", example = "12.50",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private BigDecimal amount;
}
