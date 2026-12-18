package ru.dplvv.finance.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.dplvv.finance.core.Account;
import ru.dplvv.finance.core.Checks;
import ru.dplvv.finance.core.FinanceService;
import ru.dplvv.finance.core.Kind;
import ru.dplvv.finance.core.Ledger;
import ru.dplvv.finance.core.Wallet;

class StorageTest {
    private static final String FAKE_PASSWORD = "temporary-demo-password";
    private static final Passwords AUTH = new Passwords();
    private static final Account OWNER = AUTH.create("user1", FAKE_PASSWORD.toCharArray());
    private static final Account OTHER = AUTH.create("user2", FAKE_PASSWORD.toCharArray());
    private static final Wallet WALLET =
            Wallet.empty()
                    .record(Kind.INCOME, "Премия", Checks.amount("20.40"), LocalDate.of(2025, 1, 2))
                    .setBudget("Кафе", BigDecimal.TEN);
    private static final Ledger DATABASE = new Ledger(1, List.of(OWNER, OTHER));

    @TempDir Path directory;

    private FinanceService session(JsonLedgerStore store) {
        return new FinanceService(store, new JsonReportStore(directory), AUTH, Clock.systemUTC());
    }

    private Path export(JsonReportStore reports) throws IOException {
        return Path.of(reports.write("январь", OWNER.login(), WALLET, OWNER.reportKey()));
    }

