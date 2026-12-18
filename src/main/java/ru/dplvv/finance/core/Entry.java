package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.util.UUID;

/** У обеих записей одного перевода общий UUID. У обычных операций обе ссылки отсутствуют. */
public record Entry(
        Kind kind,
        String category,
        BigDecimal amount,
        String date,
        String counterparty,
        String transferId) {
    public static final String TRANSFERS = "Переводы";

    public Entry {
        Checks.required(kind, "Вид операции");
        category = Checks.name(category);
        amount = Checks.amount(amount);
        Checks.date(date);
        if (transferId != null) {
            counterparty = Checks.login(counterparty);
            if (!TRANSFERS.equals(category)
                    || !UUID.fromString(transferId).toString().equals(transferId)) {
                throw new IllegalArgumentException("Неверная запись перевода.");
            }
        } else if (counterparty != null || TRANSFERS.equalsIgnoreCase(category)) {
            throw new IllegalArgumentException("Для переводов используйте команду transfer.");
        }
    }

    Entry renamed(String newName) {
        return new Entry(kind, newName, amount, date, counterparty, transferId);
    }
}
