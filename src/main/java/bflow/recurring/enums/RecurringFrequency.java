package bflow.recurring.enums;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Recurring frequency enumeration.
 */
@Schema(description = "Frequency used to schedule a recurring transaction.",
        allowableValues = {"ONCE", "DAILY", "WEEKLY", "MONTHLY", "YEARLY"})
public enum RecurringFrequency {
    /** Execute once on the selected date. */
    ONCE,
    /**
     * Daily frequency.
     */
    DAILY,
    /**
     * Weekly frequency.
     */
    WEEKLY,
    /**
     * Monthly frequency.
     */
    MONTHLY,
    /**
     * Yearly frequency.
     */
    YEARLY
}
