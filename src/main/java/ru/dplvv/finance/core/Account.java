package ru.dplvv.finance.core;

/** Только для хранилища и сервиса. В отчёт передаётся кошелёк без полей авторизации. */
public record Account(String login, String passwordHash, String reportKey, Wallet wallet) {
    public Account {
        login = Checks.login(login);
        if (passwordHash == null
                || passwordHash.isBlank()
                || reportKey == null
                || reportKey.isBlank()) {
            throw new IllegalArgumentException("Отсутствуют реквизиты учётной записи.");
        }
        Checks.required(wallet, "Кошелёк");
    }

    Account withWallet(Wallet replacement) {
        return new Account(login, passwordHash, reportKey, replacement);
    }

    @Override
    public String toString() {
        return "Account[" + login + "]";
    }
}
