package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchListResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConversionStatus;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.AuthenticationService;
import et.edu.dbu.iams.server.auth.BootstrapRepository;
import et.edu.dbu.iams.server.auth.BootstrapService;
import et.edu.dbu.iams.server.auth.LoginThrottle;
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.auth.SessionRepository;
import et.edu.dbu.iams.server.auth.SessionService;
import et.edu.dbu.iams.server.auth.SessionTokenGenerator;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.movement.AllocationService;
import et.edu.dbu.iams.server.movement.AssetTransferRepository;
import et.edu.dbu.iams.server.movement.BulkAllocationRepository;
import et.edu.dbu.iams.server.movement.InventoryMovementService;
import et.edu.dbu.iams.server.movement.M05CodeSequenceRepository;
import et.edu.dbu.iams.server.movement.MovementHistoryRepository;
import et.edu.dbu.iams.server.movement.TransferWorkflowService;
import et.edu.dbu.iams.server.servlet.inventory.AssetTransfersServlet;
import et.edu.dbu.iams.server.servlet.inventory.InventoryAllocationsServlet;
import et.edu.dbu.iams.server.servlet.inventory.InventoryAssetsServlet;
import et.edu.dbu.iams.server.servlet.inventory.InventoryMovementsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockBucketsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockMovementsServlet;
import et.edu.dbu.iams.server.user.AccountLifecycleService;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAccountService;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Web-layer contract tests covering every Slice 4 M05 servlet route, status code, permission check,
 * unknown {@code derivedAvailability} rejection, optional-body transfer action endpoints,
 * unmapped {@code /stock-adjustments} 404, and 405 method guards.
 */
