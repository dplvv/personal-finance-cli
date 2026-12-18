package ru.dplvv.finance.infra;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

final class JsonFiles {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final JsonFactory FACTORY =
            JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(
                            StreamReadConstraints.builder()
                                    .maxNestingDepth(16)
                                    .maxStringLength(512)
                                    .maxNumberLength(32)
                                    .build())
                    .build();
    private static final ObjectMapper JSON =
            JsonMapper.builder(FACTORY)
                    .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .enable(
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .enable(SerializationFeature.INDENT_OUTPUT)
                    .build();

    private JsonFiles() {}

    static Path directory(Path directory) throws IOException {
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Ожидался каталог без символической ссылки.");
        }
        return directory;
    }

    static <T> T read(Path file, Class<T> target) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Ожидался обычный файл «" + file.getFileName() + "».");
        }
        try (InputStream stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(MAX_BYTES + 1);
            sizeCheck(data);
            T value = JSON.readValue(data, target);
            if (value == null) throw new IOException("Пустые данные.");
            return value;
        } catch (IOException | IllegalArgumentException error) {
            throw new IOException(
                    "Не удалось прочитать «"
                            + file.getFileName()
                            + "». Проверьте поля JSON, формат и размер файла (до 16 МиБ).",
                    error);
        }
    }

    /** Подпись не должна зависеть от системных переводов строк в форматированном файле. */
    static byte[] signatureBytes(Object value) throws IOException {
        return JSON.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsBytes(value);
    }

    private static void sizeCheck(byte[] data) throws IOException {
        if (data.length > MAX_BYTES) throw new IOException("Размер данных превышает 16 МиБ.");
    }

    static void write(Path file, Object value) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(value);
        sizeCheck(bytes);
        Path temporary = Files.createTempFile(file.getParent(), ".finance-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // При отсутствии атомарного переименования безопаснее отменить операцию.
            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
