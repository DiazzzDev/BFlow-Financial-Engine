package bflow.common.financial;

import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;

/**
 * Dynamic filter criteria for the unified transaction history query.
 *
 * Extensible: add fields here (date range, category, etc.)
 * without changing the repository's public API.
 *
 * @param query optional search text.
 * @param walletId wallet identifier when filtering a single wallet;
 *                 {@code null} for global history.
 * @param type optional transaction type filter;
 *             {@code null} includes all transaction types.
 * @param contributorIds optional set of user ids to restrict results
 *                        to transactions made by those specific wallet
 *                        members; {@code null}/empty includes all
 *                        contributors.
 */
public record TransactionSearchCriteria(
        String query,
        UUID walletId,
        TransactionType type,
        List<UUID> contributorIds,
        LocalDate dateFrom,
        LocalDate dateTo,
        Instant dateFromInstant,
        Instant dateToExclusiveInstant,
        UUID filterWalletId,
        List<UUID> categoryIds,
        BigDecimal minimumAmount,
        BigDecimal maximumAmount
) {

    /**
     * Creates criteria for the global transaction history.
     *
     * @param query optional search text.
     * @param type optional transaction type filter.
     * @param contributorIds optional contributor id filter.
     * @return transaction search criteria.
     */
    public static TransactionSearchCriteria global(
            final String query,
            final TransactionType type,
            final List<UUID> contributorIds,
            final LocalDate dateFrom,
            final LocalDate dateTo,
            final Instant dateFromInstant,
            final Instant dateToExclusiveInstant,
            final UUID filterWalletId,
            final List<UUID> categoryIds,
            final BigDecimal minimumAmount,
            final BigDecimal maximumAmount
    ) {
        return new TransactionSearchCriteria(
                query, null, type, contributorIds, dateFrom, dateTo,
                dateFromInstant, dateToExclusiveInstant,
                filterWalletId, categoryIds, minimumAmount, maximumAmount
        );
    }

    /**
     * Creates criteria for a wallet-specific transaction history.
     *
     * @param query optional search text.
     * @param walletId wallet identifier.
     * @param type optional transaction type filter.
     * @param contributorIds optional contributor id filter.
     * @return transaction search criteria.
     */
    public static TransactionSearchCriteria forWallet(
            final String query,
            final UUID walletId,
            final TransactionType type,
            final List<UUID> contributorIds
    ) {
        return new TransactionSearchCriteria(
                query, walletId, type, contributorIds, null, null, null,
                null, null, null, null, null
        );
    }
}