    @Test
    void samePasswordGetsDifferentSaltsAndIndependentReportKeys() throws IOException {
        assertNotEquals(OWNER.passwordHash(), OTHER.passwordHash());
        assertNotEquals(OWNER.reportKey(), OTHER.reportKey());
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            store.save(DATABASE);
            String data = Files.readString(directory.resolve("accounts.json"));
            assertFalse(data.contains(FAKE_PASSWORD));
            assertTrue(data.contains("pbkdf2-sha256$600000$"));
            assertEquals(DATABASE, store.load());
        }
    }

    @Test
    void restartLoadsBothSidesOfTransferWithNoCrossAccountData() throws IOException {
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            store.save(DATABASE);
            FinanceService service = session(store);
            service.login("user1", FAKE_PASSWORD.toCharArray());
            service.record(Kind.INCOME, "Личная зарплата", Checks.amount("57.75"), service.today());
            service.setBudget("Мой бюджет", BigDecimal.TEN);
            service.transfer("user2", Checks.amount("7.25"));
            service.logout();
        }
        try (JsonLedgerStore reopened = new JsonLedgerStore(directory)) {
            FinanceService service = session(reopened);
            service.login("user2", FAKE_PASSWORD.toCharArray());
            assertEquals(Checks.amount("7.25"), service.wallet().balance());
            assertEquals(1, service.wallet().categories().size());
            assertEquals("user1", service.wallet().entries().get(0).counterparty());
            service.logout();
            service.login("user1", FAKE_PASSWORD.toCharArray());
            assertEquals(Checks.amount("50.50"), service.wallet().balance());
            assertEquals(3, service.wallet().categories().size());
            assertEquals("user2", service.wallet().entries().get(1).counterparty());
        }
    }

    @Test
    void databaseKeepsFirstZoneWhenMachineCrossesTheDateLine() throws IOException {
        Instant instant = Instant.parse("2026-03-01T10:00:00Z");
        ZoneId first = ZoneId.of("Pacific/Kiritimati");
        ZoneId second = ZoneId.of("Pacific/Honolulu");
        assertNotEquals(LocalDate.ofInstant(instant, first), LocalDate.ofInstant(instant, second));

        JsonReportStore reports = new JsonReportStore(directory);
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            store.save(DATABASE);
            Clock clock = Clock.fixed(instant, store.timeZone(first));
            FinanceService service = new FinanceService(store, reports, AUTH, clock);
            service.login("user1", FAKE_PASSWORD.toCharArray());
            assertEquals(LocalDate.of(2026, 3, 2), service.today());
            service.record(Kind.INCOME, "Премия", BigDecimal.TEN, service.today());
            service.exportReport("маршрут");
            service.logout();
        }
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            Clock clock = Clock.fixed(instant, store.timeZone(second));
            assertEquals(first, clock.getZone());
            FinanceService service = new FinanceService(store, reports, AUTH, clock);
            service.login("user1", FAKE_PASSWORD.toCharArray());
            assertEquals(LocalDate.of(2026, 3, 2), service.today());
            service.importReport("маршрут");
            assertEquals(Checks.amount("10"), service.wallet().balance());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{}", "\"Unknown/City\"", "\"UTC\" \"UTC\""})
    void corruptedZoneNeverFallsBackToCurrentZone(String invalid) throws IOException {
        Path zoneFile = Files.writeString(directory.resolve("zone.json"), invalid);
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            IOException error =
                    assertThrows(IOException.class, () -> store.timeZone(ZoneId.of("UTC")));
            assertTrue(error.getMessage().contains("часовой пояс"));
            assertTrue(error.getMessage().contains("zone.json"));
            assertEquals(invalid, Files.readString(zoneFile));
        }
    }

    @Test
    void anotherInstanceCannotOverwriteAnActiveSession() throws IOException {
        try (JsonLedgerStore first = new JsonLedgerStore(directory)) {
            assertThrows(IOException.class, () -> new JsonLedgerStore(directory));
            first.save(DATABASE);
        }
        try (JsonLedgerStore second = new JsonLedgerStore(directory)) {
            assertEquals(DATABASE, second.load());
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "null",
                "{",
                "{}",
                "{\"version\":2,\"accounts\":[]}",
                "{\"version\":1,\"version\":1,\"accounts\":[]}",
                "{\"version\":1,\"accounts\":[]} {}",
                "{\"version\":1,\"accounts\":[],\"unknown\":true}",
                "{\"version\":1,\"accounts\":[null]}"
            })
    void damagedDatabaseIsNeverSilentlyResetOnRegistration(String malformed) throws IOException {
        Path file = Files.writeString(directory.resolve("accounts.json"), malformed);
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            FinanceService service = session(store);
            assertThrows(
                    IOException.class,
                    () -> service.register("user3", FAKE_PASSWORD.toCharArray()));
            assertFalse(service.signedIn());
            assertEquals(malformed, Files.readString(file));
        }
    }

    @Test
    void personalReportIsIsolatedAndDoesNotIncludeAuthenticationData() throws IOException {
        JsonReportStore reports = new JsonReportStore(directory);
        Path file = export(reports);
        String json = Files.readString(file);
        for (String secret :
                Set.of(
                        OWNER.passwordHash(),
                        OWNER.reportKey(),
                        FAKE_PASSWORD,
                        OTHER.login(),
                        "passwordHash",
                        "reportKey")) {
            assertFalse(json.contains(secret));
        }
        assertTrue(json.contains("totals"));
        assertTrue(json.contains("Премия"));
        assertEquals(WALLET, reports.read("январь.json", OWNER.login(), OWNER.reportKey()));
        assertThrows(IOException.class, () -> export(reports));
        assertThrows(
                IOException.class, () -> reports.read("январь", OTHER.login(), OTHER.reportKey()));
        Path otherDirectory =
                Files.createDirectories(directory.resolve("reports").resolve(OTHER.login()));
        Files.copy(file, otherDirectory.resolve(file.getFileName()));
        assertThrows(
                IOException.class, () -> reports.read("январь", OTHER.login(), OTHER.reportKey()));
    }

    @Test
    void signatureInputHasNoPlatformLineSeparatorsAndReportAcceptsLfAndCrlf() throws IOException {
        String signed = new String(JsonFiles.signatureBytes(WALLET), StandardCharsets.UTF_8);
        assertFalse(signed.contains("\n"));
        assertFalse(signed.contains("\r"));
        JsonReportStore reports = new JsonReportStore(directory);
        Path file = export(reports);
        String lf = Files.readString(file).replace("\r\n", "\n");
        for (String text : List.of(lf, lf.replace("\n", "\r\n"))) {
            Files.writeString(file, text);
            assertEquals(WALLET, reports.read("январь", OWNER.login(), OWNER.reportKey()));
        }
    }

    @Test
    void changingOnlyOperationDateStillBreaksTheSignature() throws IOException {
        JsonReportStore reports = new JsonReportStore(directory);
        Path file = export(reports);
        String modified = Files.readString(file).replace("2025-01-02", "2025-01-03");
        Files.writeString(file, modified);
        IOException error =
                assertThrows(
                        IOException.class,
                        () -> reports.read("январь", OWNER.login(), OWNER.reportKey()));
        assertTrue(error.getMessage().contains("Подпись"));
    }

    @Test
    void validationRejectsMalformedReportBeforeRestoringAnything() throws IOException {
        JsonReportStore reports = new JsonReportStore(directory);
        Path file = export(reports);
        String original = Files.readString(file);
        for (String value :
                List.of(
                        original.replace("2025-01-02", "2025-02-31"),
                        original.replace("20.40", "-1.0"),
                        original.replace("20.40", "0.001"),
                        original.replace("20.40", "1e10000000"),
                        original + " true")) {
            Files.writeString(file, value);
            assertThrows(
                    IOException.class,
                    () -> reports.read("январь", OWNER.login(), OWNER.reportKey()));
        }
    }

    @Test
    void pathTraversalAndExistingFileReplacementAreRejected() throws IOException {
        JsonReportStore reports = new JsonReportStore(directory);
        for (String name :
                List.of(
                        "../accounts",
                        "/tmp/file.json",
                        "x/y",
                        ".",
                        "report.zip",
                        "",
                        "a".repeat(61))) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> reports.write(name, OWNER.login(), WALLET, OWNER.reportKey()));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> reports.read(name, OWNER.login(), OWNER.reportKey()));
        }
        Path path = export(reports);
        String content = Files.readString(path);
        assertThrows(
                IOException.class,
                () ->
                        reports.write(
                                "январь.json", OWNER.login(), Wallet.empty(), OWNER.reportKey()));
        assertEquals(content, Files.readString(path));
    }
}
