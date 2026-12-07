package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Coordinates login (by username or email), login throttling, logout, and self-service
 * password change with atomic session invalidation and audit logging.
 */
public class AuthenticationService {

    private static final String GENERIC_LOGIN_FAILURE = "Invalid credentials.";

    private final TransactionManager transactionManager;
    private final UserAccountRepository accountRepository;
    private final UserCredentialRepository credentialRepository;
    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final PasswordHasher passwordHasher;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final LoginThrottle loginThrottle;
    private final AuditWriter auditWriter;
    private final AuthorizationDenialRecorder denialRecorder;
    private final Clock clock;

    public AuthenticationService(
            TransactionManager transactionManager,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            SessionRepository sessionRepository,
            SessionService sessionService,
            PasswordHasher passwordHasher,
            PasswordPolicyValidator passwordPolicyValidator,
            LoginThrottle loginThrottle,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.accountRepository = Objects.requireNonNull(accountRepository);
        this.credentialRepository = Objects.requireNonNull(credentialRepository);
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.sessionService = Objects.requireNonNull(sessionService);
        this.passwordHasher = Objects.requireNonNull(passwordHasher);
        this.passwordPolicyValidator = Objects.requireNonNull(passwordPolicyValidator);
        this.loginThrottle = Objects.requireNonNull(loginThrottle);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.denialRecorder = Objects.requireNonNull(denialRecorder);
        this.clock = Objects.requireNonNull(clock);
    }

