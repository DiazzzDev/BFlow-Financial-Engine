package bflow.income;

import bflow.auth.services.CurrentUserService;
import bflow.income.DTO.IncomeResponse;
import bflow.income.DTO.QuickIncomeRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** HTTP API for fast, amount-only income records. */
@RestController
@RequestMapping("/api/v1/incomes")
@RequiredArgsConstructor
public final class QuickIncomeController {
    private final QuickIncomeService quickIncomeService;
    private final CurrentUserService currentUserService;

    @PostMapping("/quick")
    public IncomeResponse createQuickIncome(
            @Valid @RequestBody final QuickIncomeRequest request,
            final Authentication authentication) {
        UUID userId = currentUserService.getCurrentUserId(authentication);
        return quickIncomeService.createQuickIncome(userId, request);
    }
}
