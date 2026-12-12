package bflow.recurring;

import bflow.recurring.entity.RecurringTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import jakarta.persistence.LockModeType;

import java.time.LocalDate;
import java.util.List;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/**
 * Repository interface for RecurringTransaction entities.
 */
@Repository
public interface RepositoryRecurringTransaction
        extends JpaRepository<RecurringTransaction, UUID> {

    /**
     * Find all active recurring transactions that are due for execution.
     *
     * @param dueDate the date to check for due transactions
     * @return list of due recurring transactions
     */
    @Query("""
        SELECT r FROM RecurringTransaction r
        WHERE r.active = true
        AND r.nextExecutionDate <= :dueDate
        AND (r.endDate IS NULL OR r.endDate >= :dueDate)
    """)
    List<RecurringTransaction> findDueTransactions(LocalDate dueDate);

    /** Locks and reloads a recurrence inside its isolated execution transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RecurringTransaction r WHERE r.id = :id")
    java.util.Optional<RecurringTransaction> findByIdForUpdate(
            @Param("id") UUID id
    );

    /**
     * Find all recurring transactions for a specific user.
     *
     * @param userId the user ID
     * @return list of recurring transactions
     */
    List<RecurringTransaction> findByUserId(UUID userId);

    /** Find all recurring transactions assigned to a wallet. */
    List<RecurringTransaction> findByWalletIdOrderByNextExecutionDateAsc(
            UUID walletId
    );

    /**
     * Counts the number of active recurring transactions
     * owned by the specified user.
     *
     * @param userId the user identifier
     * @return the number of active recurring transactions
     */
    long countByUserIdAndActiveTrue(UUID userId);

    /**
     * Top N active recurring transactions for a wallet, nearest due date first.
     * Use Pageable.ofSize(3) to get the top 3.
     *
     * @param walletId the wallet identifier
     * @param pageable pagination (typically PageRequest.of(0, 3))
     * @return the list of upcoming recurring transactions
     */
    List<RecurringTransaction>
    findByWalletIdAndActiveTrueOrderByNextExecutionDateAsc(
            UUID walletId, Pageable pageable
    );

    /** Active wallet recurrences scheduled for today or later, nearest first. */
    List<RecurringTransaction>
    findByWalletIdAndActiveTrueAndNextExecutionDateGreaterThanEqualOrderByNextExecutionDateAsc(
            UUID walletId, LocalDate today, Pageable pageable
    );

    /**
     * Checks whether a wallet has any recurring transaction defined,
     * active or not.
     *
     * @param walletId the wallet UUID
     * @return true if at least one recurring transaction exists
     */
    boolean existsByWalletId(UUID walletId);

    void deleteByUserId(UUID userId);
}
