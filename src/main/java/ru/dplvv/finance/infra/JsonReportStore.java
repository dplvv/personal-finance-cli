package ru.dplvv.finance.infra;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import ru.dplvv.finance.core.Checks;
import ru.dplvv.finance.core.Filter;
import ru.dplvv.finance.core.Report;
import ru.dplvv.finance.core.ReportStore;
import ru.dplvv.finance.core.Wallet;

public final class JsonReportStore implements ReportStore {
    private static final int VERSION = 1;
    private static final Pattern FILE = Pattern.compile("[\\p{L}\\p{N}_-]{1,60}");
    private final Path root;

    private record Content(int version, String owner, Wallet wallet, Report totals) {}

    private record Document(Content content, String signature) {}

    public JsonReportStore(Path root) {
        this.root = root;
    }

    private Path resolve(String file, String owner) throws IOException {
        String name = file.endsWith(".json") ? file.substring(0, file.length() - 5) : file;
        if (!FILE.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "Имя отчёта должно содержать до 60 букв, цифр, дефисов или подчёркиваний. Пути запрещены.");
        }
        Path reports = JsonFiles.directory(JsonFiles.directory(root).resolve("reports"));
        return JsonFiles.directory(reports.resolve(Checks.login(owner))).resolve(name + ".json");
    }

    @Override
    public String write(String file, String owner, Wallet wallet, String key) throws IOException {
        Path path = resolve(file, owner);
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Такой отчёт уже существует. Выберите другое имя.");
        }
        Content content = new Content(VERSION, owner, wallet, wallet.report(Filter.ALL));
        String signature = Base64.getEncoder().encodeToString(sign(content, key));
        JsonFiles.write(path, new Document(content, signature));
        return path.toString();
    }

    @Override
    public Wallet read(String file, String owner, String key) throws IOException {
        Path path = resolve(file, owner);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Отчёт не найден.");
        Document document = JsonFiles.read(path, Document.class);
        Content content = document.content();
        if (content == null
                || content.version() != VERSION
                || !owner.equals(content.owner())
                || content.wallet() == null
                || !content.wallet().report(Filter.ALL).equals(content.totals())
                || document.signature() == null) {
            throw new IOException("Неверная версия, владелец или итоги отчёта.");
        }
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(document.signature());
        } catch (IllegalArgumentException error) {
            throw new IOException("Повреждена подпись отчёта.", error);
        }
        if (!MessageDigest.isEqual(sign(content, key), signature)) {
            throw new IOException(
                    "Подпись не совпадает. Разрешены только собственные неизменённые отчёты.");
        }
        return content.wallet();
    }

    private static byte[] sign(Content content, String key) throws IOException {
        byte[] secret = Base64.getDecoder().decode(key);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(JsonFiles.signatureBytes(content));
        } catch (GeneralSecurityException error) {
            throw new IOException("Не удалось вычислить подпись отчёта.", error);
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }
}
