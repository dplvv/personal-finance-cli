package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Неизменяемый снимок. Каждое изменение строит новое, уже проверенное состояние. */
public record Wallet(List<Category> categories, List<Entry> entries) {
    public Wallet {
        categories = List.copyOf(Checks.required(categories, "Категории"));
        entries = List.copyOf(Checks.required(entries, "Операции"));
        Map<String, Category> index = new HashMap<>();
        for (Category category : categories) {
            if (index.put(category.key(), category) != null) {
                throw new IllegalArgumentException(
                        "Категория «"
                                + category.name()
                                + "» уже существует для вида «"
                                + category.kind().label()
                                + "».");
            }
        }
        for (Entry entry : entries) {
            Category category = index.get(Category.key(entry.kind(), entry.category()));
            if (category == null || !category.name().equals(entry.category())) {
                throw new IllegalArgumentException(
                        "Операция ссылается на отсутствующую категорию.");
            }
        }
    }

    public static Wallet empty() {
        return new Wallet(List.of(), List.of());
    }

    private Category find(Kind kind, String name) {
        String key = Category.key(kind, Checks.name(name));
        return categories.stream().filter(c -> c.key().equals(key)).findFirst().orElse(null);
    }

    private Category require(Kind kind, String name) {
        Category category = find(kind, name);
        if (category == null)
            throw new IllegalArgumentException(
                    "Неизвестная категория «"
                            + Checks.name(name)
                            + "» для вида «"
                            + kind.label()
                            + "».");
        return category;
    }

    private static String categoryName(String name) {
        String clean = Checks.name(name);
        return Entry.TRANSFERS.equalsIgnoreCase(clean) ? Entry.TRANSFERS : clean;
    }

    public Wallet addCategory(Kind kind, String name) {
        return addCategory(new Category(kind, categoryName(name), null));
    }

    private Wallet addCategory(Category category) {
        List<Category> changed = new ArrayList<>(categories);
        changed.add(category);
        return new Wallet(changed, entries);
    }

    public Wallet rename(Kind kind, String name, String newName) {
        Category original = require(kind, name);
        String target = Checks.name(newName);
        if (Entry.TRANSFERS.equalsIgnoreCase(original.name())) {
            throw new IllegalArgumentException(
                    "Служебную категорию «Переводы» нельзя переименовать.");
        }
        if (Entry.TRANSFERS.equalsIgnoreCase(target)) {
            throw new IllegalArgumentException(
                    "Название «Переводы» зарезервировано. Выберите другое название.");
        }
        if (original.name().equals(target))
            throw new IllegalArgumentException("Укажите новое название.");
        return replace(
                original,
                new Category(kind, target, original.budget()),
                entries.stream().map(e -> matches(e, original) ? e.renamed(target) : e).toList());
    }

    public Wallet delete(Kind kind, String name) {
        Category category = require(kind, name);
        if (entries.stream().anyMatch(e -> matches(e, category))) {
            if (Entry.TRANSFERS.equalsIgnoreCase(category.name())) {
                throw new IllegalArgumentException(
                        "Нельзя удалить служебную категорию «Переводы». В ней есть переводы.");
            }
            throw new IllegalArgumentException(
                    "Нельзя удалить категорию «"
                            + category.name()
                            + "» с операциями. Команда rename изменит название и сохранит историю.");
        }
        if (category.budget() != null) {
            throw new IllegalArgumentException(
                    "Нельзя удалить категорию с бюджетом. Сначала выполните «unbudget "
                            + category.name()
                            + "», затем повторите удаление.");
        }
        List<Category> changed = new ArrayList<>(categories);
        changed.remove(category);
        return new Wallet(changed, entries);
    }

    public Wallet setBudget(String name, BigDecimal limit) {
        Checks.required(limit, "Лимит расходов");
        Category original = find(Kind.EXPENSE, name);
        if (original == null) {
            return addCategory(new Category(Kind.EXPENSE, categoryName(name), limit));
        }
        return replace(original, new Category(Kind.EXPENSE, original.name(), limit), entries);
    }

    public Wallet removeBudget(String name) {
        Category original = find(Kind.EXPENSE, name);
        if (original == null) {
            Category income = find(Kind.INCOME, name);
            if (income != null) {
                throw new IllegalArgumentException(
                        "«"
                                + income.name()
                                + "» есть только в доходах. Бюджеты действуют только для расходов.");
            }
            throw new IllegalArgumentException(
                    "Неизвестная категория расходов «"
                            + Checks.name(name)
                            + "». Проверьте список командой categories.");
        }
        if (original.budget() == null)
            throw new IllegalArgumentException(
                    "Для категории расходов «" + original.name() + "» бюджет не задан.");
        return replace(original, new Category(Kind.EXPENSE, original.name(), null), entries);
    }

    private Wallet replace(Category original, Category replacement, List<Entry> operations) {
        List<Category> changed = new ArrayList<>(categories);
        changed.set(changed.indexOf(original), replacement);
        return new Wallet(changed, operations);
    }

    private static boolean matches(Entry entry, Category category) {
        return entry.kind() == category.kind() && entry.category().equals(category.name());
    }

    public Wallet record(Kind kind, String name, BigDecimal amount, LocalDate day) {
        String clean = Checks.name(name);
        Category existing = find(kind, clean);
        return append(
                new Entry(
                        kind,
                        existing == null ? clean : existing.name(),
                        amount,
                        Checks.required(day, "Дата").toString(),
                        null,
                        null));
    }

    Wallet append(Entry entry) {
        List<Category> changed = new ArrayList<>(categories);
        if (find(entry.kind(), entry.category()) == null) {
            changed.add(new Category(entry.kind(), entry.category(), null));
        }
        List<Entry> operations = new ArrayList<>(entries);
        operations.add(entry);
        return new Wallet(changed, operations);
    }

    public List<Entry> history(Filter filter) {
        Predicate<String> selected = filter.select(categories);
        return entries.stream()
                .filter(e -> selected.test(e.category()))
                .filter(filter::acceptsDate)
                .toList();
    }

    public Report report(Filter filter) {
        return Report.calculate(this, filter);
    }

    public BigDecimal balance() {
        return report(Filter.ALL).balance();
    }
}
