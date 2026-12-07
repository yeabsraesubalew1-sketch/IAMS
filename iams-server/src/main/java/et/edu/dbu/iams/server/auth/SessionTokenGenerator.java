package et.edu.dbu.iams.server.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * Generates high-entropy 256-bit opaque tokens and computes SHA-256 digests
 * for persistent storage. Raw tokens are never stored server-side or logged.
 */
public final class SessionTokenGenerator {

    public static final int TOKEN_BYTE_LENGTH = 32;

    private final SecureRandom secureRandom;

    public SessionTokenGenerator() {
        this(new SecureRandom());
    }

    public SessionTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    public GeneratedToken generate() {
        byte[] rawBytes = new byte[TOKEN_BYTE_LENGTH];
        secureRandom.nextBytes(rawBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes);
        byte[] digest = sha256(rawToken);
        return new GeneratedToken(rawToken, digest);
    }

    public static byte[] sha256(String rawToken) {
        Objects.requireNonNull(rawToken, "rawToken must not be null");
        try {
            return MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable.", ex);
        }
    }

    public record GeneratedToken(String rawToken, byte[] sha256Digest) {
    }
}