    public LoginResult login(LoginRequest request, String remoteAddr, String requestId) {
        if (request == null) {
            throw ApiException.malformedJson("Login request payload is required.");
        }
        String canonicalId = IdentityNormalizer.canonicalizeLoginIdentifier(request.identifier());
        PasswordPolicyValidator.validateLoginPasswordBounds(request.password(), "password");

        if (loginThrottle.isThrottled(canonicalId, remoteAddr)) {
            denialRecorder.recordAnonymousDenial(
                    AuditCategory.AUTHENTICATION,
                    "LOGIN_THROTTLED",
                    "AUTH_LOGIN",
                    "THROTTLED",
                    Map.of("identifier", canonicalId),
                    "Repeated failed login cooldown active",
                    requestId
            );
            throw ApiException.unauthorized(GENERIC_LOGIN_FAILURE);
        }

        char[] rawPasswordChars = request.password().toCharArray();
        Instant now = clock.instant();

        try {
            LoginLookup lookup = transactionManager.executeInTransaction(connection -> {
                Optional<UserAccountRecord> account = accountRepository.findByCanonicalLoginIdentifier(connection, canonicalId);
                if (account.isEmpty()) {
                    return new LoginLookup(null, null);
                }
                Optional<String> hash = credentialRepository.findPasswordHash(connection, account.get().userId());
                return new LoginLookup(account.get(), hash.orElse(null));
            });

            if (lookup.account() == null || lookup.passwordHash() == null) {
                passwordHasher.verifyDummy(rawPasswordChars);
                handleFailedLogin(canonicalId, remoteAddr, null, requestId);
                throw ApiException.unauthorized(GENERIC_LOGIN_FAILURE);
            }

            UserAccountRecord account = lookup.account();
            boolean passwordMatches = passwordHasher.verify(rawPasswordChars, lookup.passwordHash());
            boolean active = account.accountStatus() == AccountStatus.ACTIVE;

            if (!passwordMatches || !active) {
                handleFailedLogin(canonicalId, remoteAddr, account.userId(), requestId);
                throw ApiException.unauthorized(GENERIC_LOGIN_FAILURE);
            }

            loginThrottle.reset(canonicalId, remoteAddr);
            boolean rehashNeeded = passwordHasher.needsRehash(lookup.passwordHash());
            String upgradedHash = rehashNeeded ? passwordHasher.hash(rawPasswordChars) : null;

            return transactionManager.executeInTransaction(connection -> {
                if (upgradedHash != null) {
                    credentialRepository.updatePasswordHash(connection, account.userId(), upgradedHash, now);
                }
                SessionService.CreatedSession created = sessionService.createSessionOnConnection(
                        connection,
                        account.userId(),
                        account.authVersion(),
                        now
                );
                AuthenticatedPrincipal principal = sessionService.loadPrincipalOnConnection(
                        connection,
                        created.sessionId(),
                        account.userId(),
                        account.institutionalPersonId(),
                        account.institutionalPersonIdCanonical(),
                        account.username(),
                        account.displayName(),
                        account.authVersion(),
                        created.timeoutMinutes()
                );

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(account.userId())
                        .institutionalPersonId(account.institutionalPersonId())
                        .category(AuditCategory.AUTHENTICATION)
                        .actionType("LOGIN_SUCCEEDED")
                        .targetEntityType("USER_ACCOUNT")
                        .targetEntityId(String.valueOf(account.userId()))
                        .afterSummary(Map.of("username", account.username()))
                        .reason("User authenticated successfully")
                        .requestId(requestId)
                        .build());

                return new LoginResult(created.rawToken(), principal);
            });
        } finally {
            java.util.Arrays.fill(rawPasswordChars, '\0');
        }
    }

    public void logout(AuthenticatedPrincipal principal, String requestId) {
        if (principal == null) {
            throw ApiException.unauthorized("Authentication is required.");
        }
        Instant now = clock.instant();
        transactionManager.executeVoid(connection -> {
            sessionRepository.revokeSession(connection, principal.sessionId(), now, "LOGOUT");
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.AUTHENTICATION)
                    .actionType("LOGOUT")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(principal.userId()))
                    .afterSummary(Map.of("username", principal.username()))
                    .reason("User logged out")
                    .requestId(requestId)
                    .build());
        });
    }

    public void changeOwnPassword(
            AuthenticatedPrincipal principal,
            PasswordChangeRequest request,
            String requestId
    ) {
        if (principal == null) {
            throw ApiException.unauthorized("Authentication is required.");
        }
        if (request == null) {
            throw ApiException.malformedJson("Password change request payload is required.");
        }
        PasswordPolicyValidator.validateLoginPasswordBounds(request.currentPassword(), "currentPassword");

        char[] currentChars = request.currentPassword().toCharArray();
        char[] newChars = null;
        try {
            UserAccountRecord accountSnapshot = transactionManager.executeInTransaction(connection ->
                    accountRepository.findById(connection, principal.userId())
                            .orElseThrow(() -> ApiException.unauthorized("Authentication is required."))
            );

            passwordPolicyValidator.validateNewPassword(
                    request.newPassword(),
                    "newPassword",
                    accountSnapshot.usernameCanonical(),
                    accountSnapshot.emailCanonical(),
                    accountSnapshot.institutionalPersonIdCanonical()
            );

            newChars = request.newPassword().toCharArray();
            String newHash = passwordHasher.hash(newChars);
            Instant now = clock.instant();

            transactionManager.executeVoid(connection -> {
                UserAccountRecord locked = accountRepository.lockByIdForUpdate(connection, principal.userId())
                        .orElseThrow(() -> ApiException.unauthorized("Authentication is required."));
                if (locked.accountStatus() != AccountStatus.ACTIVE) {
                    throw ApiException.unauthorized("Account is not active.");
                }
                String storedHash = credentialRepository.findPasswordHash(connection, locked.userId())
                        .orElseThrow(() -> ApiException.unauthorized(GENERIC_LOGIN_FAILURE));
                if (!passwordHasher.verify(currentChars, storedHash)) {
                    throw new CurrentPasswordMismatchException();
                }

                credentialRepository.updatePasswordHash(connection, locked.userId(), newHash, now);
                accountRepository.incrementAuthVersion(connection, locked.userId(), now);

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(locked.userId())
                        .institutionalPersonId(locked.institutionalPersonId())
                        .category(AuditCategory.AUTHENTICATION)
                        .actionType("CREDENTIAL_RESET")
                        .targetEntityType("USER_ACCOUNT")
                        .targetEntityId(String.valueOf(locked.userId()))
                        .afterSummary(Map.of("resetType", "SELF_SERVICE"))
                        .reason("User changed own password")
                        .requestId(requestId)
                        .build());

                sessionService.invalidateAllUserSessionsOnConnection(
                        connection,
                        locked.userId(),
                        locked.institutionalPersonId(),
                        "SELF_PASSWORD_CHANGE",
                        now,
                        locked.userId(),
                        locked.institutionalPersonId(),
                        requestId
                );
            });
        } catch (CurrentPasswordMismatchException mismatch) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "AUTHENTICATION_DENIED",
                    "USER_ACCOUNT",
                    String.valueOf(principal.userId()),
                    "CURRENT_PASSWORD_MISMATCH",
                    "Current password verification failed during password change",
                    requestId
            );
            throw ApiException.unauthorized("Current password verification failed.");
        } finally {
            java.util.Arrays.fill(currentChars, '\0');
            if (newChars != null) {
                java.util.Arrays.fill(newChars, '\0');
            }
        }
    }

    private void handleFailedLogin(String canonicalId, String remoteAddr, Long knownUserId, String requestId) {
        boolean triggeredCooldown = loginThrottle.recordFailure(canonicalId, remoteAddr);
        String targetEntityType = knownUserId != null ? "USER_ACCOUNT" : "AUTH_LOGIN";
        String targetEntityId = knownUserId != null ? String.valueOf(knownUserId) : "UNKNOWN";

        denialRecorder.recordAnonymousDenial(
                AuditCategory.AUTHENTICATION,
                "LOGIN_FAILED",
                targetEntityType,
                targetEntityId,
                Map.of("identifier", canonicalId),
                "Authentication failed",
                requestId
        );

        if (triggeredCooldown) {
            denialRecorder.recordAnonymousDenial(
                    AuditCategory.AUTHENTICATION,
                    "LOGIN_THROTTLED",
                    targetEntityType,
                    targetEntityId,
                    Map.of("identifier", canonicalId),
                    "Consecutive failed login attempts triggered temporary cooldown",
                    requestId
            );
        }
    }

    public record LoginResult(String rawSessionToken, AuthenticatedPrincipal principal) {
    }

    private record LoginLookup(UserAccountRecord account, String passwordHash) {
    }

    private static final class CurrentPasswordMismatchException extends RuntimeException {
    }
}
