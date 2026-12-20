package io.flowforge.security;

import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public final class PasswordService {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);

    public String hash(String password) {
        if (!validInput(password) || password.codePointCount(0, password.length()) < 15) {
            throw new IllegalArgumentException(
                    "Use at least 15 characters and at most 72 UTF-8 bytes. Blank or invalid text is not allowed.");
        }
        return encoder.encode(password);
    }

    public boolean matches(String candidate, String storedHash) {
        return validInput(candidate) && storedHash != null && !storedHash.isBlank()
                && encoder.matches(candidate, storedHash);
    }

    private static boolean validInput(String text) {
        return text != null && text.length() <= 72 && !text.isBlank()
                && text.indexOf(0) < 0 && StandardCharsets.UTF_8.newEncoder().canEncode(text)
                && text.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
