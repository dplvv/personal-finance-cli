package ru.dplvv.finance.cli;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.util.Locale;
import ru.dplvv.finance.core.Checks;
import ru.dplvv.finance.core.Filter;
import ru.dplvv.finance.core.FinanceService;
import ru.dplvv.finance.core.Kind;

public final class FinanceCli {
    private static final String HELP =
            """
            УЧЁТНАЯ ЗАПИСЬ
              register / регистрация  <логин>   Создать кошелёк и войти
              login / вход            <логин>   Войти в существующий кошелёк
              logout / выйти                    Сохранить и сменить пользователя
              exit / выход                      Сохранить и завершить программу
              help / помощь                     Показать справку
            ОПЕРАЦИИ
              income / доход      <сумма> <категория> [@ГГГГ-ММ-ДД]
              expense / расход    <сумма> <категория> [@ГГГГ-ММ-ДД]
              transfer / перевод  <логин получателя> <сумма>
              Суммы вводите без пробелов, например 1000,50. Это правило действует и для бюджета.
              Если название начинается с отдельного числа, ставьте -- после суммы.
            КАТЕГОРИИ И БЮДЖЕТЫ
              categories / категории
              category / категория  <вид> <название>
              rename / переименовать <вид> <старое название> ; <новое название>
              delete / удалить      <вид> <название>
              budget / бюджет       <новый лимит> <категория расходов>
              unbudget / снять      <категория расходов>
              Вид категории — доход или расход. Лимит действует за всё время.
            ОТЧЁТЫ
              balance / баланс
              stats / сводка      [дата..дата] [--] [категория; другая категория]
              history / история   [дата..дата] [--] [категория; другая категория]
              Если название совпадает с периодом, поставьте -- перед списком категорий.
              export / экспорт    <имя>   Сохранить личный отчёт и снимок в JSON
              import / импорт     <имя>   Заменить кошелёк своим снимком с подтверждением
            ПРИМЕРЫ
              доход 60000 Зарплата
              бюджет 4000 Еда
              расход 350,25 Еда @2025-01-12
              расход 1500 Коммунальные услуги
              расход 150 -- 7 дней
              сводка 2025-01-01..2025-01-31 Еда; Коммунальные услуги
              история -- 2025-01-01..2025-01-02
              переименовать расход Еда; Продукты
              экспорт январь
            Вводите названия без кавычек. Дата по умолчанию — сегодня в часовом поясе базы.
            """;

    private final FinanceService service;
    private final BufferedReader input;
    private final PrintWriter out;
    private final Console console;
    private final Output view;

    public FinanceCli(
            FinanceService service, BufferedReader input, PrintWriter out, Console console) {
        this.service = service;
        this.input = input;
        this.out = out;
        this.console = console;
        view = new Output(out);
    }

    public void run() throws IOException {
        out.println("Личные финансы · суммы в рублях");
        out.println("Начните с «register логин» или «login логин». Список команд — help.");
        try {
            while (true) {
                out.print(service.signedIn() ? service.login() + " > " : "гость > ");
                out.flush();
                String line = input.readLine();
                if (line == null) break;
                if (line.isBlank()) continue;
                try {
                    if (!execute(Arguments.split(line))) break;
                } catch (IllegalArgumentException | IllegalStateException error) {
                    out.println("Ошибка. " + error.getMessage());
                } catch (IOException error) {
                    out.println("Ошибка ввода-вывода. " + error.getMessage());
                }
            }
        } finally {
            service.logout();
            out.flush();
        }
    }

    private boolean execute(Arguments line) throws IOException {
        String command = line.head().toLowerCase(Locale.ROOT);
        String args = line.rest();
        switch (command) {
            case "exit", "выход" -> {
                Arguments.noExtra(args);
                return false;
            }
            case "help", "помощь", "?" -> {
                Arguments.noExtra(args);
                out.print(HELP);
            }
            case "login", "вход" -> signIn(args, false);
            case "register", "регистрация" -> signIn(args, true);
            case "logout", "выйти" -> {
                Arguments.noExtra(args);
                if (!service.signedIn()) throw new IllegalStateException("Нет открытого сеанса.");
                service.logout();
                out.println("Кошелёк сохранён. Можно войти под другим логином.");
            }
            default -> walletCommand(command, args);
        }
        return true;
    }

