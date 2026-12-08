package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Coordinates the one-time, challenge-gated initial Institutional Administrator bootstrap.
 * Raw challenge tokens are never logged or persisted in plaintext.
 */
public class BootstrapService {

    public static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(10);

    private final TransactionManager transactionManager;
    private final BootstrapRepository bootstrapRepository;
    private final UserAccountRepository accountRepository;
    private final UserCredentialRepository credentialRepository;
    private final UserAffiliationRepository affiliationRepository;
    private final UserRoleRepository roleRepository;
    private final PasswordHasher passwordHasher;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final SessionTokenGenerator tokenGenerator;
    private final AuditWriter auditWriter;
    private final AuthorizationDenialRecorder denialRecorder;
    private final Clock clock;

    public BootstrapService(
            TransactionManager transactionManager,
            BootstrapRepository bootstrapRepository,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            UserAffiliationRepository affiliationRepository,
            UserRoleRepository roleRepository,
            PasswordHasher passwordHasher,
            PasswordPolicyValidator passwordPolicyValidator,
            SessionTokenGenerator tokenGenerator,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.bootstrapRepository = Objects.requireNonNull(bootstrapRepository);
        this.accountRepository = Objects.requireNonNull(accountRepository);
        this.credentialRepository = Objects.requireNonNull(credentialRepository);
        this.affiliationRepository = Objects.requireNonNull(affiliationRepository);
        this.roleRepository = Objects.requireNonNull(roleRepository);
        this.passwordHasher = Objects.requireNonNull(passwordHasher);
        this.passwordPolicyValidator = Objects.requireNonNull(passwordPolicyValidator);
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.denialRecorder = Objects.requireNonNull(denialRecorder);
        this.clock = Objects.requireNonNull(clock);
    }

    public boolean isBootstrapAvailable() {
        return transactionManager.executeInTransaction(bootstrapRepository::isAvailable);
    }

    /**
     * Generates a fresh 10-minute single-use bootstrap challenge, stores only its SHA-256 digest,
     * and returns the raw base64url challenge token to the local operator once.
     */
    public IssuedChallenge issueChallenge() {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(CHALLENGE_LIFETIME);
        SessionTokenGenerator.GeneratedToken token = tokenGenerator.generate();

        transactionManager.executeVoid(connection -> {
            BootstrapRepository.BootstrapRow state = bootstrapRepository.lockSingletonForUpdate(connection)
                    .orElseThrow(() -> new IllegalStateException("Bootstrap singleton row missing."));
            if (!state.isAvailable()) {
                throw ApiException.forbidden("Initial administrator bootstrap has already been completed.");
            }
            bootstrapRepository.storeChallenge(connection, token.sha256Digest(), expiresAt);
        });
        return new IssuedChallenge(token.rawToken(), expiresAt);
    }

