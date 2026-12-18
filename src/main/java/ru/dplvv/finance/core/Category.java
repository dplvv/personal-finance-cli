package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.util.Locale;

/** Лимит относится ко всему сроку ведения кошелька. null означает отсутствие лимита. */
public record Category(Kind kind, String name, BigDecimal budget) {
    public Category {
        Checks.required(kind, "Вид категории");
        name = Checks.name(name);
        if (budget != null) {
            if (kind != Kind.EXPENSE)
                throw new IllegalArgumentException("Бюджет можно установить только для расходов.");
            budget = Checks.amount(budget);
        }
    }

    String key() {
        return key(kind, name);
    }

    static String key(Kind kind, String name) {
        return kind + ":" + nameKey(name);
    }

    static String nameKey(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
