package Diaz.Dev.BFlow.common.financial;

import bflow.auth.services.CurrentUserService;
import bflow.common.financial.ControllerTransactionHistory;
import bflow.common.financial.ServiceTransactionHistory;
import bflow.common.financial.TransactionResponse;
import bflow.common.i18n.MessageService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ControllerTransactionHistoryTest {
    private CurrentUserService currentUserService;
    private ServiceTransactionHistory historyService;
    private MessageService messageService;
    private ControllerTransactionHistory controller;

    @BeforeEach
    void setUp() {
        currentUserService = mock(CurrentUserService.class);
        historyService = mock(ServiceTransactionHistory.class);
        messageService = mock(MessageService.class);
        controller = new ControllerTransactionHistory(historyService,
                currentUserService, messageService);
    }

    @Test
    void globalEndpointBuildsAndForwardsHistoryFilters() {
        Authentication authentication = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        var pageable = PageRequest.of(0, 10);
        Page<TransactionResponse> page = new PageImpl<>(List.of(), pageable, 0);
        HttpServletRequest request = request("/api/v1/transactions");
        when(currentUserService.getCurrentUserId(authentication)).thenReturn(userId);
        when(messageService.get("transactionHistory.retrieved"))
                .thenReturn("History loaded");
        when(historyService.getGlobalHistory(eq(userId), eq("coffee"),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq(pageable)))
                .thenReturn(page);

        var response = controller.getGlobalHistory(authentication,
                "coffee", null, null, null, null, null, null, null, null,
                null, null, pageable, request);

        assertNotNull(response);
        verify(historyService).getGlobalHistory(eq(userId), eq("coffee"),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(), eq(pageable));
    }

    @Test
    void walletEndpointUsesAuthenticatedUserAndRequestedWallet() {
        Authentication authentication = mock(Authentication.class);
        UUID userId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        var pageable = PageRequest.of(0, 5);
        when(currentUserService.getCurrentUserId(authentication)).thenReturn(userId);
        when(messageService.get("transactionHistory.wallet.retrieved"))
                .thenReturn("Wallet history loaded");
        when(historyService.getWalletHistory(eq(walletId), eq(userId),
                eq("rent"), eq(null), eq(null), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        var response = controller.getWalletHistory(walletId, authentication,
                "rent", null, null, pageable, request("/api/v1/wallets/"
                        + walletId + "/transactions"));

        assertNotNull(response);
    }

    private static MockHttpServletRequest request(final String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        return request;
    }
}
