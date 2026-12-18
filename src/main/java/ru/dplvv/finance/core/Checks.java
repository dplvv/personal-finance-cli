package ru.dplvv.finance.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Общие правила для команд, импорта отчётов и загрузки хранилища. */
public final class Checks {
    private static final Pattern NAME =
            Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} .,_+&%()/-]{0,59}");
    private static final Pattern LOGIN = Pattern.compile("[a-zа-яё0-9][a-zа-яё0-9_-]{2,31}");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]{1,15}([.,][0-9]{1,2})?");

    private Checks() {}

    public static String login(String login) {
        String result = login == null ? "" : login.strip().toLowerCase(Locale.ROOT);
        if (!LOGIN.matcher(result).matches()) {
            throw new IllegalArgumentException(
                    "Логин должен содержать 3–32 буквы русского или латинского алфавита, цифры, дефис или подчёркивание. Начните с буквы или цифры.");
        }
        return result;
    }

    public static String name(String name) {
        String result = name == null ? "" : name.strip().replaceAll(" +", " ");
        if (!NAME.matcher(result).matches()) {
            throw new IllegalArgumentException(
                    "Название категории должно начинаться с буквы или цифры и содержать до 60 символов. Разрешены пробелы и знаки . , _ + & % ( ) / -");
        }
        return result;
    }

    public static BigDecimal amount(String text) {
        if (text == null || !DECIMAL.matcher(text).matches()) {
            throw new IllegalArgumentException(
                    "Введите сумму цифрами, например 1250,50. Допустимо до 15 цифр до запятой и до двух после неё.");
        }
        return amount(new BigDecimal(text.replace(',', '.')));
    }

    public static BigDecimal amount(BigDecimal amount) {
        if (amount == null
                || amount.signum() <= 0
                || amount.scale() < 0
                || amount.scale() > 2
                || amount.precision() - amount.scale() > 15) {
            throw new IllegalArgumentException(
                    "Сумма должна быть положительной, до 15 цифр в целой части и до двух в дробной.");
        }
        return amount.setScale(2);
    }

    public static LocalDate date(String date) {
        if (date != null && date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            try {
                LocalDate parsed = LocalDate.parse(date);
                if (parsed.getYear() > 0) return parsed;
            } catch (DateTimeParseException ignored) {
                // Возвращаем одинаковую подсказку и для неверного формата, и для несуществующей
                // даты.
            }
        }
        throw new IllegalArgumentException("Нужна существующая дата в формате ГГГГ-ММ-ДД.");
    }

    static <T> T required(T value, String field) {
        if (value == null) throw new IllegalArgumentException("Отсутствует поле «" + field + "».");
        return value;
    }
}
