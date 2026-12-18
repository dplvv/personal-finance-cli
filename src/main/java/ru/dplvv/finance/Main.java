package ru.dplvv.finance;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;
import ru.dplvv.finance.cli.FinanceCli;
import ru.dplvv.finance.core.FinanceService;
import ru.dplvv.finance.infra.JsonLedgerStore;
import ru.dplvv.finance.infra.JsonReportStore;
import ru.dplvv.finance.infra.Passwords;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        Path directory = Path.of("data");
        Console console = System.console();
        BufferedReader input =
                new BufferedReader(
                        console == null
                                ? new InputStreamReader(System.in, StandardCharsets.UTF_8)
                                : console.reader());
        PrintWriter output =
                console == null
                        ? new PrintWriter(System.out, true, StandardCharsets.UTF_8)
                        : console.writer();
        try (JsonLedgerStore store = new JsonLedgerStore(directory)) {
            ZoneId zone = store.timeZone(ZoneId.systemDefault());
            if (!zone.equals(ZoneId.systemDefault())) {
                output.println(
                        "Часовой пояс базы "
                                + zone
                                + " отличается от системного. Даты считаются по времени базы.");
            }
            FinanceService service =
                    new FinanceService(
                            store,
                            new JsonReportStore(directory),
                            new Passwords(),
                            Clock.system(zone));
            new FinanceCli(service, input, output, console).run();
        } catch (IOException error) {
            System.err.println("Ошибка работы с файлами или консолью. " + error.getMessage());
            System.exit(1);
        }
    }
}
