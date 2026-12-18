package ru.dplvv.finance.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.dplvv.finance.core.FinanceService;
import ru.dplvv.finance.infra.JsonLedgerStore;
import ru.dplvv.finance.infra.JsonReportStore;
import ru.dplvv.finance.infra.Passwords;

class FinanceCliTest {
    @TempDir Path directory;

    private String run(String script) throws IOException {
        StringWriter result = new StringWriter();
        Clock clock = Clock.fixed(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            FinanceService service =
                    new FinanceService(
                            store, new JsonReportStore(directory), new Passwords(), clock);
            BufferedReader reader = new BufferedReader(new StringReader(script));
            new FinanceCli(service, reader, new PrintWriter(result), null).run();
            assertFalse(service.signedIn());
        }
        return result.toString();
    }

    @Test
    void russianCommandsSupportSpacesDatesWarningsAndMultipleCategoryFilters() throws IOException {
        String output =
                run(
                        """
                помощь
                регистрация алекс
                demoOnly1234
                доход 2200 Зарплата @2026-01-03
                бюджет 1000 Коммунальные услуги
                расход 800 Коммунальные услуги @2026-01-04
                расход 100 Такси @2026-01-04
                расход 1200 Прочие покупки @2026-02-15
                сводка 2026-01-03..2026-01-04 Зарплата;Коммунальные услуги
                история 2026-01-04..2026-01-04 Такси
                выход
                """);
        assertFalse(output.contains("Ошибка"));
        assertFalse(output.contains("demoOnly1234"));
        assertTrue(output.contains("ПРИМЕРЫ"));
        assertTrue(output.contains("80%"));
        assertTrue(output.contains("Коммунальные услуги"));
        assertTrue(output.contains("Всего расходов 800,00"));
        assertTrue(output.contains("Всего доходов 2 200,00"));
        assertTrue(output.contains("Разница по выборке 1 400,00"));
        assertTrue(output.contains("2026-01-04 | Расход | Такси"));
    }

