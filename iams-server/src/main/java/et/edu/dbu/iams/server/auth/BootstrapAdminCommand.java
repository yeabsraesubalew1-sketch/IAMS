package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.JdbcAuditWriter;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.io.Console;
import java.time.Clock;
import java.util.Arrays;
import java.util.UUID;

/**
 * Local operator CLI for issuing a 10-minute single-use bootstrap challenge or performing
 * interactive non-echoing initial Institutional Administrator setup directly on the host.
 * Never prints or logs challenges or passwords to log files.
 */
public final class BootstrapAdminCommand {

    private BootstrapAdminCommand() {
    }

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0].trim().toLowerCase() : "issue-challenge";

        ServerConfig config = ServerConfig.load();
        if (!config.isDatabaseConfigured()) {
            System.err.println("Database settings missing. Configure IAMS_DB_URL, IAMS_DB_USER, and IAMS_DB_PASSWORD.");
            System.exit(2);
        }

        try (DatabaseManager dbManager = DatabaseManager.initialize(config)) {
            TransactionManager txManager = new TransactionManager(dbManager.getDataSource());
            JdbcAuditWriter auditWriter = new JdbcAuditWriter();
            AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(txManager, auditWriter);
            BootstrapService bootstrapService = new BootstrapService(
                    txManager,
                    new BootstrapRepository(),
                    new UserAccountRepository(),
                    new UserCredentialRepository(),
                    new UserAffiliationRepository(),
                    new UserRoleRepository(),
                    new PasswordHasher(),
                    new PasswordPolicyValidator(config.passwordMinLength()),
                    new SessionTokenGenerator(),
                    auditWriter,
                    denialRecorder,
                    Clock.systemUTC()
            );

            switch (mode) {
                case "issue-challenge" -> {
                    BootstrapService.IssuedChallenge issued = bootstrapService.issueChallenge();
                    System.out.println("One-time bootstrap challenge (expires at " + issued.expiresAtUtc() + "):");
                    System.out.println(issued.rawChallenge());
                    System.out.println("Submit via loopback POST /api/v1/bootstrap header X-IAMS-Bootstrap-Challenge or desktop setup.");
                }
                case "create-admin" -> runInteractiveCreateAdmin(bootstrapService);
                default -> {
                    System.err.println("Unsupported command: " + mode + ". Use 'issue-challenge' or 'create-admin'.");
                    System.exit(2);
                }
            }
        } catch (Exception ex) {
            System.err.println("Bootstrap command failed: " + ex.getMessage());
            System.exit(1);
        }
    }

    private static void runInteractiveCreateAdmin(BootstrapService bootstrapService) {
        Console console = System.console();
        if (console == null) {
            throw new IllegalStateException("Interactive console required for non-echoing password entry.");
        }
        String personId = console.readLine("Institutional Person ID: ");
        String username = console.readLine("Username: ");
        String email = console.readLine("Email: ");
        String displayName = console.readLine("Display Name: ");
        char[] passwordChars = console.readPassword("Initial Administrator Password: ");
        char[] confirmChars = console.readPassword("Confirm Password: ");

        String password;
        try {
            if (passwordChars == null || confirmChars == null || !Arrays.equals(passwordChars, confirmChars)) {
                throw new IllegalArgumentException("Passwords do not match.");
            }
            password = new String(passwordChars);
        } finally {
            clearChars(passwordChars);
            clearChars(confirmChars);
        }

        BootstrapService.IssuedChallenge issued = bootstrapService.issueChallenge();
        UserSummaryDto created = bootstrapService.bootstrapInitialAdmin(
                new BootstrapAdminRequest(personId, username, email, displayName, password),
                issued.rawChallenge(),
                true,
                "cli-" + UUID.randomUUID()
        );
        System.out.println("Initial Institutional Administrator created: userId=" + created.userId()
                + ", username=" + created.username());
    }

    private static void clearChars(char[] chars) {
        if (chars != null) {
            Arrays.fill(chars, '\0');
        }
    }
}
