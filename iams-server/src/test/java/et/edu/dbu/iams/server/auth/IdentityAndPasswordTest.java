package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdentityAndPasswordTest {

    @Test
    void normalizesIdentitiesAndEnforcesSyntaxBounds() {
        var user = IdentityNormalizer.normalizeUsername("  Alice.Abebe  ");
        assertEquals("Alice.Abebe", user.displayValue());
        assertEquals("alice.abebe", user.canonicalValue());

        var email = IdentityNormalizer.normalizeEmail("  Alice.Abebe@DBU.EDU.ET  ");
        assertEquals("Alice.Abebe@DBU.EDU.ET", email.displayValue());
        assertEquals("alice.abebe@dbu.edu.et", email.canonicalValue());

        var personId = IdentityNormalizer.normalizePersonId("  dbu-emp-042  ");
        assertEquals("dbu-emp-042", personId.displayValue());
        assertEquals("DBU-EMP-042", personId.canonicalValue());

        assertThrows(ApiException.class, () -> IdentityNormalizer.normalizeUsername("ab"));
        assertThrows(ApiException.class, () -> IdentityNormalizer.normalizeUsername("has space"));
        assertThrows(ApiException.class, () -> IdentityNormalizer.normalizeUsername("bad\u0007ctrl"));
        assertThrows(ApiException.class, () -> IdentityNormalizer.normalizeEmail("not-an-email"));
        assertThrows(ApiException.class, () -> IdentityNormalizer.normalizePersonId("   "));
    }

    @Test
    void passwordPolicyValidatesLengthBoundsAndIdentityEqualityWithoutSymbolRules() {
        PasswordPolicyValidator defaultPolicy = new PasswordPolicyValidator(12);
        // Plain lowercase phrase >= 12 chars without symbols must be accepted (no arbitrary symbol rules)
        defaultPolicy.validateNewPassword("correct horse battery staple", "password", "abebe", "abebe@dbu.edu.et", "EMP-1");

        ApiException shortEx = assertThrows(ApiException.class, () ->
                defaultPolicy.validateNewPassword("shortpass11", "password", "abebe", "abebe@dbu.edu.et", "EMP-1"));
        assertEquals(400, shortEx.getHttpStatus());
        assertEquals(ApiErrorCodes.VALIDATION_ERROR, shortEx.getErrorCode());

        String over128 = "a".repeat(129);
        assertThrows(ApiException.class, () ->
                defaultPolicy.validateNewPassword(over128, "password", "abebe", "abebe@dbu.edu.et", "EMP-1"));

        // Reject passwords equal to canonical username/email/personId
        assertThrows(ApiException.class, () ->
                defaultPolicy.validateNewPassword("ABebe_long_User", "password", "abebe_long_user", "a@dbu.edu.et", "EMP-1"));
        assertThrows(ApiException.class, () ->
                defaultPolicy.validateNewPassword("A@DBU.EDU.ET", "password", "user123", "a@dbu.edu.et", "EMP-1"));
        assertThrows(ApiException.class, () ->
                defaultPolicy.validateNewPassword("dbu-emp-0001", "password", "user123", "a@dbu.edu.et", "DBU-EMP-0001"));

        ServerConfig customCfg = ServerConfig.fromSources(
                Map.of("IAMS_PASSWORD_MIN_LENGTH", "16"),
                new Properties(),
                new Properties()
        );
        assertEquals(16, customCfg.passwordMinLength());
        PasswordPolicyValidator customPolicy = new PasswordPolicyValidator(customCfg.passwordMinLength());
        assertThrows(ApiException.class, () ->
                customPolicy.validateNewPassword("fourteen_chars", "password", "u1", "u1@dbu.edu.et", "EMP-2"));
    }

    @Test
    void argon2idUsesUniqueRandomSaltsAndVerifiesConstantTimeAndFailsClosed() {
        PasswordHasher hasher = new PasswordHasher();
        char[] pw = "secure-dbu-passphrase-2026".toCharArray();

        String hash1 = hasher.hash(pw);
        String hash2 = hasher.hash(pw);
        assertNotEquals(hash1, hash2);
        assertTrue(hash1.startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
        assertTrue(hasher.verify(pw, hash1));
        assertTrue(hasher.verify(pw, hash2));
        assertFalse(hasher.verify("wrong-passphrase-2026".toCharArray(), hash1));
        assertFalse(hasher.verifyDummy(pw));

        // Malformed or unsupported hashes fail closed
        assertFalse(hasher.verify(pw, "$bcrypt$invalid"));
        assertFalse(hasher.verify(pw, "$argon2id$v=19$m=999,t=2,p=1$c2FsdA$aGFzaA"));
        assertFalse(hasher.verify(null, hash1));

        // Caller-owned password char[] arrays must not be cleared or altered unexpectedly
        char[] callerOwned = "caller-owned-secret-2026".toCharArray();
        char[] expectedCopy = Arrays.copyOf(callerOwned, callerOwned.length);
        String callerHash = hasher.hash(callerOwned);
        assertArrayEquals(expectedCopy, callerOwned);
        assertTrue(hasher.verify(callerOwned, callerHash));
        assertArrayEquals(expectedCopy, callerOwned);

        // Oversized input rejected before hashing
        char[] oversized = new char[129];
        Arrays.fill(oversized, 'x');
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(oversized));
        assertFalse(hasher.verify(oversized, hash1));
    }

    @Test
    void loginThrottleAppliesFiveFailureCooldownForSixtySecondsAndResets() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-07T10:00:00Z"));
        LoginThrottle throttle = new LoginThrottle(5, Duration.ofSeconds(60), clock);

        assertFalse(throttle.isThrottled("abebe", "127.0.0.1"));
        for (int i = 1; i <= 4; i++) {
            assertFalse(throttle.recordFailure("abebe", "127.0.0.1"));
            assertFalse(throttle.isThrottled("abebe", "127.0.0.1"));
        }
        assertTrue(throttle.recordFailure("abebe", "127.0.0.1"));
        assertTrue(throttle.isThrottled("abebe", "127.0.0.1"));
        assertFalse(throttle.isThrottled("abebe", "10.0.0.5"));

        clock.advanceSeconds(59);
        assertTrue(throttle.isThrottled("abebe", "127.0.0.1"));

        clock.advanceSeconds(1);
        assertFalse(throttle.isThrottled("abebe", "127.0.0.1"));

        throttle.recordFailure("abebe", "127.0.0.1");
        throttle.reset("abebe", "127.0.0.1");
        assertFalse(throttle.isThrottled("abebe", "127.0.0.1"));
    }

    @Test
    void sessionTokenDigestAndDynamicCookiePathWorkAcrossDeployments() {
        SessionTokenGenerator generator = new SessionTokenGenerator();
        var t1 = generator.generate();
        var t2 = generator.generate();
        assertNotEquals(t1.rawToken(), t2.rawToken());
        assertEquals(32, t1.sha256Digest().length);
        assertArrayEquals(SessionTokenGenerator.sha256(t1.rawToken()), t1.sha256Digest());

        ServerConfig cfg = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        var rootCtxReq = ServletTestHarness.stubRequest(
                "", "POST", "/api/v1/auth/login", null, true, "10.0.0.1", "iams.dbu.edu.et", Map.of(), null);
        var rootRes = ServletTestHarness.stubResponse();
        SessionCookieWriter.writeSessionCookie(rootCtxReq, rootRes.response(), t1.rawToken(), cfg);
        String rootHeader = rootRes.header("Set-Cookie");
        assertTrue(rootHeader.contains("IAMS_SESSION=" + t1.rawToken()));
        assertTrue(rootHeader.contains("Path=/api/v1;"));
        assertTrue(rootHeader.contains("HttpOnly"));
        assertTrue(rootHeader.contains("SameSite=Strict"));
        assertTrue(rootHeader.contains("Secure"));
        assertFalse(rootHeader.contains("Max-Age"));
        assertFalse(rootHeader.contains("Domain="));

        HttpServletRequest customCtxReq = ServletTestHarness.stubRequest(
                "/custom-iams", "POST", "/custom-iams/api/v1/auth/login", null, false, "127.0.0.1", "localhost", Map.of(), null);
        var customRes = ServletTestHarness.stubResponse();
        SessionCookieWriter.writeSessionCookie(customCtxReq, customRes.response(), t1.rawToken(), cfg);
        String customHeader = customRes.header("Set-Cookie");
        assertTrue(customHeader.contains("Path=/custom-iams/api/v1;"));
        assertFalse(customHeader.contains("Secure"));

        SessionCookieWriter.clearSessionCookie(customCtxReq, customRes.response(), cfg);
        assertTrue(customRes.headers("Set-Cookie").get(1).contains("Max-Age=0"));

        // Spoofed X-Forwarded-Proto from untrusted peer must NOT mark cookie Secure even with trustProxy=true
        ServerConfig proxyCfg = ServerConfig.fromSources(
                Map.of("IAMS_TRUST_PROXY", "true", "IAMS_TRUSTED_PROXIES", "10.0.0.10"),
                new Properties(),
                new Properties()
        );
        HttpServletRequest untrustedReq = ServletTestHarness.stubRequest(
                "", "POST", "/api/v1/auth/login", null, false, "127.0.0.1", "localhost",
                Map.of("X-Forwarded-Proto", "https"), null);
        var untrustedRes = ServletTestHarness.stubResponse();
        SessionCookieWriter.writeSessionCookie(untrustedReq, untrustedRes.response(), t1.rawToken(), proxyCfg);
        assertFalse(untrustedRes.header("Set-Cookie").contains("Secure"));

        HttpServletRequest trustedReq = ServletTestHarness.stubRequest(
                "", "POST", "/api/v1/auth/login", null, false, "10.0.0.10", "iams.dbu.edu.et",
                Map.of("X-Forwarded-Proto", "https"), null);
        var trustedRes = ServletTestHarness.stubResponse();
        SessionCookieWriter.writeSessionCookie(trustedReq, trustedRes.response(), t1.rawToken(), proxyCfg);
        assertTrue(trustedRes.header("Set-Cookie").contains("Secure"));
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
