package ru.dplvv.finance.cli;

import java.io.PrintWriter;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import ru.dplvv.finance.core.Category;
import ru.dplvv.finance.core.Entry;
import ru.dplvv.finance.core.Filter;
import ru.dplvv.finance.core.Kind;
import ru.dplvv.finance.core.Report;
import ru.dplvv.finance.core.Wallet;

final class Output {
    private static final String NO_DATA =
            "За выбранный период и по указанным категориям нет операций.";
    private final PrintWriter out;
    private final DecimalFormat money;

    Output(PrintWriter out) {
        this.out = out;
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
        symbols.setGroupingSeparator(' ');
        symbols.setDecimalSeparator(',');
        money = new DecimalFormat("#,##0.00", symbols);
    }

    private String amount(BigDecimal value) {
        return value == null ? "—" : money.format(value);
    }

    void balance(BigDecimal value) {
        out.println("Баланс " + amount(value) + " руб.");
    }

    void status(Wallet wallet) {
        Report report = wallet.report(Filter.ALL);
        balance(report.balance());
        for (Report.Alert alert : report.alerts()) {
            Report.Line line = alert.line();
            String category = line == null ? "" : "«" + line.name() + "» — ";
            String message =
                    switch (alert.condition()) {
                        case DEFICIT -> "Расходы превышают доходы.";
                        case ZERO_BALANCE -> "Баланс равен нулю.";
                        case NEAR_LIMIT -> "потрачено не менее 80% бюджета.";
                        case AT_LIMIT -> "бюджет исчерпан (100%).";
                        case OVER_LIMIT ->
                                "бюджет превышен на " + amount(line.remaining().abs()) + " руб.";
                    };
            out.println("! " + category + message);
        }
    }

    void categories(Wallet wallet) {
        if (wallet.categories().isEmpty()) {
            out.println("Категорий пока нет. Создайте первую командой category расход Еда.");
            return;
        }
        List<String[]> rows = new ArrayList<>();
        for (Category category : wallet.categories()) {
            rows.add(
                    new String[] {
                        category.kind().label(), category.name(), amount(category.budget())
                    });
        }
        table(2, rows, "Вид", "Категория", "Бюджет, руб.");
    }

    void report(Report report, Filter filter) {
        if (report.count() == 0) out.println(NO_DATA);
        if (!report.lines().isEmpty()) {
            List<String[]> rows = new ArrayList<>();
            for (Report.Line line : report.lines()) {
                rows.add(
                        new String[] {
                            line.kind().label(),
                            line.name(),
                            amount(line.total()),
                            amount(line.budget()),
                            amount(line.remaining())
                        });
            }
            out.println("Суммы указаны в рублях. Бюджет и остаток учитывают всю историю.");
            table(2, rows, "Вид", "Категория", "Сумма", "Бюджет", "Остаток");
        }
        out.println("Операций " + report.count());
        out.println("Всего доходов " + amount(report.income()) + " руб.");
        out.println("Всего расходов " + amount(report.expenses()) + " руб.");
        String label = filter.equals(Filter.ALL) ? "Баланс " : "Разница по выборке ";
        out.println(label + amount(report.balance()) + " руб.");
    }

    void history(List<Entry> history) {
        if (history.isEmpty()) {
            out.println(NO_DATA);
            return;
        }
        List<String[]> rows = new ArrayList<>();
        for (Entry entry : history) {
            String transfer =
                    entry.counterparty() == null
                            ? "—"
                            : (entry.kind() == Kind.INCOME ? "от " : "для ") + entry.counterparty();
            rows.add(
                    new String[] {
                        entry.date(),
                        entry.kind().label(),
                        entry.category(),
                        transfer,
                        amount(entry.amount())
                    });
        }
        table(4, rows, "Дата", "Вид", "Категория", "Перевод", "Сумма, руб.");
    }

    private void table(int firstNumeric, List<String[]> rows, String... headers) {
        StringBuilder template = new StringBuilder();
        List<String> rules = new ArrayList<>();
        for (int i = 0; i < headers.length; i++) {
            int width = headers[i].length();
            for (String[] row : rows) width = Math.max(width, row[i].length());
            if (i > 0) template.append(" | ");
            template.append(i < firstNumeric ? "%-" : "%").append(width).append("s");
            rules.add("-".repeat(width));
        }
        String format = template.append("%n").toString();
        out.printf(format, (Object[]) headers);
        out.println(String.join("-+-", rules));
        for (String[] row : rows) out.printf(format, (Object[]) row);
    }
}
