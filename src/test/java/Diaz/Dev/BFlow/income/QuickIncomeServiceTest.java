package Diaz.Dev.BFlow.income;

import bflow.auth.entities.User;
import bflow.auth.services.UserService;
import bflow.common.exception.ResourceNotFoundException;
import bflow.common.i18n.MessageService;
import bflow.income.DTO.QuickIncomeRequest;
import bflow.income.QuickIncomeService;
import bflow.income.RepositoryIncome;
import bflow.income.entity.Income;
import bflow.wallet.entities.Wallet;
import bflow.wallet.entities.WalletUser;
import bflow.wallet.enums.Currency;
import bflow.wallet.enums.WalletRole;
import bflow.wallet.repository.RepositoryWallet;
import bflow.wallet.repository.RepositoryWalletUser;
import bflow.wallet.service.ServiceWallet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuickIncomeServiceTest {
    private RepositoryIncome repositoryIncome;
    private RepositoryWallet repositoryWallet;
    private RepositoryWalletUser walletUserRepository;
    private ServiceWallet serviceWallet;
    private UserService userService;
    private MessageService messageService;
    private QuickIncomeService service;
    private UUID userId;
    private Wallet wallet;
    private WalletUser walletUser;

    @BeforeEach
    void setUp() {
        repositoryIncome = mock(RepositoryIncome.class);
        repositoryWallet = mock(RepositoryWallet.class);
        walletUserRepository = mock(RepositoryWalletUser.class);
        serviceWallet = mock(ServiceWallet.class);
        userService = mock(UserService.class);
        messageService = mock(MessageService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"),
                ZoneOffset.UTC);
        service = new QuickIncomeService(repositoryIncome, repositoryWallet,
                walletUserRepository, serviceWallet, userService,
                messageService, clock);

        userId = UUID.randomUUID();
        User user = User.builder().id(userId).email("quick@example.com").build();
        wallet = new Wallet();
        wallet.setId(UUID.randomUUID());
        wallet.setName("Personal");
        wallet.setCurrency(Currency.USD);
        walletUser = new WalletUser();
        walletUser.setWallet(wallet);
        walletUser.setUser(user);
        walletUser.setRole(WalletRole.OWNER);
    }

    @Test
    void recordsRoundedQuickIncomeOnDefaultOwnedWallet() {
        when(walletUserRepository
                .findFirstByUserIdAndRoleOrderByDefaultWalletDescCreatedAtAsc(
                        userId, WalletRole.OWNER))
                .thenReturn(Optional.of(walletUser));
        when(repositoryWallet.findByIdForUpdate(wallet.getId()))
                .thenReturn(Optional.of(wallet));
        when(repositoryIncome.save(any(Income.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        QuickIncomeRequest request = new QuickIncomeRequest();
        request.setAmount(new BigDecimal("1.005"));

        var response = service.createQuickIncome(userId, request);

        assertEquals(new BigDecimal("1.00"), response.amount());
        assertEquals("Quick income", response.title());
        assertEquals(LocalDate.of(2026, 12, 7), response.date());
        assertEquals("quick", response.source());
        assertTrue(Boolean.FALSE.equals(response.recurring()));
        verify(serviceWallet).addBalance(wallet, new BigDecimal("1.00"));
        verify(userService).validateUserActive(userId);
    }

    @Test
    void throwsWhenUserHasNoOwnedWalletOrWalletWasRemoved() {
        when(messageService.get("noWalletFound")).thenReturn("No wallet");
        when(walletUserRepository
                .findFirstByUserIdAndRoleOrderByDefaultWalletDescCreatedAtAsc(
                        userId, WalletRole.OWNER))
                .thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.createQuickIncome(userId, request("10.00")));

        when(walletUserRepository
                .findFirstByUserIdAndRoleOrderByDefaultWalletDescCreatedAtAsc(
                        userId, WalletRole.OWNER))
                .thenReturn(Optional.of(walletUser));
        when(repositoryWallet.findByIdForUpdate(wallet.getId()))
                .thenReturn(Optional.empty());
        when(messageService.get("wallet.notFound")).thenReturn("Wallet missing");
        assertThrows(ResourceNotFoundException.class,
                () -> service.createQuickIncome(userId, request("10.00")));
    }

    private static QuickIncomeRequest request(final String amount) {
        QuickIncomeRequest request = new QuickIncomeRequest();
        request.setAmount(new BigDecimal(amount));
        return request;
    }
}
