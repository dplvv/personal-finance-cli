package ru.dplvv.finance.infra;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import ru.dplvv.finance.core.Account;
import ru.dplvv.finance.core.Authentication;
import ru.dplvv.finance.core.Wallet;

public final class Passwords implements Authentication {
    private static final int ITERATIONS = 600_000;
    private static final int SALT_SIZE = 16;
    private static final int KEY_SIZE = 32;
    private static final String SCHEME = "pbkdf2-sha256$" + ITERATIONS + "$";
    private final SecureRandom random = new SecureRandom();

    @Override
    public Account create(String login, char[] password) {
        if (!validLength(codePoints(password)) || blank(password)) {
            throw new IllegalArgumentException(
                    "Пароль должен содержать от 8 до 256 кодовых точек Unicode и не может состоять только из пробелов.");
        }
        byte[] salt = randomBytes(SALT_SIZE);
        String hash = SCHEME + encode(salt) + "$" + encode(derive(password, salt));
        return new Account(login, hash, encode(randomBytes(KEY_SIZE)), Wallet.empty());
    }

    private static int codePoints(char[] password) {
        return Character.codePointCount(password, 0, password.length);
    }

    private static boolean validLength(int length) {
        return length >= 8 && length <= 256;
    }

    private static boolean blank(char[] password) {
        for (char c : password) {
            // Учитываем также неразрывные пробелы и символ перевода строки Unicode NEL.
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != '\u0085') {
                return false;
            }
        }
        return true;
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    static void validate(Account account) {
        String[] parts = account.passwordHash().split("\\$", -1);
        Base64.Decoder decoder = Base64.getDecoder();
        if (!account.passwordHash().startsWith(SCHEME)
                || parts.length != 4
                || decoder.decode(parts[2]).length != SALT_SIZE
                || decoder.decode(parts[3]).length != KEY_SIZE
                || decoder.decode(account.reportKey()).length != KEY_SIZE) {
            throw new IllegalArgumentException("Повреждены данные авторизации.");
        }
    }

    @Override
    public boolean verify(Account account, char[] password) {
        validate(account);
        // Раньше длину считали в единицах UTF-16. При входе сохраняем доступ к таким
        // кошелькам. В обоих случаях проверяем хеш исходного пароля целиком.
        if (!validLength(codePoints(password)) && !validLength(password.length)) return false;
        String[] parts = account.passwordHash().split("\\$");
        byte[] actual = derive(password, Base64.getDecoder().decode(parts[2]));
        try {
            return MessageDigest.isEqual(actual, Base64.getDecoder().decode(parts[3]));
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, KEY_SIZE * Byte.SIZE);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Нет поддержки PBKDF2 с SHA-256.", error);
        } finally {
            spec.clearPassword();
        }
    }
}
