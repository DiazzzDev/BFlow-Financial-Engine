package Diaz.Dev.BFlow.income;

import bflow.auth.services.CurrentUserService;
import bflow.income.DTO.QuickIncomeRequest;
import bflow.income.QuickIncomeController;
import bflow.income.QuickIncomeService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuickIncomeControllerTest {
    @Test
    void delegatesQuickIncomeToServiceForAuthenticatedUser() {
        QuickIncomeService incomeService = mock(QuickIncomeService.class);
        CurrentUserService currentUserService = mock(CurrentUserService.class);
        QuickIncomeController controller = new QuickIncomeController(
                incomeService, currentUserService);
        Authentication authentication = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        QuickIncomeRequest request = new QuickIncomeRequest();
        when(currentUserService.getCurrentUserId(authentication)).thenReturn(userId);

        assertNull(controller.createQuickIncome(request, authentication));

        verify(incomeService).createQuickIncome(eq(userId), any(QuickIncomeRequest.class));
    }
}
