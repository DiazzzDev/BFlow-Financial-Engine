package bflow.subscription.repository;

import bflow.subscription.entities.ProcessedPaymentEvent;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface RepositoryProcessedPaymentEvent
        extends JpaRepository<ProcessedPaymentEvent, String> {

    /** Atomically records a webhook unless its provider event id is known. */
    @Modifying
    @Query(value = "INSERT INTO processed_payment_events (event_id, type) "
            + "VALUES (:eventId, :type) ON CONFLICT (event_id) DO NOTHING",
            nativeQuery = true)
    int recordIfNew(@Param("eventId") String eventId,
                    @Param("type") String type);
}
