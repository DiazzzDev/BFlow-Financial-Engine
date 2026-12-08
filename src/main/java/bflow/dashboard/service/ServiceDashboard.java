package bflow.dashboard.service;

import bflow.auth.services.UserService;
import bflow.budget.DTO.BudgetResponse;
import bflow.budget.entity.Budget;
import bflow.budget.repository.RepositoryBudget;
import bflow.budget.services.BudgetCalculationService;
import bflow.common.i18n.MessageService;
import bflow.common.exception.WalletAccessDeniedException;
import bflow.dashboard.dto.ActivityBreakdownResponse;
import bflow.dashboard.dto.ActivityTypeFilter;
import bflow.dashboard.dto.AveragesResponse;
import bflow.dashboard.dto.BalanceSummaryResponse;
import bflow.dashboard.dto.BudgetHealthItem;
import bflow.dashboard.dto.CategoryPercentage;
import bflow.dashboard.dto.MonthlyPoint;
import bflow.dashboard.dto.RecentActivityItem;
import bflow.dashboard.dto.SpendingSummaryResponse;
import bflow.dashboard.dto.StatisticsResponse;
import bflow.dashboard.projection.CategorySpendingProjection;
import bflow.dashboard.projection.DailyTotalProjection;
import bflow.dashboard.projection.MonthlyTotalProjection;
import bflow.dashboard.enums.StatisticsPeriod;
import bflow.dashboard.exception.InvalidStatisticsFilterException;
import bflow.expenses.RepositoryExpense;
import bflow.expenses.entity.Expense;
import bflow.income.RepositoryIncome;
import bflow.income.entity.Income;
import bflow.tranfers.RepositoryTransfers;
import bflow.wallet.repository.RepositoryWallet;
import bflow.wallet.repository.RepositoryWalletUser;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;
import java.time.DayOfWeek;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Aggregates data from wallet, expense and income repositories to build
 * the widgets shown on the user's main dashboard.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ServiceDashboard {

    /** Number of items shown in the recent activity widget. */
    private static final int RECENT_ACTIVITY_LIMIT = 5;

    /** Number of top categories shown in the spending widget. */
    private static final int TOP_CATEGORIES_LIMIT = 3;

    /** Scale used for percentage calculations before rounding. */
    private static final int PERCENTAGE_SCALE = 4;

    /** Final rounding scale for percentages returned to the client. */
    private static final int PERCENTAGE_DISPLAY_SCALE = 1;

    /** Multiplier used to convert a ratio into a percentage. */
    private static final BigDecimal PERCENTAGE_MULTIPLIER =
            BigDecimal.valueOf(100);

    /** Percentage value returned when a metric grows from a zero base. */
    private static final double NEW_ACTIVITY_PERCENTAGE = 100.0;

    /** First calendar month. */
    private static final int JANUARY = 1;

    /** Last calendar month. */
    private static final int DECEMBER = 12;

    /** Last day of December, used to build a full-year date range. */
    private static final int DECEMBER_LAST_DAY = 31;

    /** Maximum supported length for an explicit chart range. */
    private static final int MAX_CUSTOM_RANGE_DAYS = 366;

    private static final int RECENT_ACTIVITY_MAX_LIMIT = 50;

    private static final int MAX_SEARCH_LENGTH = 100;

    /** Repository for wallet-user membership queries. */
    private final RepositoryWalletUser repositoryWalletUser;

    /** Repository for wallet balance queries. */
    private final RepositoryWallet repositoryWallet;

    /** Repository for expense aggregation queries. */
    private final RepositoryExpense repositoryExpense;

    /** Repository for income aggregation queries. */
    private final RepositoryIncome repositoryIncome;

    /** Repository for budget health queries. */
    private final RepositoryBudget repositoryBudget;

    /** Service for user account validation. */
    private final UserService userService;

    /** Repository for transfer aggregation queries. */
    private final RepositoryTransfers repositoryTransfer;

    private final BudgetCalculationService budgetCalculationService;
    private final MessageService messageService;

    /** Business-calendar clock for all date-only dashboard ranges. */
    private final Clock clock;

    /**
     * Builds the "Balance total" widget: current balance across every
     * wallet the user belongs to, plus percentage change vs the balance
     * at the start of the current month.
     *
     * Assumes balance only moves via income/expense at the aggregate
     * level (transfers between the user's own wallets cancel out when
     * summed together).
     *
     * @param userId the authenticated user's ID.
     * @return the balance summary.
     */
    public BalanceSummaryResponse getBalanceSummary(
            final UUID userId,
            final UUID walletId
    ) {
        userService.validateUserActive(userId);
        List<UUID> allWalletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        if (walletId != null && !allWalletIds.contains(walletId)) {
            throw new WalletAccessDeniedException(
                    messageService.get("wallet.accessDenied"));
        }
        if (allWalletIds.isEmpty()) {
            return new BalanceSummaryResponse(
                    BigDecimal.ZERO, 0.0, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        List<UUID> scopedWalletIds = walletId == null
                ? allWalletIds : List.of(walletId);

        BigDecimal currentBalance = repositoryWallet
                .sumBalanceByWalletIds(scopedWalletIds);

        LocalDate today = LocalDate.now(clock);
        MonthlyMovementTotals monthlyTotals = getMonthlyMovementTotals(
                scopedWalletIds, today);

        Double percentageChange = null;
        if (walletId == null) {
            BigDecimal balanceStartOfMonth = currentBalance
                    .subtract(monthlyTotals.income())
                    .add(monthlyTotals.expenses());
            percentageChange = calculatePercentageChange(
                    balanceStartOfMonth, currentBalance);
        }

        return new BalanceSummaryResponse(
                currentBalance,
                percentageChange,
                monthlyTotals.income(),
                monthlyTotals.expenses());
    }

    /**
     * Totals only income and expense movements whose transaction dates fall
     * in the current business-calendar month. Transfers and opening balances
     * are intentionally excluded from these dashboard figures.
     *
     * @param walletIds wallet scope selected by the caller
     * @param today current date in the configured business timezone
     * @return month-to-date income and expense totals
     */
    private MonthlyMovementTotals getMonthlyMovementTotals(
            final List<UUID> walletIds,
            final LocalDate today
    ) {
        LocalDate firstDayOfMonth = today.withDayOfMonth(1);
        BigDecimal income = repositoryIncome.sumByWalletsAndDateRange(
                walletIds, firstDayOfMonth, today);
        BigDecimal expenses = repositoryExpense.sumByWalletsAndDateRange(
                walletIds, firstDayOfMonth, today);
        return new MonthlyMovementTotals(income, expenses);
    }

    /**
     * Builds the "Statistics" widget for a selected time range.
     *
     * @param userId the authenticated user's ID.
     * @param period chart granularity
     * @param year optional target year
     * @param month optional target month for MONTH
     * @param week optional ISO week number for WEEK
     * @param startDate optional custom range start
     * @param endDate optional custom range end
     * @return complete income/expense series for the resolved range
     */
    public StatisticsResponse getStatistics(
            final UUID userId,
            final StatisticsPeriod period,
            final Integer year,
            final Integer month,
            final Integer week,
            final LocalDate startDate,
            final LocalDate endDate
    ) {
        userService.validateUserActive(userId);
        List<UUID> walletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        StatisticsPeriod resolvedPeriod = period != null
                ? period : StatisticsPeriod.YEAR;
        StatisticsRange range = resolveStatisticsRange(
                resolvedPeriod, year, month, week, startDate, endDate
        );

        List<MonthlyPoint> points = resolvedPeriod == StatisticsPeriod.YEAR
                ? buildMonthlyPoints(walletIds, range.start(), range.end())
                : buildDailyPoints(
                        walletIds, range.start(), range.end(), resolvedPeriod
                );

        return new StatisticsResponse(
                points, resolvedPeriod, range.start(), range.end()
        );
    }

    private List<MonthlyPoint> buildMonthlyPoints(
            final List<UUID> walletIds,
            final LocalDate start,
            final LocalDate end
    ) {
        Map<Integer, BigDecimal> incomeByMonth = walletIds.isEmpty()
                ? Map.of()
                : toMonthMap(repositoryIncome.sumGroupedByMonth(
                        walletIds, start, end
                ));

        Map<Integer, BigDecimal> expenseByMonth = walletIds.isEmpty()
                ? Map.of()
                : toMonthMap(repositoryExpense.sumGroupedByMonth(
                        walletIds, start, end
                ));

        List<MonthlyPoint> points = new ArrayList<>();
        for (int currentMonth = JANUARY;
                currentMonth <= DECEMBER; currentMonth++) {
            points.add(new MonthlyPoint(
                    Month.of(currentMonth).getDisplayName(
                            TextStyle.SHORT, new Locale("es")
                    ),
                    incomeByMonth.getOrDefault(currentMonth, BigDecimal.ZERO),
                    expenseByMonth.getOrDefault(currentMonth, BigDecimal.ZERO)
            ));
        }
        return points;
    }

    private List<MonthlyPoint> buildDailyPoints(
            final List<UUID> walletIds,
            final LocalDate start,
            final LocalDate end,
            final StatisticsPeriod period
    ) {
        Map<LocalDate, BigDecimal> incomeByDate = walletIds.isEmpty()
                ? Map.of()
                : toDateMap(repositoryIncome.sumGroupedByDate(
                        walletIds, start, end
                ));

        Map<LocalDate, BigDecimal> expenseByDate = walletIds.isEmpty()
                ? Map.of()
                : toDateMap(repositoryExpense.sumGroupedByDate(
                        walletIds, start, end
                ));

        List<MonthlyPoint> points = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(end);
                date = date.plusDays(1)) {
            points.add(new MonthlyPoint(
                    resolveDayLabel(date, period),
                    incomeByDate.getOrDefault(date, BigDecimal.ZERO),
                    expenseByDate.getOrDefault(date, BigDecimal.ZERO)
            ));
        }
        return points;
    }

    private StatisticsRange resolveStatisticsRange(
            final StatisticsPeriod period,
            final Integer year,
            final Integer month,
            final Integer week,
            final LocalDate startDate,
            final LocalDate endDate
    ) {
        if (startDate != null || endDate != null) {
            if (startDate == null || endDate == null) {
                throw new InvalidStatisticsFilterException(
                        "startDate and endDate must be provided together"
                );
            }
            if (period != StatisticsPeriod.CUSTOM) {
                throw new InvalidStatisticsFilterException(
                        "CUSTOM period is required with startDate and endDate"
                );
            }
            if (endDate.isBefore(startDate)
                    || endDate.isAfter(startDate.plusDays(
                            MAX_CUSTOM_RANGE_DAYS - 1L))) {
                throw new InvalidStatisticsFilterException(
                        "Custom statistics range must be between 1 and 366 days"
                );
            }
            return new StatisticsRange(startDate, endDate);
        }

        if (period == StatisticsPeriod.CUSTOM) {
            throw new InvalidStatisticsFilterException(
                    "startDate and endDate are required for CUSTOM period"
            );
        }

        LocalDate today = LocalDate.now(clock);
        int targetYear = year != null ? year : today.getYear();

        return switch (period) {
            case YEAR -> new StatisticsRange(
                    LocalDate.of(targetYear, JANUARY, 1),
                    LocalDate.of(targetYear, Month.DECEMBER, DECEMBER_LAST_DAY)
            );
            case MONTH -> {
                int targetMonth = month != null ? month : today.getMonthValue();
                LocalDate start = LocalDate.of(targetYear, targetMonth, 1);
                yield new StatisticsRange(start, start.withDayOfMonth(
                        start.lengthOfMonth()
                ));
            }
            case WEEK -> {
                int targetWeek = week != null ? week
                        : today.get(WeekFields.ISO.weekOfWeekBasedYear());
                int maxWeek = LocalDate.of(targetYear, Month.DECEMBER, 28)
                        .get(WeekFields.ISO.weekOfWeekBasedYear());
                if (targetWeek > maxWeek) {
                    throw new InvalidStatisticsFilterException(
                            "The selected year does not contain the requested ISO week"
                    );
                }
                LocalDate start = LocalDate.of(targetYear, Month.JANUARY, 4)
                        .with(WeekFields.ISO.weekOfWeekBasedYear(), targetWeek)
                        .with(WeekFields.ISO.dayOfWeek(), DayOfWeek.MONDAY.getValue());
                yield new StatisticsRange(start, start.plusDays(6));
            }
            case CUSTOM -> throw new IllegalStateException("Unexpected CUSTOM period");
        };
    }

    private String resolveDayLabel(
            final LocalDate date,
            final StatisticsPeriod period
    ) {
        if (period == StatisticsPeriod.WEEK) {
            return date.getDayOfWeek().getDisplayName(
                    TextStyle.SHORT, new Locale("es")
            );
        }
        if (period == StatisticsPeriod.CUSTOM) {
            return date.format(DateTimeFormatter.ofPattern(
                    "d MMM", new Locale("es")
            ));
        }
        return String.valueOf(date.getDayOfMonth());
    }

    private record MonthlyMovementTotals(
            BigDecimal income,
            BigDecimal expenses
    ) { }

    private record StatisticsRange(LocalDate start, LocalDate end) { }

    private Map<LocalDate, BigDecimal> toDateMap(
            final List<DailyTotalProjection> projections
    ) {
        return projections.stream().collect(Collectors.toMap(
                DailyTotalProjection::getDate,
                DailyTotalProjection::getTotal
        ));
    }

    /**
     * Builds the "Average income" / "Average expenses" widget.
     *
     * Average = year-to-date total divided by months elapsed.
     * Percentage change compares this month's total against last month's
     * total (matches the "% compared to last month" label in the UI).
     *
     * @param userId the authenticated user's ID.
     * @return the averages response.
     */
    public AveragesResponse getAverages(final UUID userId) {
        userService.validateUserActive(userId);
        List<UUID> walletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        if (walletIds.isEmpty()) {
            return new AveragesResponse(
                    BigDecimal.ZERO, 0.0, BigDecimal.ZERO, 0.0
            );
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate startOfThisMonth = today.withDayOfMonth(1);
        LocalDate endOfLastMonth = startOfThisMonth.minusDays(1);
        LocalDate startOfLastMonth = endOfLastMonth.withDayOfMonth(1);
        LocalDate startOfYear = LocalDate.of(today.getYear(), JANUARY, 1);

        BigDecimal incomeThisMonth = repositoryIncome
                .sumByWalletsAndDateRange(walletIds, startOfThisMonth, today);
        BigDecimal incomeLastMonth = repositoryIncome.sumByWalletsAndDateRange(
                walletIds, startOfLastMonth, endOfLastMonth);

        BigDecimal expenseThisMonth = repositoryExpense
                .sumByWalletsAndDateRange(walletIds, startOfThisMonth, today);
        BigDecimal expenseLastMonth = repositoryExpense
                .sumByWalletsAndDateRange(
                        walletIds, startOfLastMonth, endOfLastMonth
                );

        BigDecimal totalIncomeYtd = repositoryIncome
                .sumByWalletsAndDateRange(walletIds, startOfYear, today);
        BigDecimal totalExpenseYtd = repositoryExpense
                .sumByWalletsAndDateRange(walletIds, startOfYear, today);

        int monthsElapsed = today.getMonthValue();

        BigDecimal avgIncome = totalIncomeYtd.divide(
                BigDecimal.valueOf(monthsElapsed), 2, RoundingMode.HALF_EVEN);
        BigDecimal avgExpense = totalExpenseYtd.divide(
                BigDecimal.valueOf(monthsElapsed), 2, RoundingMode.HALF_EVEN);

        return new AveragesResponse(
                avgIncome,
                calculatePercentageChange(incomeLastMonth, incomeThisMonth),
                avgExpense,
                calculatePercentageChange(expenseLastMonth, expenseThisMonth)
        );
    }

    /**
     * Builds the "Recent activity" widget: the 5 most recent transactions
     * (expenses and incomes combined) across every wallet the user
     * belongs to.
     *
     * @param userId the authenticated user's ID.
     * @return up to 5 recent activity items, most recent first.
     */
    public List<RecentActivityItem> getRecentActivity(
            final UUID userId,
            final ActivityTypeFilter type,
            final String query,
            final int limit
    ) {
        userService.validateUserActive(userId);
        List<UUID> walletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        if (walletIds.isEmpty()) {
            return List.of();
        }

        int size = Math.min(Math.max(limit, 1), RECENT_ACTIVITY_MAX_LIMIT);
        Pageable page = PageRequest.of(0, size);
        String pattern = toSearchPattern(query);

        List<RecentActivityItem> expenses = type == ActivityTypeFilter.INCOME
                ? List.of()
                : repositoryExpense.searchRecent(walletIds, pattern, page)
                .stream().map(this::toActivityItem).toList();
        List<RecentActivityItem> incomes = type == ActivityTypeFilter.EXPENSE
                ? List.of()
                : repositoryIncome.searchRecent(walletIds, pattern, page)
                .stream().map(this::toActivityItem).toList();

        return Stream.concat(expenses.stream(), incomes.stream())
                .sorted(Comparator.comparing(RecentActivityItem::date)
                        .thenComparing(RecentActivityItem::createdAt)
                        .reversed())
                .limit(size)
                .toList();
    }

    private String toSearchPattern(final String query) {
        if (query == null || query.isBlank()) {
            return "%";
        }
        String trimmed = query.trim();
        if (trimmed.length() > MAX_SEARCH_LENGTH) {
            trimmed = trimmed.substring(0, MAX_SEARCH_LENGTH);
        }
        return "%" + trimmed.toLowerCase(Locale.ROOT) + "%";
    }

    private RecentActivityItem toActivityItem(final Expense expense) {
        return new RecentActivityItem(
                expense.getId(),
                "EXPENSE",
                expense.getTitle(),
                expense.getDescription(),
                expense.getDate(),
                expense.getCreatedAt(),
                expense.getAmount().negate(),
                expense.getWallet().getCurrency(),
                expense.getWallet().getName(),
                expense.getSource(),
                expense.getCategory() != null
                        ? expense.getCategory().getIcon() : null,
                expense.getCategory() != null
                        ? expense.getCategory().getColor() : null
        );
    }

    private RecentActivityItem toActivityItem(final Income income) {
        return new RecentActivityItem(
                income.getId(),
                "INCOME",
                income.getTitle(),
                income.getDescription(),
                income.getDate(),
                income.getCreatedAt(),
                income.getAmount(),
                income.getWallet().getCurrency(),
                income.getWallet().getName(),
                income.getSource(),
                income.getCategory() != null
                        ? income.getCategory().getIcon() : null,
                income.getCategory() != null
                        ? income.getCategory().getColor() : null
        );
    }

    private Map<Integer, BigDecimal> toMonthMap(
            final List<MonthlyTotalProjection> projections
    ) {
        return projections.stream().collect(Collectors.toMap(
                row -> row.getMonth().intValue(),
                MonthlyTotalProjection::getTotal
        ));
    }

    private Double calculatePercentageChange(
            final BigDecimal previous, final BigDecimal current
    ) {
        if (previous == null || previous.compareTo(BigDecimal.ZERO) == 0) {
            return current != null && current.compareTo(BigDecimal.ZERO) > 0
                    ? NEW_ACTIVITY_PERCENTAGE : 0.0;
        }
        return current.subtract(previous)
                .divide(
                        previous.abs(),
                        PERCENTAGE_SCALE,
                        RoundingMode.HALF_EVEN
                )
                .multiply(PERCENTAGE_MULTIPLIER)
                .setScale(PERCENTAGE_DISPLAY_SCALE, RoundingMode.HALF_EVEN)
                .doubleValue();
    }

    /**
     * Builds the "Spending this month" widget: total spent, spending as a
     * percentage of total activity (income + expenses), and the top 3
     * categories by share of total spending.
     *
     * @param userId the authenticated user's ID.
     * @return the spending summary.
     */
    public SpendingSummaryResponse getSpendingSummary(final UUID userId) {
        userService.validateUserActive(userId);
        List<UUID> walletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        if (walletIds.isEmpty()) {
            return new SpendingSummaryResponse(
                    BigDecimal.ZERO, 0.0, List.of()
            );
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate startOfMonth = today.withDayOfMonth(1);

        BigDecimal totalExpense = repositoryExpense
                .sumByWalletsAndDateRange(walletIds, startOfMonth, today);
        BigDecimal totalIncome = repositoryIncome
                .sumByWalletsAndDateRange(walletIds, startOfMonth, today);

        BigDecimal totalActivity = totalExpense.add(totalIncome);
        Double activityPercentage = totalActivity
                .compareTo(BigDecimal.ZERO) == 0
                ? 0.0
                : totalExpense.divide(
                        totalActivity, PERCENTAGE_SCALE, RoundingMode.HALF_EVEN)
                .multiply(PERCENTAGE_MULTIPLIER)
                .setScale(PERCENTAGE_DISPLAY_SCALE, RoundingMode.HALF_EVEN)
                .doubleValue();

        List<CategorySpendingProjection> topRaw = repositoryExpense
                .sumGroupedByCategory(
                        walletIds, startOfMonth, today,
                        PageRequest.of(0, TOP_CATEGORIES_LIMIT)
                );

        List<CategoryPercentage> topCategories = topRaw.stream()
                .map(row -> new CategoryPercentage(
                        row.getCategoryId(),
                        row.getCategoryName(),
                        totalExpense.compareTo(BigDecimal.ZERO) == 0
                                ? 0.0
                                : row.getTotal().divide(
                                        totalExpense, PERCENTAGE_SCALE,
                                        RoundingMode.HALF_EVEN)
                                .multiply(PERCENTAGE_MULTIPLIER)
                                .setScale(PERCENTAGE_DISPLAY_SCALE,
                                        RoundingMode.HALF_EVEN)
                                .doubleValue()
                ))
                .toList();

        return new SpendingSummaryResponse(
                totalExpense, activityPercentage, topCategories
        );
    }

    /**
     * Builds the "Budgets health" widget: the three budgets with the highest
     * spending percentage, with a display name derived from their
     * wallet/category scope.
     *
     * @param userId the authenticated user's ID.
     * @return up to 3 budget health items.
     */
    public List<BudgetHealthItem> getBudgetsHealth(final UUID userId) {
        userService.validateUserActive(userId);

        return repositoryBudget
                .findByUserId(userId)
                .stream()
                .map(budget -> {
                    BudgetResponse calc = budgetCalculationService.calculate(budget);
                    return new BudgetHealthItem(
                            budget.getId(),
                            resolveDisplayName(budget),
                            budget.getUpdatedAt(),
                            calc.getStatus(),
                            budget.getCurrency(),
                            budget.getAmount(),
                            calc.getSpent(),
                            calc.getRemaining(),
                            calc.getPercentage(),
                            budget.getWallet() != null ? budget.getWallet().getName() : null,
                            budget.getCategory() != null ? budget.getCategory().getName() : null
                    );
                })
                .sorted(Comparator.comparing(BudgetHealthItem::percentage,
                        Comparator.reverseOrder())
                        .thenComparing(BudgetHealthItem::updatedAt,
                                Comparator.reverseOrder()))
                .limit(3)
                .toList();
    }

    /**
     * Builds the "Activity breakdown" widget: percentage share of incomes,
     * expenses and transfers among all transactions this month, plus the
     * overall change in transaction volume vs last month.
     *
     * @param userId the authenticated user's ID.
     * @return the activity breakdown.
     */
    public ActivityBreakdownResponse getActivityBreakdown(final UUID userId) {
        userService.validateUserActive(userId);
        List<UUID> walletIds = repositoryWalletUser
                .findWalletIdsByUserId(userId);

        if (walletIds.isEmpty()) {
            return new ActivityBreakdownResponse(0, 0.0, 0.0, 0.0, 0.0);
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate startOfThisMonth = today.withDayOfMonth(1);
        LocalDate endOfLastMonth = startOfThisMonth.minusDays(1);
        LocalDate startOfLastMonth = endOfLastMonth.withDayOfMonth(1);

        Instant startOfThisMonthInstant =
                startOfThisMonth.atStartOfDay(clock.getZone()).toInstant();
        Instant startOfTomorrowInstant =
                today.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        Instant startOfLastMonthInstant =
                startOfLastMonth.atStartOfDay(clock.getZone()).toInstant();

        long incomeCount = repositoryIncome.countByWalletsAndDateRange(
                walletIds, startOfThisMonth, today);
        long expenseCount = repositoryExpense.countByWalletsAndDateRange(
                walletIds, startOfThisMonth, today);
        long transferCount = repositoryTransfer.countByWalletsAndDateRange(
                walletIds, startOfThisMonthInstant, startOfTomorrowInstant);

        long totalThisMonth = incomeCount + expenseCount + transferCount;

        long incomeLast = repositoryIncome.countByWalletsAndDateRange(
                walletIds, startOfLastMonth, endOfLastMonth);
        long expenseLast = repositoryExpense.countByWalletsAndDateRange(
                walletIds, startOfLastMonth, endOfLastMonth);
        long transferLast = repositoryTransfer.countByWalletsAndDateRange(
                walletIds, startOfLastMonthInstant, startOfThisMonthInstant);

        long totalLastMonth = incomeLast + expenseLast + transferLast;

        return new ActivityBreakdownResponse(
                totalThisMonth,
                percentageOfTotal(incomeCount, totalThisMonth),
                percentageOfTotal(expenseCount, totalThisMonth),
                percentageOfTotal(transferCount, totalThisMonth),
                calculatePercentageChange(
                        BigDecimal.valueOf(totalLastMonth),
                        BigDecimal.valueOf(totalThisMonth)
                )
        );
    }

    private Double percentageOfTotal(final long part, final long total) {
        if (total == 0) {
            return 0.0;
        }
        return BigDecimal.valueOf(part)
                .divide(
                        BigDecimal.valueOf(total),
                        PERCENTAGE_SCALE,
                        RoundingMode.HALF_EVEN
                )
                .multiply(PERCENTAGE_MULTIPLIER)
                .setScale(PERCENTAGE_DISPLAY_SCALE, RoundingMode.HALF_EVEN)
                .doubleValue();
    }

    private String resolveDisplayName(final Budget budget) {
        String walletName = budget.getWallet() != null
                ? budget.getWallet().getName() : null;
        String categoryName = budget.getCategory() != null
                ? budget.getCategory().getName() : null;

        if (walletName != null && categoryName != null) {
            return walletName + " · " + categoryName;
        }
        if (walletName != null) {
            return walletName;
        }
        if (categoryName != null) {
            return categoryName;
        }
        return "Budget";
    }
}
