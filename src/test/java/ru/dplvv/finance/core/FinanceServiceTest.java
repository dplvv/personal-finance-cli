package ru.dplvv.finance.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.dplvv.finance.infra.JsonReportStore;
import ru.dplvv.finance.infra.Passwords;

class FinanceServiceTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);
    private static final Passwords AUTH = new Passwords();
    private static final Account ANNA = AUTH.create("anna", password());
    private static final Account BORIS = AUTH.create("boris", password());

    private static final class TestStore implements LedgerStore {
        private Ledger ledger = new Ledger(1, List.of(ANNA, BORIS));
        private int writes;
        private boolean fail;

        @Override
        public Ledger load() {
            return ledger;
        }

        @Override
        public void save(Ledger next) throws IOException {
            if (fail) throw new IOException("Сбой записи");
            writes++;
            ledger = next;
        }
    }

    private final TestStore store = new TestStore();
    @TempDir Path root;
    private FinanceService service;

    private static char[] password() {
        return "test-user-only!".toCharArray();
    }

    @BeforeEach
    void prepare() {
        service = new FinanceService(store, new JsonReportStore(root), AUTH, CLOCK);
    }

    private void deposit() throws IOException {
        service.login("Anna", password());
        service.record(Kind.INCOME, "Зарплата", Checks.amount("150.15"), service.today());
    }

    @Test
    void guestsCannotReadOrChangeOtherPeoplesData() {
        assertThrows(IllegalStateException.class, service::wallet);
        assertThrows(IllegalStateException.class, () -> service.setBudget("Кафе", BigDecimal.TEN));
        assertThrows(IllegalStateException.class, () -> service.transfer("anna", BigDecimal.ONE));
        assertThrows(IllegalStateException.class, () -> service.exportReport("backup"));
        assertThrows(IllegalStateException.class, () -> service.importReport("backup"));
        assertEquals(0, store.writes);
    }

    @Test
    void invalidCredentialsAndDuplicateLoginDoNotOpenSession() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.login("anna", "incorrect".toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> service.login("unknown", password()));
        assertThrows(IllegalArgumentException.class, () -> service.register("ANNA", password()));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.register("ivan", "123".toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> service.register("../root", password()));
        assertFalse(service.signedIn());
        assertEquals(0, store.writes);
    }

    static List<String> invalidLengths() {
        return List.of(
                "а".repeat(7),
                "🙂".repeat(4),
                "🙂".repeat(7),
                "а".repeat(6) + "🙂",
                "а".repeat(257),
                "🙂".repeat(257));
    }

    @ParameterizedTest
    @MethodSource("invalidLengths")
    void invalidCodePointCountRejectsRegistrationWithoutWriting(String value) {
        char[] input = value.toCharArray();
        assertThrows(IllegalArgumentException.class, () -> service.register("demo", input));
        assertArrayEquals(new char[input.length], input);
        assertFalse(service.signedIn());
        assertEquals(0, store.writes);
    }

    static List<String> validLengths() {
        return List.of(
                "🙂".repeat(8),
                "а".repeat(7) + "🙂",
                "а".repeat(256),
                "а".repeat(255) + "🙂",
                "🙂".repeat(256));
    }

    @ParameterizedTest
    @MethodSource("validLengths")
    void acceptsUnicodeBoundariesAndVerifiesAfterLogout(String value) throws IOException {
        service.register("demo", value.toCharArray());
        service.logout();
        service.login("demo", value.toCharArray());
        assertEquals("demo", service.login());
    }

    @Test
    void legacyUnicodePasswordStillRequiresAnExactMatch() {
        // Тестовая запись из версии, которая считала длину в единицах UTF-16.
        String hash =
                "pbkdf2-sha256$600000$mYHIjb2PNEzBbgxrFt25ug==$tpDjb4jny8oDvbffBcuAvdXgtuI4UedRp4xue+aCP/c=";
        Account demo = new Account("demo", hash, ANNA.reportKey(), Wallet.empty());
        assertTrue(AUTH.verify(demo, "🙂🙂🙂🙂".toCharArray()));
        assertFalse(AUTH.verify(demo, "🙂🙂🙂🙃".toCharArray()));
    }

    @Test
    void spacesInANonblankPasswordRemainSignificant() throws IOException {
        String original = " a\u00A0b\u2007c\u202F ";
        service.register("ivan", original.toCharArray());
        service.logout();
        assertThrows(
                IllegalArgumentException.class,
                () -> service.login("ivan", " a b c  ".toCharArray()));
        service.login("ivan", original.toCharArray());
        assertEquals("ivan", service.login());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                " ",
                "\t",
                "\u0085",
                "\u00A0",
                "\u2003",
                "\u2007",
                "\u202F",
                " \t\u00A0\u2007\u202F\u2003\u0085 "
            })
    void whitespaceOnlyPasswordNeverCreatesAnAccount(String whitespace) {
        char[] input = whitespace.repeat(8).toCharArray();
        var error =
                assertThrows(IllegalArgumentException.class, () -> service.register("ivan", input));
        assertTrue(error.getMessage().contains("только из пробелов"));
        assertArrayEquals(new char[input.length], input);
        assertFalse(service.signedIn());
        assertEquals(0, store.writes);
    }

    @Test
    void passwordBuffersAreWipedOnBothSuccessAndFailure() throws IOException {
        char[] wrong = "not-a-password".toCharArray();
        assertThrows(IllegalArgumentException.class, () -> service.login("anna", wrong));
        assertArrayEquals(new char[wrong.length], wrong);
        char[] correct = password();
        service.login("anna", correct);
        assertArrayEquals(new char[correct.length], correct);
        assertThrows(IllegalStateException.class, () -> service.login("boris", password()));
        assertEquals("anna", service.login());
    }

    @Test
    void invalidTransfersAndFutureOperationsLeaveWalletUnchanged() throws IOException {
        deposit();
        assertThrows(
                IllegalArgumentException.class, () -> service.transfer("anna", BigDecimal.ONE));
        assertThrows(
                IllegalArgumentException.class, () -> service.transfer("stranger", BigDecimal.ONE));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.transfer("boris", new BigDecimal("150.16")));
        assertThrows(
                IllegalArgumentException.class, () -> service.transfer("boris", BigDecimal.ZERO));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.transfer("boris", new BigDecimal("-1")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.record(
                                Kind.EXPENSE, "Еда", BigDecimal.TEN, service.today().plusDays(1)));
        assertEquals(1, store.writes);
        assertEquals(Checks.amount("150.15"), service.wallet().balance());
        assertEquals(Wallet.empty(), store.ledger.find("boris").wallet());
    }

    @Test
    void singleWriteCommitsBothSidesOfTransferWithMatchingIdAndDate() throws IOException {
        deposit();
        service.setBudget("Переводы", Checks.amount("125.00"));
        int writes = store.writes;
        service.transfer("BORIS", Checks.amount("150.15"));
        assertEquals(writes + 1, store.writes);
        Wallet sender = service.wallet();
        Wallet recipient = store.ledger.find("boris").wallet();
        assertEquals(new BigDecimal("0.00"), sender.balance());
        assertEquals(Checks.amount("150.15"), recipient.balance());
        Entry out = sender.entries().get(1);
        Entry in = recipient.entries().get(0);
        assertEquals(Kind.EXPENSE, out.kind());
        assertEquals(Kind.INCOME, in.kind());
        assertEquals("boris", out.counterparty());
        assertEquals("anna", in.counterparty());
        assertEquals(out.amount(), in.amount());
        assertEquals("2026-03-01", in.date());
        assertEquals(in.date(), out.date());
        assertEquals(out.transferId(), in.transferId());
        assertTrue(
                sender.report(Filter.ALL).alerts().stream()
                        .anyMatch(a -> a.condition() == Report.Condition.OVER_LIMIT));
    }

    @Test
    void writeFailureDoesNotPublishHalfATransferOrOtherEdits() throws IOException {
        deposit();
        Ledger before = store.ledger;
        store.fail = true;
        assertThrows(IOException.class, () -> service.transfer("boris", BigDecimal.ONE));
        assertThrows(IOException.class, () -> service.addCategory(Kind.EXPENSE, "Кафе"));
        assertEquals(before, store.ledger);
        assertEquals(before.find("anna").wallet(), service.wallet());
        assertEquals(Wallet.empty(), store.ledger.find("boris").wallet());
        store.fail = false;
        service.transfer("boris", BigDecimal.ONE);
        assertEquals(Checks.amount("149.15"), service.wallet().balance());
    }

    @Test
    void failedRegistrationNeverCreatesAnAuthenticatedSession() {
        store.fail = true;
        assertThrows(IOException.class, () -> service.register("igor", password()));
        assertFalse(service.signedIn());
        assertEquals(2, store.ledger.accounts().size());
    }

    @Test
    void closingSessionSavesAgainAndDoesNotLeaveAnotherWalletAccessible() throws IOException {
        deposit();
        int writes = store.writes;
        service.logout();
        assertEquals(writes + 1, store.writes);
        assertFalse(service.signedIn());
        assertThrows(IllegalStateException.class, service::wallet);
        service.login("boris", password());
        assertEquals(Wallet.empty(), service.wallet());
        store.fail = true;
        assertThrows(IOException.class, service::logout);
        assertFalse(service.signedIn());
    }

    @Test
    void ledgerRejectsUnpairedMismatchedOrDuplicatedTransfers() {
        String id = UUID.randomUUID().toString();
        Entry out =
                new Entry(Kind.EXPENSE, Entry.TRANSFERS, BigDecimal.TEN, "2026-01-30", "boris", id);
        Entry in =
                new Entry(Kind.INCOME, Entry.TRANSFERS, BigDecimal.ONE, "2026-01-30", "anna", id);
        Account sender = ANNA.withWallet(Wallet.empty().append(out));
        Account recipient = BORIS.withWallet(Wallet.empty().append(in));
        assertThrows(IllegalArgumentException.class, () -> new Ledger(1, List.of(sender)));
        assertThrows(
                IllegalArgumentException.class, () -> new Ledger(1, List.of(sender, recipient)));

        Entry matching =
                new Entry(Kind.INCOME, Entry.TRANSFERS, BigDecimal.TEN, "2026-01-30", "anna", id);
        Account duplicated = BORIS.withWallet(Wallet.empty().append(matching).append(matching));
        assertThrows(
                IllegalArgumentException.class, () -> new Ledger(1, List.of(sender, duplicated)));
    }

    @Test
    void reportBeforeTransferCannotReverseTransferAndRepeatedRestoreIsIdempotent()
            throws IOException {
        deposit();
        service.exportReport("до");
        service.transfer("boris", Checks.amount("20.15"));
        Wallet transferred = service.wallet();
        assertThrows(IllegalArgumentException.class, () -> service.importReport("до"));
        assertEquals(transferred, service.wallet());
        service.exportReport("после");
        service.record(Kind.EXPENSE, "Завтрак", BigDecimal.TEN, service.today());
        service.importReport("после");
        service.importReport("после");
        assertEquals(transferred, service.wallet());
        assertEquals(Checks.amount("130"), service.wallet().balance());
        assertEquals(Checks.amount("20.15"), store.ledger.find("boris").wallet().balance());
    }

    @Test
    void futureEntryBlocksOnlyItsOwnerAndDoesNotRewriteTheStore() throws IOException {
        Wallet future =
                Wallet.empty()
                        .record(Kind.INCOME, "Аванс", BigDecimal.TEN, service.today().plusDays(1));
        store.ledger = store.ledger.replace(ANNA, future);
        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> service.login("anna", password()));
        assertTrue(error.getMessage().contains("операции из будущего"));
        assertFalse(service.signedIn());
        assertEquals(0, store.writes);
        assertEquals(future, store.ledger.find("anna").wallet());
        service.login("boris", password());
        assertEquals(Wallet.empty(), service.wallet());
    }
}
