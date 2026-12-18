package ru.dplvv.finance.core;

import java.io.IOException;

/** Хранилище обязано записывать весь реестр одной неделимой операцией. */
public interface LedgerStore {
    Ledger load() throws IOException;

    void save(Ledger ledger) throws IOException;
}
