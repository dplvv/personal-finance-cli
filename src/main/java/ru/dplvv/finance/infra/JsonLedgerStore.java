package ru.dplvv.finance.infra;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.DateTimeException;
import java.time.ZoneId;
import ru.dplvv.finance.core.Ledger;
import ru.dplvv.finance.core.LedgerStore;

/**
 * Одна запущенная консоль на каталог. Блокируем отдельный файл, так как основной файл при записи
 * заменяется и блокировка его старого inode не защищала бы новый.
 */
public final class JsonLedgerStore implements LedgerStore, AutoCloseable {
    private final Path file;
    private final FileChannel channel;
    private final FileLock lock;

    public JsonLedgerStore(Path root) throws IOException {
        file = JsonFiles.directory(root).resolve("accounts.json");
        channel =
                FileChannel.open(
                        root.resolve(".lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS);
        try {
            lock = channel.tryLock();
            if (lock == null) throw busy();
        } catch (OverlappingFileLockException error) {
            channel.close();
            throw busy();
        } catch (IOException error) {
            channel.close();
            throw error;
        }
    }

    private static IOException busy() {
        return new IOException("Хранилище уже открыто. Закройте другую копию приложения.");
    }

    private void checkLock() throws IOException {
        if (!lock.isValid()) throw new IOException("Хранилище закрыто.");
    }

    /**
     * Используем один календарный день для всей базы, даже если пользователь сменил часовой пояс.
     */
    public ZoneId timeZone(ZoneId initial) throws IOException {
        checkLock();
        Path settings = file.resolveSibling("zone.json");
        if (Files.notExists(settings, LinkOption.NOFOLLOW_LINKS)) {
            JsonFiles.write(settings, initial.getId());
            return initial;
        }
        try {
            return ZoneId.of(JsonFiles.read(settings, String.class));
        } catch (IOException | DateTimeException error) {
            throw new IOException(
                    "Не удалось прочитать часовой пояс базы из "
                            + settings
                            + ". Восстановите файл с исходным идентификатором часового пояса.",
                    error);
        }
    }

    @Override
    public Ledger load() throws IOException {
        checkLock();
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return Ledger.empty();
        Ledger ledger = JsonFiles.read(file, Ledger.class);
        try {
            ledger.accounts().forEach(Passwords::validate);
        } catch (IllegalArgumentException error) {
            throw new IOException("В хранилище повреждены реквизиты учётной записи.", error);
        }
        return ledger;
    }

    @Override
    public void save(Ledger ledger) throws IOException {
        checkLock();
        ledger.accounts().forEach(Passwords::validate);
        JsonFiles.write(file, ledger);
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