    public UserSummaryDto bootstrapInitialAdmin(
            BootstrapAdminRequest request,
            String rawChallenge,
            boolean loopbackSocketOrigin,
            String requestId
    ) {
        if (!loopbackSocketOrigin) {
            denialRecorder.recordAnonymousDenial(
                    AuditCategory.AUTHORIZATION_DENIAL,
                    "BOOTSTRAP_DENIED",
                    "BOOTSTRAP",
                    "1",
                    Map.of("reasonCode", "NON_LOOPBACK_ORIGIN"),
                    "Bootstrap is restricted to loopback host access.",
                    requestId
            );
            throw ApiException.forbidden("Initial administrator bootstrap is permitted only from the host loopback interface.");
        }

        if (request == null) {
            throw ApiException.malformedJson("Bootstrap request payload is required.");
        }

        IdentityNormalizer.NormalizedValue personId = IdentityNormalizer.normalizePersonId(request.institutionalPersonId());
        IdentityNormalizer.NormalizedValue username = IdentityNormalizer.normalizeUsername(request.username());
        IdentityNormalizer.NormalizedValue email = IdentityNormalizer.normalizeEmail(request.email());
        String displayName = IdentityNormalizer.normalizeDisplayName(request.displayName());
        passwordPolicyValidator.validateNewPassword(
                request.password(),
                "password",
                username.canonicalValue(),
                email.canonicalValue(),
                personId.canonicalValue()
        );

        String trimmedChallenge = rawChallenge != null ? rawChallenge.trim() : "";
        byte[] suppliedDigest = trimmedChallenge.isEmpty() ? null : SessionTokenGenerator.sha256(trimmedChallenge);
        Instant now = clock.instant();

        // Hash password before acquiring singleton row lock so heavy Argon2id work never holds DB locks.
        char[] rawPassword = request.password().toCharArray();
        String passwordHash;
        try {
            passwordHash = passwordHasher.hash(rawPassword);
        } finally {
            java.util.Arrays.fill(rawPassword, '\0');
        }

        try {
            return transactionManager.executeInTransaction(connection -> {
                BootstrapRepository.BootstrapRow row = bootstrapRepository.lockSingletonForUpdate(connection)
                        .orElseThrow(() -> new IllegalStateException("Bootstrap singleton row missing."));

                if (!row.isAvailable()) {
                    throw new BootstrapDeniedException("ALREADY_COMPLETED",
                            "Initial administrator bootstrap has already been completed.");
                }
                if (suppliedDigest == null || row.challengeHash() == null || row.challengeExpiresAtUtc() == null) {
                    throw new BootstrapDeniedException("MISSING_CHALLENGE",
                            "A valid local operator bootstrap challenge is required.");
                }
                if (now.isAfter(row.challengeExpiresAtUtc())) {
                    throw new BootstrapDeniedException("EXPIRED_CHALLENGE",
                            "Bootstrap challenge has expired; issue a new local challenge.");
                }
                if (!MessageDigest.isEqual(suppliedDigest, row.challengeHash())) {
                    throw new BootstrapDeniedException("INVALID_CHALLENGE",
                            "Bootstrap challenge verification failed.");
                }

                accountRepository.lockGovernanceSingleton(connection);
                if (accountRepository.countActiveUsersWithRole(connection, OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR) > 0) {
                    throw new BootstrapDeniedException("ADMIN_ALREADY_EXISTS",
                            "An active Institutional Administrator already exists.");
                }

                UserAccountRecord user = accountRepository.insert(
                        connection,
                        personId.displayValue(),
                        personId.canonicalValue(),
                        username.displayValue(),
                        username.canonicalValue(),
                        email.displayValue(),
                        email.canonicalValue(),
                        displayName,
                        AccountStatus.ACTIVE,
                        now
                );
                credentialRepository.insertCredential(connection, user.userId(), passwordHash, now);
                Set<AffiliationCode> initialAffiliations = Set.of(AffiliationCode.EMPLOYEE);
                affiliationRepository.replaceAffiliations(connection, user.userId(), initialAffiliations, now);
                roleRepository.grantRole(
                        connection,
                        user.userId(),
                        OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR,
                        null,
                        now
                );
                bootstrapRepository.markCompleted(connection, now);

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("BOOTSTRAP_OPERATOR")
                        .actingUserId(user.userId())
                        .institutionalPersonId(user.institutionalPersonId())
                        .category(AuditCategory.AUTHENTICATION)
                        .actionType("BOOTSTRAP_COMPLETED")
                        .targetEntityType("USER_ACCOUNT")
                        .targetEntityId(String.valueOf(user.userId()))
                        .afterSummary(Map.of(
                                "username", user.username(),
                                "institutionalPersonId", user.institutionalPersonId(),
                                "roles", Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR.name())
                        ))
                        .reason("Initial Institutional Administrator bootstrap completed")
                        .requestId(requestId)
                        .build());

                return new UserSummaryDto(
                        user.userId(),
                        user.institutionalPersonId(),
                        user.username(),
                        user.email(),
                        user.displayName(),
                        user.accountStatus(),
                        user.authVersion(),
                        initialAffiliations,
                        Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                        Set.of(),
                        (InventoryScopeDto) null,
                        user.createdAtUtc(),
                        user.updatedAtUtc()
                );
            });
        } catch (BootstrapDeniedException denied) {
            denialRecorder.recordAnonymousDenial(
                    AuditCategory.AUTHORIZATION_DENIAL,
                    "BOOTSTRAP_DENIED",
                    "BOOTSTRAP",
                    "1",
                    Map.of("reasonCode", denied.reasonCode),
                    denied.getMessage(),
                    requestId
            );
            throw ApiException.forbidden(denied.getMessage());
        }
    }

    public record IssuedChallenge(String rawChallenge, Instant expiresAtUtc) {
    }

    private static final class BootstrapDeniedException extends RuntimeException {
        private final String reasonCode;

        BootstrapDeniedException(String reasonCode, String message) {
            super(message);
            this.reasonCode = reasonCode;
        }
    }
}
