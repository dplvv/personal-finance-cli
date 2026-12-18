package ru.dplvv.finance.core;

public interface Authentication {
    Account create(String login, char[] password);

    boolean verify(Account account, char[] password);
}
