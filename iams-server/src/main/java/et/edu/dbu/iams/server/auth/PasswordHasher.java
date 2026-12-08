package et.edu.dbu.iams.server.auth;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/**
 * Argon2id password hasher and constant-time verifier using Bouncy Castle's lightweight API.
 * Never logs passwords or derived hashes and rejects oversized inputs before hashing.
 */
public final class PasswordHasher {

    public static final int DEFAULT_MEMORY_KIB = 19_456; // 19 MiB
    public static final int DEFAULT_ITERATIONS = 2;
    public static final int DEFAULT_PARALLELISM = 1;
    public static final int SALT_LENGTH_BYTES = 16;
    public static final int HASH_LENGTH_BYTES = 32;
    public static final int MAX_INPUT_LENGTH = PasswordPolicyValidator.MAX_PASSWORD_LENGTH;

    private static final Base64.Encoder B64_ENCODER = Base64.getEncoder().withoutPadding();
    private static final Base64.Decoder B64_DECODER = Base64.getDecoder();

    private final int memoryKiB;
    private final int iterations;
    private final int parallelism;
    private final SecureRandom secureRandom;
    private final String dummyHash;

    public PasswordHasher() {
        this(DEFAULT_MEMORY_KIB, DEFAULT_ITERATIONS, DEFAULT_PARALLELISM, new SecureRandom());
    }

    public PasswordHasher(int memoryKiB, int iterations, int parallelism, SecureRandom secureRandom) {
        if (memoryKiB < 1024 || iterations < 1 || parallelism < 1) {
            throw new IllegalArgumentException("Invalid Argon2id cost parameters");
        }
        this.memoryKiB = memoryKiB;
        this.iterations = iterations;
        this.parallelism = parallelism;
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
        char[] dummyChars = "dummy-timing-equalization-secret-01".toCharArray();
        try {
            this.dummyHash = hash(dummyChars);
        } finally {
            Arrays.fill(dummyChars, '\0');
        }
    }

    public String hash(char[] password) {
        Objects.requireNonNull(password, "password must not be null");
        if (password.length == 0 || password.length > MAX_INPUT_LENGTH) {
            throw new IllegalArgumentException("Password length out of permitted bounds.");
        }

        byte[] salt = new byte[SALT_LENGTH_BYTES];
        secureRandom.nextBytes(salt);
        byte[] derived = new byte[HASH_LENGTH_BYTES];
        byte[] passwordBytes = toUtf8Bytes(password);

        try {
            Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(memoryKiB)
                    .withIterations(iterations)
                    .withParallelism(parallelism)
                    .withSalt(salt)
                    .build();

            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(params);
            generator.generateBytes(passwordBytes, derived);

            return "$argon2id$v=19$m=" + memoryKiB
                    + ",t=" + iterations
                    + ",p=" + parallelism
                    + "$" + B64_ENCODER.encodeToString(salt)
                    + "$" + B64_ENCODER.encodeToString(derived);
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(derived, (byte) 0);
            Arrays.fill(salt, (byte) 0);
        }
    }

    public boolean verify(char[] password, String encodedHash) {
        if (password == null || password.length == 0 || password.length > MAX_INPUT_LENGTH || encodedHash == null) {
            return false;
        }
        ParsedHash parsed = parseEncodedHash(encodedHash);
        if (parsed == null) {
            return false;
        }

        byte[] passwordBytes = toUtf8Bytes(password);
        byte[] actual = new byte[parsed.hash().length];
        try {
            Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(parsed.memoryKiB())
                    .withIterations(parsed.iterations())
                    .withParallelism(parsed.parallelism())
                    .withSalt(parsed.salt())
                    .build();

            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(params);
            generator.generateBytes(passwordBytes, actual);
            return MessageDigest.isEqual(parsed.hash(), actual);
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(actual, (byte) 0);
            Arrays.fill(parsed.salt(), (byte) 0);
            Arrays.fill(parsed.hash(), (byte) 0);
        }
    }

    public boolean verifyDummy(char[] password) {
        verify(password, dummyHash);
        return false;
    }

    public boolean needsRehash(String encodedHash) {
        ParsedHash parsed = parseEncodedHash(encodedHash);
        if (parsed == null) {
            return true;
        }
        return parsed.memoryKiB() < memoryKiB
                || parsed.iterations() < iterations
                || parsed.parallelism() < parallelism;
    }

    private static ParsedHash parseEncodedHash(String encoded) {
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 6 || !parts[0].isEmpty() || !"argon2id".equals(parts[1]) || !"v=19".equals(parts[2])) {
            return null;
        }
        int m = -1;
        int t = -1;
        int p = -1;
        for (String param : parts[3].split(",")) {
            if (param.startsWith("m=")) {
                m = parseBoundedInt(param.substring(2), 1024, 262_144);
            } else if (param.startsWith("t=")) {
                t = parseBoundedInt(param.substring(2), 1, 32);
            } else if (param.startsWith("p=")) {
                p = parseBoundedInt(param.substring(2), 1, 16);
            } else {
                return null;
            }
        }
        if (m < 0 || t < 0 || p < 0) {
            return null;
        }
        try {
            byte[] salt = B64_DECODER.decode(parts[4]);
            byte[] hash = B64_DECODER.decode(parts[5]);
            if (salt.length < 8 || hash.length < 16) {
                return null;
            }
            return new ParsedHash(m, t, p, salt, hash);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int parseBoundedInt(String raw, int min, int max) {
        try {
            int val = Integer.parseInt(raw);
            return (val >= min && val <= max) ? val : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static byte[] toUtf8Bytes(char[] chars) {
        ByteBuffer buf = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars));
        byte[] bytes = new byte[buf.remaining()];
        buf.get(bytes);
        if (buf.hasArray()) {
            Arrays.fill(buf.array(), (byte) 0);
        }
        return bytes;
    }

    private record ParsedHash(int memoryKiB, int iterations, int parallelism, byte[] salt, byte[] hash) {
    }
}
