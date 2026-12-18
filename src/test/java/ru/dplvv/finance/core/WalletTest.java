package ru.dplvv.finance.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.dplvv.finance.core.Kind.EXPENSE;
import static ru.dplvv.finance.core.Kind.INCOME;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class WalletTest {
    private static final LocalDate JAN = LocalDate.of(2026, 1, 31);
    private static final LocalDate FEB = JAN.plusDays(1);

    private static BigDecimal money(String amount) {
        return Checks.amount(amount);
    }

    private static Report.Line line(Report report, String name) {
        return report.lines().stream().filter(l -> l.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void promoItExampleIncludesAllCategoryTotalsAndNegativeRemainingBudget() {
        Wallet wallet =
                Wallet.empty()
                        .record(EXPENSE, "Еда", money("300"), JAN)
                        .record(EXPENSE, "Еда", money("500"), JAN)
                        .record(EXPENSE, "Развлечения", money("3000"), JAN)
                        .record(EXPENSE, "Коммунальные услуги", money("3000"), JAN)
                        .record(EXPENSE, "Такси", money("1500"), JAN)
                        .record(INCOME, "Зарплата", money("20000"), JAN)
                        .record(INCOME, "Зарплата", money("40000"), JAN)
                        .record(INCOME, "Бонус", money("3000"), JAN)
                        .setBudget("Еда", money("4000"))
                        .setBudget("Развлечения", money("3000"))
                        .setBudget("Коммунальные услуги", money("2500"));

        Report report = wallet.report(Filter.ALL);
        assertEquals(8, report.count());
        assertEquals(money("63000"), report.income());
        assertEquals(money("8300"), report.expenses());
        assertEquals(money("54700"), report.balance());
        assertEquals(money("60000"), line(report, "Зарплата").total());
        assertEquals(money("3000"), line(report, "Бонус").total());
        assertEquals(money("800"), line(report, "Еда").total());
        assertEquals(money("3000"), line(report, "Развлечения").total());
        assertEquals(money("3000"), line(report, "Коммунальные услуги").total());
        assertEquals(money("1500"), line(report, "Такси").total());
        assertEquals(money("3200"), line(report, "Еда").remaining());
        assertEquals(new BigDecimal("0.00"), line(report, "Развлечения").remaining());
        assertEquals(new BigDecimal("-500.00"), line(report, "Коммунальные услуги").remaining());
        assertNull(line(report, "Такси").remaining());
        assertEquals(2, report.alerts().size());
    }

    @Test
    void decimalFractionsAndCommasDoNotIntroduceRoundingErrors() {
        Wallet wallet =
                Wallet.empty()
                        .record(INCOME, "Прочее", money("0,10"), JAN)
                        .record(INCOME, "Прочее", money("0.2"), JAN)
                        .record(EXPENSE, "Прочее", money("0.30"), JAN);
        assertEquals(new BigDecimal("0.00"), wallet.balance());
        assertEquals(2, wallet.categories().size());
        assertEquals(
                Report.Condition.ZERO_BALANCE,
                wallet.report(Filter.ALL).alerts().get(0).condition());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {"0", "-1", "1.001", "0,00", "1e9", "2 500", "NaN", "1000000000000000", "9."})
    void invalidAmountsAreRejected(String amount) {
        assertThrows(IllegalArgumentException.class, () -> Checks.amount(amount));
    }

    @Test
    void domainRejectsInvalidMoneyEvenWithoutConsoleParser() {
        Wallet wallet = Wallet.empty();
        assertThrows(
                IllegalArgumentException.class,
                () -> wallet.record(EXPENSE, "Еда", BigDecimal.ZERO, JAN));
        assertThrows(
                IllegalArgumentException.class,
                () -> wallet.setBudget("Проезд", new BigDecimal("-3")));
        assertThrows(
                IllegalArgumentException.class,
                () -> wallet.setBudget("Проезд", new BigDecimal("1.114")));
        assertThrows(
                IllegalArgumentException.class, () -> new Category(INCOME, "Проезд", money("10")));
    }

    @Test
    void renamePreservesHistoryAndBudgetAndDoesNotAffectOtherKind() {
        Wallet before =
                Wallet.empty()
                        .setBudget("  Общие   траты ", money("50"))
                        .record(EXPENSE, "общие траты", money("5.25"), JAN)
                        .record(INCOME, "Общие траты", money("7"), FEB);
        Wallet after = before.rename(EXPENSE, "ОБЩИЕ ТРАТЫ", "На дом");
        assertEquals("Общие траты", before.entries().get(0).category());
        assertEquals("На дом", after.entries().get(0).category());
        assertEquals("Общие траты", after.entries().get(1).category());
        assertEquals(money("44.75"), line(after.report(Filter.ALL), "На дом").remaining());
        assertEquals(before.balance(), after.balance());
    }

    @Test
    void editAndRemoveBudgetKeepAllOperations() {
        Wallet before = Wallet.empty().record(EXPENSE, "Кафе", money("90"), JAN);
        Wallet limited = before.setBudget("Кафе", money("100")).setBudget("кафе", money("105"));
        assertEquals(1, limited.categories().size());
        assertEquals(money("15"), line(limited.report(Filter.ALL), "Кафе").remaining());
        assertEquals(before, limited.removeBudget("Кафе"));
        assertThrows(IllegalArgumentException.class, () -> before.removeBudget("Кафе"));
    }

    @Test
    void onlyUnusedCategoriesCanBeDeleted() {
        Wallet before =
                Wallet.empty()
                        .setBudget("Еда", money("5"))
                        .record(EXPENSE, "Такси", money("2"), JAN);
        assertThrows(IllegalArgumentException.class, () -> before.delete(EXPENSE, "Еда"));
        assertThrows(IllegalArgumentException.class, () -> before.delete(EXPENSE, "Такси"));
        assertEquals(1, before.removeBudget("Еда").delete(EXPENSE, "Еда").categories().size());
    }

    @Test
    void duplicateOrMissingOrReservedOrEmptyCategoryCannotCorruptHistory() {
        Wallet before =
                Wallet.empty()
                        .record(EXPENSE, "Еда", money("10"), JAN)
                        .addCategory(EXPENSE, "Транспорт");
        assertThrows(IllegalArgumentException.class, () -> before.addCategory(EXPENSE, "  ЕДА "));
        assertThrows(
                IllegalArgumentException.class, () -> before.rename(EXPENSE, "Еда", "транспорт"));
        assertThrows(
                IllegalArgumentException.class, () -> before.rename(EXPENSE, "Еда", "Переводы"));
        assertThrows(IllegalArgumentException.class, () -> before.rename(EXPENSE, "Нет", "Есть"));
        assertThrows(IllegalArgumentException.class, () -> before.delete(INCOME, "Еда"));
        assertThrows(IllegalArgumentException.class, () -> before.addCategory(EXPENSE, "   "));
        assertThrows(
                IllegalArgumentException.class, () -> before.addCategory(EXPENSE, "Кафе;Кино"));
        assertThrows(
                IllegalArgumentException.class,
                () -> before.record(INCOME, "переводы", money("50"), JAN));
        assertEquals(1, before.entries().size());
    }

    @Test
    void invalidCalendarDatesAndOrphanEntriesAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new Entry(EXPENSE, "Кино", money("80"), "2026-02-29", null, null));
        Entry entry = new Entry(EXPENSE, "Кино", money("80"), "2024-02-29", null, null);
        assertThrows(IllegalArgumentException.class, () -> new Wallet(List.of(), List.of(entry)));
    }

    @Test
    void immutableSnapshotDoesNotExposeLists() {
        List<Category> categories = new ArrayList<>();
        categories.add(new Category(INCOME, "Бонус", null));
        Wallet wallet = new Wallet(categories, List.of());
        categories.clear();
        assertEquals(1, wallet.categories().size());
        assertThrows(UnsupportedOperationException.class, () -> wallet.categories().clear());
        assertThrows(UnsupportedOperationException.class, () -> wallet.entries().clear());
    }

    @Test
    void reportAndHistoryFilterByInclusiveDatesAndSeveralCategoriesTogether() {
        Wallet wallet =
                Wallet.empty()
                        .record(INCOME, "Оклад", money("200"), JAN)
                        .record(EXPENSE, "Еда", money("40"), FEB)
                        .record(EXPENSE, "Кино", money("30"), FEB)
                        .record(EXPENSE, "Еда", money("10"), FEB.plusDays(1))
                        .setBudget("Еда", money("100"));
        Filter selected = new Filter(JAN, FEB, Set.of("оклад", "ЕДА"));
        Report report = wallet.report(selected);
        assertEquals(2, report.count());
        assertEquals(2, report.lines().size());
        assertEquals(wallet.entries().subList(0, 2), wallet.history(selected));
        assertEquals(money("200"), report.income());
        assertEquals(money("40"), report.expenses());
        assertEquals(money("160"), report.balance());
        assertEquals(money("50"), line(report, "Еда").remaining());
    }

    @Test
    void categoryIndexAndFilterUseTheSameUnicodeCaseMapping() {
        Wallet wallet =
                Wallet.empty()
                        .record(EXPENSE, "İstanbul", money("20"), JAN)
                        .record(EXPENSE, "İSTANBUL", money("5"), FEB);
        Filter filter = new Filter(null, null, Set.of("İstanbul"));
        assertEquals(1, wallet.categories().size());
        assertEquals(wallet.entries(), wallet.history(filter));
        assertEquals(money("25"), wallet.report(filter).expenses());
    }

    @Test
    void unknownFilterAndEmptyResultsAreDistinct() {
        Wallet wallet = Wallet.empty().addCategory(INCOME, "Бонус");
        assertEquals(0, wallet.report(new Filter(JAN, JAN, Set.of("Бонус"))).count());
        Filter unknown = new Filter(null, null, Set.of("Бонус", "Иное"));
        assertThrows(IllegalArgumentException.class, () -> wallet.report(unknown));
        assertThrows(IllegalArgumentException.class, () -> wallet.history(unknown));
        assertThrows(IllegalArgumentException.class, () -> new Filter(FEB, JAN, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new Filter(null, FEB, Set.of()));
    }

    @Test
    void budgetWarningThresholdIsInclusiveAndExclusiveOfLaterStates() {
        Wallet wallet =
                Wallet.empty()
                        .record(INCOME, "Оклад", money("300"), JAN)
                        .setBudget("Транспорт", money("100"))
                        .record(EXPENSE, "Транспорт", money("79.99"), JAN);
        assertTrue(wallet.report(Filter.ALL).alerts().isEmpty());
        wallet = wallet.record(EXPENSE, "Транспорт", money("0.01"), JAN);
        assertEquals(
                Report.Condition.NEAR_LIMIT, wallet.report(Filter.ALL).alerts().get(0).condition());
        wallet = wallet.record(EXPENSE, "Транспорт", money("20"), JAN);
        assertEquals(
                Report.Condition.AT_LIMIT, wallet.report(Filter.ALL).alerts().get(0).condition());
        wallet = wallet.record(EXPENSE, "Транспорт", money("0.01"), JAN);
        assertEquals(1, wallet.report(Filter.ALL).alerts().size());
        assertEquals(
                Report.Condition.OVER_LIMIT, wallet.report(Filter.ALL).alerts().get(0).condition());
    }

    @Test
    void spendingMoreThanIncomeIsRecordedAndReported() {
        Wallet wallet = Wallet.empty().record(EXPENSE, "Дорога", money("1.05"), FEB);
        assertEquals(new BigDecimal("-1.05"), wallet.balance());
        assertEquals(
                Report.Condition.DEFICIT, wallet.report(Filter.ALL).alerts().get(0).condition());
    }

    @Test
    void deletingUsedCategoriesSuggestsOnlyActionsThatPreserveHistory() {
        Wallet both =
                Wallet.empty()
                        .record(INCOME, "Общее", money("7"), JAN)
                        .record(EXPENSE, "Общее", money("2"), JAN)
                        .setBudget("Общее", money("5"));
        for (Wallet wallet : List.of(both, both.removeBudget("Общее"))) {
            for (Kind kind : Kind.values()) {
                String message =
                        assertThrows(
                                        IllegalArgumentException.class,
                                        () -> wallet.delete(kind, "общее"))
                                .getMessage();
                assertEquals(
                        "Нельзя удалить категорию «Общее» с операциями. Команда rename изменит название и сохранит историю.",
                        message);
                assertEquals(wallet.balance(), wallet.rename(kind, "Общее", "Разное").balance());
            }
        }
        assertEquals(2, both.entries().size());
    }

    @Test
    void removalHintsUseOnlyTheSelectedKindAndRespectExistingBudgets() {
        Wallet income = Wallet.empty().record(INCOME, "Подарки", money("7"), JAN);
        Wallet both = income.setBudget("Подарки", money("4"));
        String message =
                assertThrows(IllegalArgumentException.class, () -> both.delete(EXPENSE, "подарки"))
                        .getMessage();
        assertTrue(message.contains("Сначала выполните «unbudget Подарки»"));
        Wallet unlimited = both.removeBudget("Подарки");
        assertTrue(
                assertThrows(
                                IllegalArgumentException.class,
                                () -> unlimited.removeBudget("Подарки"))
                        .getMessage()
                        .contains("бюджет не задан"));
        assertEquals(income, unlimited.delete(EXPENSE, "подарки"));
        assertTrue(
                assertThrows(IllegalArgumentException.class, () -> income.removeBudget("Подарки"))
                        .getMessage()
                        .contains("только в доходах"));
        assertTrue(
                assertThrows(IllegalArgumentException.class, () -> income.removeBudget("Такси"))
                        .getMessage()
                        .contains("Неизвестная категория расходов"));
    }

    @Test
    void emptyTransferCategoryCanBeRemovedOnceItsBudgetIsCleared() {
        Wallet wallet = Wallet.empty().setBudget("ПЕРЕВОДЫ", money("20"));
        assertTrue(
                assertThrows(
                                IllegalArgumentException.class,
                                () -> wallet.delete(EXPENSE, "переводы"))
                        .getMessage()
                        .contains("unbudget Переводы"));
        assertEquals(Wallet.empty(), wallet.removeBudget("Переводы").delete(EXPENSE, "Переводы"));
        Wallet regular = Wallet.empty().addCategory(INCOME, "Другое");
        assertTrue(
                assertThrows(
                                IllegalArgumentException.class,
                                () -> regular.rename(INCOME, "Другое", "Переводы"))
                        .getMessage()
                        .contains("Выберите другое название"));
    }
}