class M05WebContractTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-17T10:00:00Z");

    @Test
    void allocationsAndStockMovementServletsValidateInputsPermissionsAndRejectAdjustments() throws Exception {
        List<AuditEvent> auditEvents = new ArrayList<>();
        ServletContext ctx = stubServicesContext(auditEvents);

        InventoryAllocationsServlet allocServlet = new InventoryAllocationsServlet();
        StockMovementsServlet stockServlet = new StockMovementsServlet();
        StockBucketsServlet bucketsServlet = new StockBucketsServlet();

        AuthenticatedPrincipal noAccess = principal(10L, Set.of(OperationalRoleCode.REQUESTER));
        AuthenticatedPrincipal mgr = principal(11L, Set.of(OperationalRoleCode.ASSET_MANAGER));

        // 403 when caller lacks ALLOCATION_MANAGE or ALLOCATION_READ
        assertStatus(allocServlet, ctx, noAccess, "GET", "/iams-server/api/v1/inventory/allocations",
                null, 403, ApiErrorCodes.FORBIDDEN);
        assertStatus(allocServlet, ctx, noAccess, "POST", "/iams-server/api/v1/inventory/allocations",
                "{\"targetDepartmentId\":1,\"targetLocationId\":1,\"assetIds\":[1]}",
                403, ApiErrorCodes.FORBIDDEN);

        // Unknown derivedAvailability rejected at Jackson deserialization -> 400
        assertStatus(allocServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/allocations",
                """
                {
                  "targetDepartmentId": 1,
                  "targetLocationId": 2,
                  "assetIds": [1],
                  "derivedAvailability": { "allocationEligibility": "AVAILABLE" }
                }
                """,
                400, ApiErrorCodes.MALFORMED_JSON);

        // Invalid batchKind / pagination -> 400
        assertStatus(allocServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/allocations?batchKind=BOGUS",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(allocServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/allocations?size=101",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);

        // Valid GET list & GET detail (stubbed service response -> 200)
        assertStatus(allocServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/allocations?targetDepartmentId=2",
                null, 200, null);
        assertStatus(allocServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/allocations/7",
                null, 200, null);

        // 405 on POST /{batchId}
        assertStatus(allocServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/allocations/7",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);

        // Stock movement collection routes vs missing /stock-adjustments (404) & GET (405)
        assertStatus(stockServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/stock-adjustments",
                "{}", 404, ApiErrorCodes.NOT_FOUND);
        assertStatus(stockServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/stock-allocations",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(stockServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/stock-allocations",
                "{\"sourceBucketId\":1,\"targetDepartmentId\":2,\"targetLocationId\":3,\"quantity\":0}",
                400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(bucketsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/stock-buckets/5/location-move",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(bucketsServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/stock-buckets/5/location-move",
                "{\"targetLocationId\":2,\"quantity\":0}", 400, ApiErrorCodes.VALIDATION_ERROR);
    }

    @Test
    void assetsMovementsAndTransfersServletsEnforceRoutesValidationAndOptionalBodies() throws Exception {
        List<AuditEvent> auditEvents = new ArrayList<>();
        ServletContext ctx = stubServicesContext(auditEvents);

        InventoryAssetsServlet assetsServlet = new InventoryAssetsServlet();
        InventoryMovementsServlet movementsServlet = new InventoryMovementsServlet();
        AssetTransfersServlet transfersServlet = new AssetTransfersServlet();

        AuthenticatedPrincipal mgr = principal(11L, Set.of(OperationalRoleCode.ASSET_MANAGER));
        AuthenticatedPrincipal staff = principal(12L, Set.of(OperationalRoleCode.REQUESTER));

        // InventoryAssetsServlet M05 extensions
        assertStatus(assetsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/assets/bad/movements",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(assetsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/assets/9/movements?page=0&size=20",
                null, 200, null);
        assertStatus(assetsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/assets/9/location-move",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(assetsServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/assets/9/custodian",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(assetsServlet, ctx, mgr, "PUT", "/iams-server/api/v1/inventory/assets/9/custodian",
                "{\"custodianUserId\":-1}", 400, ApiErrorCodes.VALIDATION_ERROR);

        // InventoryMovementsServlet
        assertStatus(movementsServlet, ctx, staff, "GET", "/iams-server/api/v1/inventory/movements",
                null, 403, ApiErrorCodes.FORBIDDEN);
        assertStatus(movementsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/movements?eventType=INVALID",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(movementsServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/movements",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(movementsServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/movements?page=0&size=10",
                null, 200, null);

        // AssetTransfersServlet
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers?status=NOPE",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers?assetId=0",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers?assetId=abc",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers?assetId=9&overdueOnly=true",
                null, 200, null);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers?overdueOnly=true",
                null, 200, null);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers/15",
                null, 200, null);
        assertStatus(transfersServlet, ctx, mgr, "GET", "/iams-server/api/v1/inventory/transfers/15/approve",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15/nonexistent",
                "{}", 404, ApiErrorCodes.NOT_FOUND);

        // Optional-body actions accept empty body cleanly -> 200
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15/dispatch",
                "", 200, null);
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15/accept",
                "", 200, null);
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15/close-return",
                "", 200, null);
        assertStatus(transfersServlet, ctx, mgr, "POST", "/iams-server/api/v1/inventory/transfers/15/convert-to-permanent",
                "", 200, null);
    }

    @Test
    void webXmlRegistersAllM05ServletsBeforeApiNotFoundServlet() throws Exception {
        String webXml = Files.readString(Path.of("src/main/webapp/WEB-INF/web.xml"));
        int apiNotFoundIdx = webXml.indexOf("<servlet-name>ApiNotFoundServlet</servlet-name>");
        for (String servlet : List.of(
                "InventoryAllocationsServlet",
                "StockMovementsServlet",
                "InventoryMovementsServlet",
                "AssetTransfersServlet"
        )) {
            int idx = webXml.indexOf("<servlet-name>" + servlet + "</servlet-name>");
            assertTrue(idx > 0 && idx < apiNotFoundIdx,
                    servlet + " must be registered before ApiNotFoundServlet in web.xml");
        }
        assertFalse(webXml.contains("/api/v1/inventory/stock-adjustments"),
                "stock-adjustments remains deferred (OD-M05-09)");
    }

    private static void assertStatus(
            HttpServlet servlet,
            ServletContext ctx,
            AuthenticatedPrincipal principal,
            String method,
            String pathWithQuery,
            String body,
            int expectedStatus,
            String expectedErrorCode
    ) throws Exception {
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server", method, pathWithQuery, body, false, "127.0.0.1", "localhost", Map.of(), ctx);
        req.setAttribute(AuthenticationFilter.PRINCIPAL_ATTR, principal);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);
        assertEquals(expectedStatus, res.status(),
                "Unexpected status for " + method + " " + pathWithQuery + ": " + res.body());
        if (expectedErrorCode != null) {
            ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
            assertEquals(expectedErrorCode, err.error().code());
        }
    }

    private static AuthenticatedPrincipal principal(long userId, Set<OperationalRoleCode> roles) {
        return new AuthenticatedPrincipal(
                900L + userId, userId, "EMP-" + userId, "EMP-" + userId,
                "user" + userId, "User " + userId, 1L, roles,
                Set.of(AffiliationCode.EMPLOYEE), Set.of(1L),
                InventoryScopeDto.institutionWide(), Set.of(), 30
        );
    }

    private static ServletContext stubServicesContext(List<AuditEvent> auditEvents) {
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ServerConfig config = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        ServerServices services = buildStubServices(config, auditEvents);
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, config);
        ctx.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
        return ctx;
    }

    private static ServerServices buildStubServices(ServerConfig config, List<AuditEvent> auditEvents) {
        DataSource noOpDs = (DataSource) Proxy.newProxyInstance(
                M05WebContractTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        return Proxy.newProxyInstance(
                                M05WebContractTest.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> switch (cm.getName()) {
                                    case "getAutoCommit" -> false;
                                    case "isClosed" -> false;
                                    case "setAutoCommit", "commit", "rollback", "close" -> null;
                                    default -> throw new UnsupportedOperationException(cm.getName());
                                }
                        );
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        TransactionManager tx = new TransactionManager(noOpDs);
        AuditWriter aw = (conn, ev) -> auditEvents.add(ev);
        AuthorizationDenialRecorder dr = new AuthorizationDenialRecorder(tx, aw);
        AuthorizationService auth = new AuthorizationService(dr);
        Clock fixedClock = Clock.fixed(FIXED_NOW, config.institutionalTimezone());

        SessionRepository sessionRepo = new SessionRepository();
        SystemPolicyRepository policyRepo = new SystemPolicyRepository();
        UserRoleRepository roleRepo = new UserRoleRepository();
        UserAffiliationRepository affRepo = new UserAffiliationRepository();
        UserMembershipRepository memRepo = new UserMembershipRepository();
        UserInventoryScopeRepository scopeRepo = new UserInventoryScopeRepository();
        UserAccountRepository accountRepo = new UserAccountRepository();
        UserCredentialRepository credRepo = new UserCredentialRepository();

        SessionService sessionService = new SessionService(
                tx, sessionRepo, policyRepo, roleRepo, affRepo, memRepo, scopeRepo,
                aw, auth, new SessionTokenGenerator(), fixedClock);
        AuthenticationService authnService = new AuthenticationService(
                tx, accountRepo, credRepo, sessionRepo, sessionService,
                new PasswordHasher(), new PasswordPolicyValidator(12),
                new LoginThrottle(5, Duration.ofMinutes(15), fixedClock), aw, dr, fixedClock);
        BootstrapService bootstrapService = new BootstrapService(
                tx, new BootstrapRepository(), accountRepo, credRepo, affRepo, roleRepo,
                new PasswordHasher(), new PasswordPolicyValidator(12), new SessionTokenGenerator(),
                aw, dr, fixedClock);
        UserAccountService userService = new UserAccountService(
                tx, accountRepo, credRepo, affRepo, roleRepo, memRepo, scopeRepo,
                new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(), new PasswordHasher(), new PasswordPolicyValidator(12),
                auth, aw, fixedClock);
        AccountLifecycleService lifecycleService = new AccountLifecycleService(
                tx, accountRepo, credRepo, affRepo, roleRepo, memRepo, userService,
                new JdbcDepartmentDirectory(), new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(), new FailClosedEscalationQueueGateway(),
                sessionService, new PasswordHasher(), new PasswordPolicyValidator(12), auth, aw, fixedClock);

        ServerServices base = new ServerServices(
                tx, aw, dr, auth, sessionService, authnService, bootstrapService,
                policyRepo, userService, lifecycleService);

        BulkAllocationBatchSummaryDto sampleBatch = new BulkAllocationBatchSummaryDto(
                7L, "ALLOC-2026-000007", BulkBatchKind.INDIVIDUAL_ASSETS,
                2L, "Dept", 3L, "Loc", null, null, 1, 1, "COMPLETED", null,
                11L, "EMP-11", "req", FIXED_NOW);
        AssetTransferDto sampleTransfer = new AssetTransferDto(
                15L, "XFER-2026-000015", TransferMode.TEMPORARY, TransferMode.TEMPORARY,
                1L, "AST-1", TransferStatus.DISPATCHED,
                1L, "CS", 2L, "PHYS", 3L, "L1", 4L, "L2",
                null, null, null, null, null, false,
                ConversionStatus.NONE, 11L, "EMP-11", "Need",
                FIXED_NOW, FIXED_NOW, FIXED_NOW, null, null, null, 1L, FIXED_NOW);
        AssetTransferDetailDto sampleDetail = new AssetTransferDetailDto(
                sampleTransfer, null, null, null, null,
                null, null, null, null,
                11L, null, null, null, null,
                List.of(), List.of(), List.of());

        IndividualAssetRepository assetRepo = new IndividualAssetRepository();
        QuantityStockRepository stockRepo = new QuantityStockRepository();

        AllocationService stubAllocService = new AllocationService(
                tx, new M05CodeSequenceRepository(), new BulkAllocationRepository(),
                new MovementHistoryRepository(), assetRepo, stockRepo,
                base.inventoryAssetLifecycleGateway(), base.stockLedgerGateway(),
                roleRepo, memRepo, auth, aw, fixedClock, config.institutionalTimezone()) {
            @Override
            public BulkAllocationBatchListResponse listBatches(
                    AuthenticatedPrincipal p, Long td, BulkBatchKind bk, Integer page, Integer size, String reqId) {
                if ((page != null && page < 0) || (size != null && (size < 1 || size > 100))) {
                    return super.listBatches(p, td, bk, page, size, reqId);
                }
                auth.requireAuthorized(p, Permission.ALLOCATION_READ, ResourceScope.forCollectionQuery(),
                        SeparationOfDutiesContext.none(), "BULK_ALLOCATION_BATCH", "LIST", reqId);
                return new BulkAllocationBatchListResponse(List.of(sampleBatch), 0, 20, 1, 1);
            }

            @Override
            public BulkAllocationBatchDetailDto getBatchDetail(
                    AuthenticatedPrincipal p, long batchId, String reqId) {
                return new BulkAllocationBatchDetailDto(sampleBatch, List.of(), List.of());
            }
        };

        InventoryMovementService stubMovementService = new InventoryMovementService(
                tx, new MovementHistoryRepository(), assetRepo, stockRepo,
                base.inventoryAssetLifecycleGateway(), base.stockLedgerGateway(),
                roleRepo, memRepo, auth, aw, fixedClock) {
            @Override
            public MovementHistoryListResponse listAssetMovements(
                    AuthenticatedPrincipal p, long assetId, Integer page, Integer size, String reqId) {
                return new MovementHistoryListResponse(List.of(), 0, 20, 0, 0);
            }

            @Override
            public MovementHistoryListResponse searchMovements(
                    AuthenticatedPrincipal p, Long assetId, InventoryMovementEventType et,
                    Long custId, Integer page, Integer size, String reqId) {
                if ((page != null && page < 0) || (size != null && (size < 1 || size > 100))) {
                    return super.searchMovements(p, assetId, et, custId, page, size, reqId);
                }
                auth.requireAuthorized(p, Permission.ALLOCATION_READ, ResourceScope.forCollectionQuery(),
                        SeparationOfDutiesContext.none(), "MOVEMENT_HISTORY", "SEARCH", reqId);
                return new MovementHistoryListResponse(List.of(), 0, 20, 0, 0);
            }
        };

        TransferWorkflowService stubTransferService = new TransferWorkflowService(
                tx, new M05CodeSequenceRepository(), new AssetTransferRepository(),
                new MovementHistoryRepository(), base.inventoryAssetLifecycleGateway(), roleRepo, memRepo,
                auth, aw, fixedClock, config.institutionalTimezone()) {
            @Override
            public AssetTransferListResponse listTransfers(
                    AuthenticatedPrincipal p, Long assetId, TransferStatus s, TransferMode m, boolean o,
                    Long sd, Long dd, Integer page, Integer size, String reqId) {
                return new AssetTransferListResponse(List.of(sampleTransfer), 0, 20, 1, 1);
            }

            @Override
            public AssetTransferDetailDto getTransferDetail(AuthenticatedPrincipal p, long id, String reqId) {
                return sampleDetail;
            }

            @Override
            public AssetTransferDetailDto dispatchTransfer(
                    AuthenticatedPrincipal p, long id, DispatchTransferRequest r, String reqId) {
                return sampleDetail;
            }

            @Override
            public AssetTransferDetailDto acceptTransfer(
                    AuthenticatedPrincipal p, long id, AcceptTransferRequest r, String reqId) {
                return sampleDetail;
            }

            @Override
            public AssetTransferDetailDto closeTransferReturn(
                    AuthenticatedPrincipal p, long id, CloseTransferReturnRequest r, String reqId) {
                return sampleDetail;
            }

            @Override
            public AssetTransferDetailDto requestConversion(
                    AuthenticatedPrincipal p, long id, ConvertTransferRequest r, String reqId) {
                return sampleDetail;
            }
        };

        return new ServerServices(
                base.transactionManager(), base.auditWriter(), base.denialRecorder(), base.authorizationService(),
                base.sessionService(), base.authenticationService(), base.bootstrapService(), base.policyRepository(),
                base.userAccountService(), base.accountLifecycleService(), base.departmentService(), base.locationService(),
                base.assetCategoryService(), base.assetTypeService(), base.acquisitionService(),
                base.acquisitionRegistrationGateway(), base.correctionAdjustmentService(),
                base.inventoryAssetLifecycleGateway(), base.stockLedgerGateway(),
                base.inventoryRegistrationService(), base.inventoryQueryService(),
                stubAllocService, stubMovementService, stubTransferService);
    }
}
