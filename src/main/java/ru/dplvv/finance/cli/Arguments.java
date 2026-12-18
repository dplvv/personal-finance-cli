package ru.dplvv.finance.cli;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ru.dplvv.finance.core.Checks;
import ru.dplvv.finance.core.Filter;
import ru.dplvv.finance.core.Kind;

/** Отделяем только нужные команде слова. Название категории может содержать пробелы. */
record Arguments(String head, String rest) {
    private static final String DATE = "([0-9]{4}-[0-9]{2}-[0-9]{2})";
    private static final Pattern PERIOD = Pattern.compile(DATE + "\\.\\." + DATE);
    private static final Pattern NUMERIC_WORD = Pattern.compile("[0-9][0-9.,]*");

    static Arguments split(String line) {
        String[] parts = line.strip().split("(?U)\\s+", 2);
        return new Arguments(parts[0], parts.length == 1 ? "" : parts[1]);
    }

    /** В «1 000,50 Еда» нельзя однозначно определить, где заканчивается сумма. */
    String categoryAfterAmount(String example) {
        Arguments category = split(require(rest, example));
        if (category.head.equals("--")) return require(category.rest, example);
        if (NUMERIC_WORD.matcher(category.head).matches()) {
            throw new IllegalArgumentException(
                    "Введите сумму без пробелов, например «1000,50 Еда». "
                            + "Если название начинается с отдельного числа, поставьте -- после суммы, например «1 -- 000,50 Еда».");
        }
        return rest;
    }

    static String require(String value, String example) {
        if (value.isBlank())
            throw new IllegalArgumentException("Пример команды «" + example + "».");
        return value;
    }

    static void noExtra(String value) {
        if (!value.isBlank())
            throw new IllegalArgumentException("Лишние аргументы. Формат команд доступен в help.");
    }

    static Kind kind(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "income", "доход" -> Kind.INCOME;
            case "expense", "расход" -> Kind.EXPENSE;
            default ->
                    throw new IllegalArgumentException(
                            "Укажите вид категории income (доход) или expense (расход).");
        };
    }

    static Filter filter(String args) {
        if (args.isBlank()) return Filter.ALL;
        Arguments first = split(args);
        LocalDate from = null;
        LocalDate to = null;
        String names = args;
        Matcher period = PERIOD.matcher(first.head);
        if (period.matches()) {
            from = Checks.date(period.group(1));
            to = Checks.date(period.group(2));
            names = first.rest;
        }
        // После маркера даже строка вида «дата..дата» является названием категории.
        Arguments categories = split(names);
        if (categories.head.equals("--")) {
            names = require(categories.rest, "stats -- 2025-01-01..2025-01-02");
        }
        Set<String> selected =
                names.isBlank()
                        ? Set.of()
                        : new LinkedHashSet<>(Arrays.asList(names.split(";", -1)));
        return new Filter(from, to, selected);
    }
}
