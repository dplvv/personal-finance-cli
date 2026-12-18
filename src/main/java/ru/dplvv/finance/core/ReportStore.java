package ru.dplvv.finance.core;

import java.io.IOException;

/** Формат, подпись и место хранения отчётов изолированы от бизнес-логики. */
public interface ReportStore {
    String write(String file, String owner, Wallet wallet, String key) throws IOException;

    Wallet read(String file, String owner, String key) throws IOException;
}