    @Test
    void ellipsisInCategoryIsNotTreatedAsADateRange() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                expense 15 Кафе... @2026-01-10
                expense 20 Проезд @2026-01-10
                history Кафе...
                stats Кафе...
                history 2026-01-01..2026-01-31 Кафе...
                exit
                """);
        assertFalse(output.contains("Ошибка"));
        assertEquals(2, output.split("2026-01-10 \\| Расход \\| Кафе", -1).length - 1);
        assertTrue(output.contains("Всего расходов 15,00"));
    }

    @Test
    void explicitCategoryMarkerDisambiguatesNamesThatLookLikeDates() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                expense 10 2025-01-01..2025-01-02 @2026-01-05
                expense 15 Кино @2025-01-02
                stats 2025-01-01..2025-01-02
                stats -- 2025-01-01..2025-01-02
                history -- 2025-01-01..2025-01-02
                сводка 2025-01-01..2026-01-05 -- 2025-01-01..2025-01-02; Кино
                exit
                """);
        assertFalse(output.contains("Ошибка"));
        assertTrue(output.contains("Всего расходов 15,00"));
        assertTrue(output.contains("Всего расходов 10,00"));
        assertTrue(output.contains("2026-01-05 | Расход | 2025-01-01..2025-01-02"));
        assertTrue(output.contains("Всего расходов 25,00"));
        assertThrows(IllegalArgumentException.class, () -> Arguments.filter("--"));
        assertThrows(
                IllegalArgumentException.class,
                () -> Arguments.filter("2025-01-01..2025-01-02 --"));
    }

    @Test
    void validationErrorsDoNotStopTheLoopAndEofSavesSession() throws IOException {
        String output =
                run(
                        """
                balance
                register alice
                demoOnly1234
                category expense Продукты
                expense 10.001 Еда
                expense 15 Еда @2026-02-29
                expense 5 Еда @2027-01-01
                stats 2026-02-01..2026-01-01
                stats Продукты
                history Иное
                no-such-command
                income 130,05 Подарок
                """);
        assertTrue(output.contains("Войдите"));
        assertTrue(output.contains("нет операций"));
        assertTrue(output.contains("Неизвестная категория"));
        assertTrue(output.contains("Неизвестная команда"));
        assertTrue(output.contains("хронологическом порядке"));
        assertTrue(output.contains("позже сегодняшней"));
        assertTrue(output.contains("существующая дата"));
        String reopened = run("login alice\ndemoOnly1234\nstats\nexit\n");
        assertTrue(reopened.contains("Операций 1"));
        assertTrue(reopened.contains("Баланс 130,05"));
    }

    @Test
    void pastingDisplayedBalanceCannotCreateAnExpenseInAnotherCategory() throws IOException {
        String first =
                run(
                        "register alice\ndemoOnly1234\nдоход 1000,50 Зарплата\nбюджет 500 Еда\nбаланс\n");
        String balance =
                first.substring(first.lastIndexOf("Баланс ") + "Баланс ".length())
                        .split(" руб", 2)[0];
        assertEquals("1 000,50", balance);
        String response = run("login alice\ndemoOnly1234\nрасход " + balance + " Еда\n");
        assertTrue(response.contains("без пробелов"));
        assertTrue(response.contains("1000,50 Еда"));
        assertFalse(response.contains("Сохранено."));

        String reopened = run("login alice\ndemoOnly1234\nсводка\nрасход 1000,50 Еда\nсводка\n");
        assertFalse(reopened.contains("000,50 Еда"));
        assertTrue(reopened.contains("Операций 1"));
        assertTrue(reopened.contains("Всего расходов 0,00"));
        assertTrue(reopened.contains("Операций 2"));
        assertTrue(reopened.contains("Всего расходов 1 000,50"));
        assertTrue(reopened.contains("бюджет превышен"));
        assertTrue(reopened.contains("-500,50"));
        assertTrue(reopened.contains("Баланс 0,00"));
    }

    @Test
    void ambiguousAmountsLeaveNoTransactionsCategoriesOrBudgets() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                доход 1 000 Зарплата
                income 10 000 000,50 Bonus
                расход 10 000.25 Еда @2026-01-03
                expense 1 000,50
                бюджет 1 000 Еда
                budget 1\t000.50 Food
                expense 1\u00a0000,50 Еда
                income 1\u202f000 Зарплата
                budget 1 00 Продукты
                expense 1 000,123 Еда
                income 10 --
                """);
        assertEquals(11, output.lines().filter(line -> line.contains("Ошибка.")).count());
        assertFalse(output.contains("Сохранено."));
        String reopened = run("login alice\ndemoOnly1234\ncategories\nstats\n");
        assertTrue(reopened.contains("Категорий пока нет"));
        assertTrue(reopened.contains("Операций 0"));
        assertTrue(reopened.contains("Баланс 0,00"));
    }

    @Test
    void explicitCategoryMarkerPreservesNumericNamesAndOptionalDates() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                доход 200 -- 2026
                budget 100 -- 000,50 Еда
                расход 1 -- 000,50 Еда @2026-02-01
                expense 10 24/7
                income 20 3D Печать
                history 000,50 Еда
                stats
                """);
        assertFalse(output.contains("Ошибка"));
        assertTrue(output.contains("2026-02-01 | Расход | 000,50 Еда"));
        assertTrue(output.contains("99,00"));
        assertTrue(output.contains("24/7"));
        assertTrue(output.contains("3D Печать"));
        assertTrue(output.contains("Операций 4"));
        assertTrue(output.contains("Баланс 209,00"));
    }

    @Test
    void categoryAndBudgetCommandsRespectHistoryAndAllowSafeDeletion() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                category expense Новый раздел
                budget 20 Новый раздел
                rename expense Новый раздел; Прогулки
                budget 15 Прогулки
                categories
                delete expense Прогулки
                unbudget Прогулки
                delete expense Прогулки
                categories
                logout
                exit
                """);
        assertTrue(output.contains("Прогулки"));
        assertTrue(output.contains("15,00"));
        assertTrue(output.contains("Нельзя удалить"));
        assertTrue(output.contains("Категорий пока нет"));
        assertEquals(1, output.split("Ошибка\\.", -1).length - 1);
    }

    @Test
    void importRequiresConfirmationAndOnlyRestoresSignedFile() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                income 200 Бонус
                export backup
                expense 50 Книги
                import backup
                нет
                stats
                import backup
                ДА
                stats
                exit
                """);
        assertTrue(output.contains("Импорт отменён"));
        assertTrue(output.contains("Всего расходов 50,00"));
        assertTrue(output.contains("Всего расходов 0,00"));
        assertFalse(output.contains("Ошибка"));
    }

    @Test
    void mixedFiltersListEveryUnknownNameInOrderWithoutPartialResults() throws IOException {
        String output =
                run(
                        """
                register alice
                demoOnly1234
                expense 10 Кафе
                stats Кафе; Метро; Кино; метро; КИНО
                история 2026-03-01..2026-03-01 Кафе; Кино; Метро
                stats Прогулки
                exit
                """);
        assertTrue(output.contains("Неизвестные категории «Метро», «Кино». Запрос отменён."));
        assertTrue(output.contains("Неизвестные категории «Кино», «Метро». Запрос отменён."));
        assertTrue(output.contains("Неизвестная категория «Прогулки». Запрос отменён."));
        assertEquals(
                3, output.lines().filter(line -> line.contains("командой categories")).count());
        assertFalse(output.contains("Всего расходов"));
        assertFalse(output.contains("2026-03-01 |"));
        String corrected = run("login alice\ndemoOnly1234\nstats кафе; Кафе\nexit\n");
        assertTrue(corrected.contains("Всего расходов 10,00"));
        assertTrue(corrected.contains("Операций 1"));
    }

    @Test
    void transferDeletionNeverSuggestsRenamingOrRemovingTheBudget() throws IOException {
        String output =
                run(
                        """
                register anna
                demoOnly1234
                income 100 Зарплата
                logout
                register boris
                demoOnly1234
                logout
                login anna
                demoOnly1234
                budget 70 Переводы
                transfer boris 60
                delete expense Переводы
                rename expense переводы; Поездки
                unbudget Переводы
                delete expense Переводы
                logout
                login boris
                demoOnly1234
                delete income Переводы
                rename income Переводы; Помощь
                unbudget Переводы
                history Переводы
                exit
                """);
        assertEquals(
                3,
                output.lines()
                        .filter(
                                line ->
                                        line.contains(
                                                "Нельзя удалить служебную категорию «Переводы». В ней есть переводы."))
                        .count());
        assertEquals(
                2,
                output.lines()
                        .filter(line -> line.contains("«Переводы» нельзя переименовать"))
                        .count());
        assertTrue(output.contains("«Переводы» есть только в доходах"));
        assertFalse(output.contains("Можно снять бюджет"));
        assertFalse(output.contains("Команда rename"));
        assertTrue(output.contains("от anna"));
        assertTrue(output.contains("Баланс 60,00"));
        assertEquals(6, output.lines().filter(line -> line.contains("Ошибка.")).count());
    }
}
