package ru.dplvv.finance.core;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Включает обе границы периода. Пустое множество означает все категории. */
public record Filter(LocalDate from, LocalDate to, Set<String> names) {
    public static final Filter ALL = new Filter(null, null, Set.of());

    public Filter {
        if ((from == null) != (to == null) || (from != null && from.isAfter(to))) {
            throw new IllegalArgumentException(
                    "Укажите обе границы периода в хронологическом порядке.");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String name : Checks.required(names, "Категории")) {
            normalized.add(Checks.name(name));
        }
        names = Collections.unmodifiableSet(normalized);
    }

    /** Проверяем весь запрос до расчёта. В ошибке сохраняем порядок и написание названий. */
    Predicate<String> select(List<Category> categories) {
        if (names.isEmpty()) return name -> true;
        Map<String, String> missing = new LinkedHashMap<>();
        for (String name : names) missing.putIfAbsent(Category.nameKey(name), name);
        Set<String> requested = Set.copyOf(missing.keySet());
        for (Category category : categories) missing.remove(Category.nameKey(category.name()));
        if (!missing.isEmpty()) {
            String label = missing.size() == 1 ? "Неизвестная категория" : "Неизвестные категории";
            throw new IllegalArgumentException(
                    label
                            + " «"
                            + String.join("», «", missing.values())
                            + "». Запрос отменён. Проверьте названия командой categories.");
        }
        return name -> requested.contains(Category.nameKey(name));
    }

    boolean acceptsDate(Entry entry) {
        if (from == null) return true;
        LocalDate day = LocalDate.parse(entry.date());
        return !day.isBefore(from) && !day.isAfter(to);
    }
}
