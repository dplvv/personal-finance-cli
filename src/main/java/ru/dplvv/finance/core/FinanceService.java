package ru.dplvv.finance.core;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Одна пользовательская сессия. Сначала фиксируем изменения на диске и только потом публикуем новый
 * снимок в памяти. При ошибке записи активным остаётся старый снимок.
 */
public final class FinanceService {
    private final LedgerStore store;
    private final ReportStore reports;
    private final Authentication authentication;
    private final Clock clock;
    private Ledger ledger;
    private Account current;

    public FinanceService(
            LedgerStore store, ReportStore reports, Authentication authentication, Clock clock) {
        this.store = store;
        this.reports = reports;
        this.authentication = authentication;
        this.clock = clock;
    }

    public boolean signedIn() {
        return current != null;
    }

    public String login() {
        return active().login();
    }

    public Wallet wallet() {
        return active().wallet();
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    private Account active() {
        if (!signedIn())
            throw new IllegalStateException(
                    "Сначала войдите по команде login или зарегистрируйтесь по команде register.");
        return current;
    }

    /** После успешной регистрации сразу открывается личный кошелёк. */
    public void register(String login, char[] password) throws IOException {
        authenticate(login, password, true);
    }

    public void login(String login, char[] password) throws IOException {
        authenticate(login, password, false);
    }

    private void authenticate(String rawLogin, char[] password, boolean register)
            throws IOException {
        Checks.required(password, "Пароль");
        try {
            if (signedIn())
                throw new IllegalStateException("Завершите текущий сеанс командой logout.");
            String login = Checks.login(rawLogin);
            Ledger loaded = store.load();
            Account account = loaded.find(login);
            if (register) {
                if (account != null) throw new IllegalArgumentException("Этот логин уже занят.");
                account = authentication.create(login, password);
                loaded = loaded.add(account);
                store.save(loaded);
            } else if (account == null || !authentication.verify(account, password)) {
                throw new IllegalArgumentException("Неверный логин или пароль.");
            }
            if (hasFutureEntries(account.wallet())) {
                throw new IllegalStateException(
                        "В кошельке есть операции из будущего. Вход отменён. Проверьте дату компьютера и часовой пояс базы.");
            }
            current = account;
            ledger = loaded;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    public void logout() throws IOException {
        if (!signedIn()) return;
        try {
            store.save(ledger);
        } finally {
            current = null;
            ledger = null;
        }
    }

    public void record(Kind kind, String category, BigDecimal amount, LocalDate day)
            throws IOException {
        if (day == null || day.isAfter(today())) {
            throw new IllegalArgumentException("Дата операции не может быть позже сегодняшней.");
        }
        update(w -> w.record(kind, category, amount, day));
    }

    public void addCategory(Kind kind, String name) throws IOException {
        update(w -> w.addCategory(kind, name));
    }

    public void rename(Kind kind, String name, String target) throws IOException {
        update(w -> w.rename(kind, name, target));
    }

    public void delete(Kind kind, String name) throws IOException {
        update(w -> w.delete(kind, name));
    }

    public void setBudget(String name, BigDecimal limit) throws IOException {
        update(w -> w.setBudget(name, limit));
    }

    public void removeBudget(String name) throws IOException {
        update(w -> w.removeBudget(name));
    }

    private void update(UnaryOperator<Wallet> command) throws IOException {
        Account owner = active();
        Wallet changed = command.apply(owner.wallet());
        commit(ledger.replace(owner, changed));
    }

    private void commit(Ledger updated) throws IOException {
        String login = active().login();
        store.save(updated);
        ledger = updated;
        current = ledger.find(login);
    }

    public void transfer(String recipient, BigDecimal amount) throws IOException {
        Account owner = active();
        commit(ledger.transfer(owner, recipient, amount, today()));
    }

    public String exportReport(String file) throws IOException {
        Account owner = active();
        return reports.write(file, owner.login(), owner.wallet(), owner.reportKey());
    }

    /** Замена состояния кошелька сохраняет историю переводов обоих участников. */
    public void importReport(String file) throws IOException {
        Account owner = active();
        Wallet restored = reports.read(file, owner.login(), owner.reportKey());
        if (!transfers(owner.wallet()).equals(transfers(restored))) {
            throw new IllegalArgumentException(
                    "Снимок содержит другую историю переводов. Восстановление отменено.");
        }
        if (hasFutureEntries(restored)) {
            throw new IllegalArgumentException("Снимок содержит операции из будущего.");
        }
        update(ignored -> restored);
    }

    private boolean hasFutureEntries(Wallet wallet) {
        LocalDate currentDate = today();
        return wallet.entries().stream()
                .anyMatch(e -> LocalDate.parse(e.date()).isAfter(currentDate));
    }

    private static List<Entry> transfers(Wallet wallet) {
        return wallet.entries().stream().filter(e -> e.transferId() != null).toList();
    }
}
