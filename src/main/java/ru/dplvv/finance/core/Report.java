package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Суммы отчёта следуют фильтру. Остатки бессрочных бюджетов всегда учитывают всю историю. */
public record Report(
        BigDecimal income, BigDecimal expenses, BigDecimal balance, int count, List<Line> lines) {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal WARNING = new BigDecimal("0.8");

    public record Line(
            Kind kind, String name, BigDecimal total, BigDecimal budget, BigDecimal remaining) {}

    static Report calculate(Wallet wallet, Filter filter) {
        Predicate<String> selected = filter.select(wallet.categories());
        Map<String, BigDecimal> totals = new HashMap<>();
        Map<String, BigDecimal> spending = new HashMap<>();
        int count = 0;
        for (Entry entry : wallet.entries()) {
            if (!selected.test(entry.category())) continue;
            String key = Category.key(entry.kind(), entry.category());
            if (entry.kind() == Kind.EXPENSE) spending.merge(key, entry.amount(), BigDecimal::add);
            if (filter.acceptsDate(entry)) {
                count++;
                totals.merge(key, entry.amount(), BigDecimal::add);
            }
        }
        BigDecimal income = ZERO;
        BigDecimal expenses = ZERO;
        List<Line> lines = new ArrayList<>();
        for (Category category : wallet.categories()) {
            if (!selected.test(category.name())) continue;
            BigDecimal amount = totals.getOrDefault(category.key(), ZERO);
            if (category.kind() == Kind.INCOME) income = income.add(amount);
            else expenses = expenses.add(amount);
            BigDecimal remaining =
                    category.budget() == null
                            ? null
                            : category.budget()
                                    .subtract(spending.getOrDefault(category.key(), ZERO));
            lines.add(
                    new Line(
                            category.kind(),
                            category.name(),
                            amount,
                            category.budget(),
                            remaining));
        }
        return new Report(income, expenses, income.subtract(expenses), count, List.copyOf(lines));
    }

    public enum Condition {
        DEFICIT,
        ZERO_BALANCE,
        NEAR_LIMIT,
        AT_LIMIT,
        OVER_LIMIT
    }

    /** Строка отчёта нужна только для предупреждений по конкретному бюджету. */
    public record Alert(Condition condition, Line line) {}

    public List<Alert> alerts() {
        List<Alert> messages = new ArrayList<>();
        if (expenses.compareTo(income) > 0) messages.add(new Alert(Condition.DEFICIT, null));
        if (balance.signum() == 0) messages.add(new Alert(Condition.ZERO_BALANCE, null));
        for (Line line : lines) {
            if (line.budget() == null) continue;
            if (line.remaining().signum() < 0) {
                messages.add(new Alert(Condition.OVER_LIMIT, line));
            } else if (line.remaining().signum() == 0) {
                messages.add(new Alert(Condition.AT_LIMIT, line));
            } else if (line.budget()
                            .subtract(line.remaining())
                            .compareTo(line.budget().multiply(WARNING))
                    >= 0) {
                messages.add(new Alert(Condition.NEAR_LIMIT, line));
            }
        }
        return List.copyOf(messages);
    }
}
