package Diaz.Dev.BFlow.common.financial;

import bflow.auth.services.UserService;
import bflow.common.financial.RepositoryTransactionHistory;
import bflow.common.financial.ServiceTransactionHistory;
import bflow.common.financial.TransactionSearchCriteria;
import bflow.common.financial.TransactionType;
import bflow.wallet.entities.WalletUser;
import bflow.wallet.repository.RepositoryWalletUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceTransactionHistoryTest {
    private RepositoryTransactionHistory historyRepository;
    private RepositoryWalletUser walletUserRepository;
    private UserService userService;
    private ServiceTransactionHistory service;

    @BeforeEach
    void setUp() {
        historyRepository = mock(RepositoryTransactionHistory.class);
        walletUserRepository = mock(RepositoryWalletUser.class);
        userService = mock(UserService.class);
        service = new ServiceTransactionHistory(historyRepository,
                walletUserRepository, userService);
    }

    @Test
    void forwardsGlobalCriteriaAfterValidatingUserAndWalletMemberships() {
        UUID userId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        var pageable = PageRequest.of(0, 10);
        when(walletUserRepository.findWalletIdsByUserId(userId))
                .thenReturn(List.of(walletId));
        when(historyRepository.search(eq(List.of(walletId)),
                any(TransactionSearchCriteria.class), eq(pageable)))
                .thenReturn(Page.empty(pageable));
        TransactionSearchCriteria criteria = TransactionSearchCriteria.global(
                "coffee", TransactionType.EXPENSE, null, null, null, null,
                null, null, null, null, null);

        service.getGlobalHistory(userId, "coffee", TransactionType.EXPENSE,
                null, null, null, null, null, null, null, null, null, pageable);

        verify(userService).validateUserActive(userId);
        verify(historyRepository).search(List.of(walletId), criteria, pageable);
    }

    @Test
    void rejectsWalletHistoryWhenUserIsNotAMember() {
        UUID userId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        when(walletUserRepository.findByWalletIdAndUserId(walletId, userId))
                .thenReturn(Optional.empty());

        assertThrows(AccessDeniedException.class,
                () -> service.getWalletHistory(walletId, userId, null,
                        null, null, PageRequest.of(0, 10)));
        verify(userService).validateUserActive(userId);
    }

    @Test
    void forwardsWalletHistoryAfterMembershipCheck() {
        UUID userId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        var pageable = PageRequest.of(0, 5);
        when(walletUserRepository.findByWalletIdAndUserId(walletId, userId))
                .thenReturn(Optional.of(mock(WalletUser.class)));
        when(historyRepository.search(eq(List.of(walletId)),
                any(TransactionSearchCriteria.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        service.getWalletHistory(walletId, userId, "rent",
                TransactionType.INCOME, null, pageable);

        verify(historyRepository).search(eq(List.of(walletId)),
                any(TransactionSearchCriteria.class), eq(pageable));
    }
}