    private void signIn(String rawLogin, boolean register) throws IOException {
        if (service.signedIn()) throw new IllegalStateException("Сначала выйдите командой logout.");
        String login = Checks.login(rawLogin);
        String prompt = register ? "Новый пароль (8–256 кодовых точек Unicode) > " : "Пароль > ";
        char[] password;
        if (console != null) {
            password = console.readPassword("%s", prompt);
        } else {
            out.print(prompt);
            out.flush();
            String value = input.readLine();
            password = value == null ? null : value.toCharArray();
        }
        if (password == null) return;
        if (register) service.register(login, password);
        else service.login(login, password);
        out.println("Открыт кошелёк " + service.login() + ".");
        view.status(service.wallet());
    }

    private void walletCommand(String command, String args) throws IOException {
        if (!service.signedIn())
            throw new IllegalStateException(
                    "Войдите через login или создайте кошелёк через register. Справка — help.");
        switch (command) {
            case "balance", "баланс" -> {
                Arguments.noExtra(args);
                view.balance(service.wallet().balance());
            }
            case "categories", "категории" -> {
                Arguments.noExtra(args);
                view.categories(service.wallet());
            }
            case "stats", "сводка" -> {
                Filter filter = Arguments.filter(args);
                view.report(service.wallet().report(filter), filter);
            }
            case "history", "история" ->
                    view.history(service.wallet().history(Arguments.filter(args)));
            case "export", "экспорт" ->
                    out.println(
                            "Отчёт сохранён в "
                                    + service.exportReport(
                                            Arguments.require(args, "export январь")));
            default -> change(command, args);
        }
    }

    private void change(String command, String args) throws IOException {
        Arguments parts = Arguments.split(args);
        switch (command) {
            case "income", "доход", "expense", "расход" -> record(Arguments.kind(command), parts);
            case "transfer", "перевод" ->
                    service.transfer(
                            parts.head(),
                            Checks.amount(Arguments.require(parts.rest(), "transfer anna 1500")));
            case "category", "категория" ->
                    service.addCategory(
                            Arguments.kind(parts.head()),
                            Arguments.require(parts.rest(), "category расход Еда"));
            case "delete", "удалить" ->
                    service.delete(
                            Arguments.kind(parts.head()),
                            Arguments.require(parts.rest(), "delete расход Еда"));
            case "rename", "переименовать" -> {
                String[] names = parts.rest().split(";", -1);
                if (names.length != 2)
                    throw new IllegalArgumentException(
                            "Пример команды «rename расход Еда; Продукты».");
                service.rename(Arguments.kind(parts.head()), names[0], names[1]);
            }
            case "budget", "бюджет" ->
                    service.setBudget(
                            parts.categoryAfterAmount("budget 4000 Еда"),
                            Checks.amount(parts.head()));
            case "unbudget", "снять" ->
                    service.removeBudget(Arguments.require(args, "unbudget Еда"));
            case "import", "импорт" -> {
                Arguments.require(args, "import январь");
                out.print(
                        "Снимок заменит текущие операции, категории и бюджеты. Для подтверждения введите ДА > ");
                out.flush();
                if (!"ДА".equalsIgnoreCase(input.readLine())) {
                    out.println("Импорт отменён.");
                    return;
                }
                service.importReport(args);
            }
            default ->
                    throw new IllegalArgumentException(
                            "Неизвестная команда. Список команд — help.");
        }
        out.println("Сохранено.");
        view.status(service.wallet());
    }

    private void record(Kind kind, Arguments parts) throws IOException {
        String category = parts.categoryAfterAmount(kind.label() + " 100 Новая категория");
        int dateStart = category.lastIndexOf(" @");
        LocalDate day = service.today();
        if (dateStart >= 0) {
            day = Checks.date(category.substring(dateStart + 2));
            category = category.substring(0, dateStart);
        }
        service.record(kind, category, Checks.amount(parts.head()), day);
    }
}
