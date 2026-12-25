package et.edu.dbu.iams.server.bootstrap;

import et.edu.dbu.iams.server.acquisition.AcquisitionRepository;
import et.edu.dbu.iams.server.acquisition.AcquisitionService;
import et.edu.dbu.iams.server.acquisition.CorrectionAdjustmentService;
import et.edu.dbu.iams.server.acquisition.CorrectionNoteRepository;
import et.edu.dbu.iams.server.acquisition.JdbcAcquisitionRegistrationGateway;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.audit.JdbcAuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticationService;
import et.edu.dbu.iams.server.auth.BootstrapRepository;
import et.edu.dbu.iams.server.auth.BootstrapService;
import et.edu.dbu.iams.server.auth.LoginThrottle;
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.auth.SessionRepository;
import et.edu.dbu.iams.server.auth.SessionService;
import et.edu.dbu.iams.server.auth.SessionTokenGenerator;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRepository;
import et.edu.dbu.iams.server.catalogue.AssetCategoryService;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.catalogue.AssetTypeService;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationGateway;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.AssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.AssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.DefaultAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultDepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultDepartmentInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultDispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.integration.DefaultLocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultMandatoryCustodianChangeGuardQuery;
import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.DepartmentDirectory;
import et.edu.dbu.iams.server.integration.DepartmentInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.integration.EscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.LocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.MandatoryCustodianChangeGuardQuery;
import et.edu.dbu.iams.server.integration.OpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.PreM05DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.ProvisionRequestLineDirectory;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.InventoryQueryService;
import et.edu.dbu.iams.server.inventory.InventoryRegistrationService;
import et.edu.dbu.iams.server.inventory.JdbcActiveCustodyQuery;
import et.edu.dbu.iams.server.inventory.JdbcAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcInventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.inventory.JdbcLocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcStockLedgerGateway;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.movement.AllocationService;
import et.edu.dbu.iams.server.movement.AssetTransferRepository;
import et.edu.dbu.iams.server.movement.BulkAllocationRepository;
import et.edu.dbu.iams.server.movement.InventoryMovementService;
import et.edu.dbu.iams.server.movement.JdbcDispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.movement.JdbcM05DeactivationTransferGuard;
import et.edu.dbu.iams.server.movement.JdbcM05DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.movement.JdbcM05DepartmentInventoryReferenceQuery;
import et.edu.dbu.iams.server.movement.JdbcM05MandatoryCustodianChangeGuardQuery;
import et.edu.dbu.iams.server.movement.M05CodeSequenceRepository;
import et.edu.dbu.iams.server.movement.MovementHistoryRepository;
import et.edu.dbu.iams.server.movement.TransferWorkflowService;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.DepartmentService;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.organization.LocationService;
import et.edu.dbu.iams.server.user.AccountLifecycleService;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAccountService;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.time.Clock;

/**
 * Explicit typed composition root for backend services constructed at startup.
 */
public record ServerServices(
        TransactionManager transactionManager,
        AuditWriter auditWriter,
        AuthorizationDenialRecorder denialRecorder,
        AuthorizationService authorizationService,
        SessionService sessionService,
        AuthenticationService authenticationService,
        BootstrapService bootstrapService,
        SystemPolicyRepository policyRepository,
        UserAccountService userAccountService,
        AccountLifecycleService accountLifecycleService,
        DepartmentService departmentService,
        LocationService locationService,
        AssetCategoryService assetCategoryService,
        AssetTypeService assetTypeService,
        AcquisitionService acquisitionService,
        AcquisitionRegistrationGateway acquisitionRegistrationGateway,
        CorrectionAdjustmentService correctionAdjustmentService,
        InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
        StockLedgerGateway stockLedgerGateway,
        InventoryRegistrationService inventoryRegistrationService,
        InventoryQueryService inventoryQueryService,
        AllocationService allocationService,
        InventoryMovementService inventoryMovementService,
        TransferWorkflowService transferWorkflowService,
        et.edu.dbu.iams.server.provisioning.ProvisionPolicyService provisionPolicyService,
        et.edu.dbu.iams.server.provisioning.ProvisionRequestService provisionRequestService,
        et.edu.dbu.iams.server.provisioning.ProvisionReservationAndFulfillmentService provisionReservationService,
        et.edu.dbu.iams.server.notification.NotificationService notificationService,
        et.edu.dbu.iams.server.audit.AuditLogQueryService auditLogQueryService,
        et.edu.dbu.iams.server.operations.OperationsService operationsService,
        et.edu.dbu.iams.server.reporting.ReportingService reportingService
) {
    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService,
            DepartmentService departmentService,
            LocationService locationService,
            AssetCategoryService assetCategoryService,
            AssetTypeService assetTypeService,
            AcquisitionService acquisitionService,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            CorrectionAdjustmentService correctionAdjustmentService,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            StockLedgerGateway stockLedgerGateway,
            InventoryRegistrationService inventoryRegistrationService,
            InventoryQueryService inventoryQueryService,
            AllocationService allocationService,
            InventoryMovementService inventoryMovementService,
            TransferWorkflowService transferWorkflowService,
            et.edu.dbu.iams.server.provisioning.ProvisionPolicyService provisionPolicyService,
            et.edu.dbu.iams.server.provisioning.ProvisionRequestService provisionRequestService,
            et.edu.dbu.iams.server.provisioning.ProvisionReservationAndFulfillmentService provisionReservationService
    ) {
        this(
                transactionManager, auditWriter, denialRecorder, authorizationService,
                sessionService, authenticationService, bootstrapService, policyRepository,
                userAccountService, accountLifecycleService, departmentService, locationService,
                assetCategoryService, assetTypeService, acquisitionService, acquisitionRegistrationGateway,
                correctionAdjustmentService, inventoryAssetLifecycleGateway, stockLedgerGateway,
                inventoryRegistrationService, inventoryQueryService, allocationService,
                inventoryMovementService, transferWorkflowService,
                provisionPolicyService, provisionRequestService, provisionReservationService,
                null, null, null, null
        );
    }
    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService,
            DepartmentService departmentService,
            LocationService locationService,
            AssetCategoryService assetCategoryService,
            AssetTypeService assetTypeService,
            AcquisitionService acquisitionService,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            CorrectionAdjustmentService correctionAdjustmentService,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            StockLedgerGateway stockLedgerGateway,
            InventoryRegistrationService inventoryRegistrationService,
            InventoryQueryService inventoryQueryService,
            AllocationService allocationService,
            InventoryMovementService inventoryMovementService,
            TransferWorkflowService transferWorkflowService
    ) {
        this(
                transactionManager, auditWriter, denialRecorder, authorizationService,
                sessionService, authenticationService, bootstrapService, policyRepository,
                userAccountService, accountLifecycleService, departmentService, locationService,
                assetCategoryService, assetTypeService, acquisitionService, acquisitionRegistrationGateway,
                correctionAdjustmentService, inventoryAssetLifecycleGateway, stockLedgerGateway,
                inventoryRegistrationService, inventoryQueryService, allocationService,
                inventoryMovementService, transferWorkflowService,
                null, null, null
        );
    }
    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService
    ) {
        this(
                transactionManager,
                auditWriter,
                denialRecorder,
                authorizationService,
                sessionService,
                authenticationService,
                bootstrapService,
                policyRepository,
                userAccountService,
                accountLifecycleService,
                new DepartmentService(transactionManager, new DepartmentRepository(), authorizationService, auditWriter, Clock.systemUTC()),
                new LocationService(transactionManager, new LocationRepository(), authorizationService, auditWriter, Clock.systemUTC())
        );
    }

    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService,
            DepartmentService departmentService,
            LocationService locationService
    ) {
        this(
                transactionManager,
                auditWriter,
                denialRecorder,
                authorizationService,
                sessionService,
                authenticationService,
                bootstrapService,
                policyRepository,
                userAccountService,
                accountLifecycleService,
                departmentService,
                locationService,
                new AssetCategoryService(
                        transactionManager, new AssetCategoryRepository(), authorizationService, auditWriter, Clock.systemUTC()),
                new AssetTypeService(
                        transactionManager, new AssetCategoryRepository(), new AssetTypeRepository(),
                        new DefaultAssetTypeInventoryReferenceQuery(), authorizationService, auditWriter, Clock.systemUTC()),
                new AcquisitionService(
                        transactionManager, new AssetTypeRepository(), new AcquisitionRepository(),
                        new CorrectionNoteRepository(), new FailClosedProvisionRequestLineDirectory(),
                        authorizationService, auditWriter, Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE)),
                new JdbcAcquisitionRegistrationGateway(
                        new AssetTypeRepository(), new AcquisitionRepository(), auditWriter, Clock.systemUTC()),
                new CorrectionAdjustmentService(
                        transactionManager, new AssetTypeRepository(), new AcquisitionRepository(),
                        new CorrectionNoteRepository(), authorizationService, auditWriter, Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE))
        );
    }

    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService,
            DepartmentService departmentService,
            LocationService locationService,
            AssetCategoryService assetCategoryService,
            AssetTypeService assetTypeService,
            AcquisitionService acquisitionService,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            CorrectionAdjustmentService correctionAdjustmentService
    ) {
        this(
                transactionManager,
                auditWriter,
                denialRecorder,
                authorizationService,
                sessionService,
                authenticationService,
                bootstrapService,
                policyRepository,
                userAccountService,
                accountLifecycleService,
                departmentService,
                locationService,
                assetCategoryService,
                assetTypeService,
                acquisitionService,
                acquisitionRegistrationGateway,
                correctionAdjustmentService,
                new JdbcInventoryAssetLifecycleGateway(
                        new IndividualAssetRepository(),
                        new LocationRepository(),
                        new UserAccountRepository(),
                        new DepartmentRepository()),
                new JdbcStockLedgerGateway(new QuantityStockRepository(), new LocationRepository()),
                new InventoryRegistrationService(
                        transactionManager, new AcquisitionRepository(), new LocationRepository(),
                        new IndividualAssetRepository(), new QuantityStockRepository(),
                        acquisitionRegistrationGateway, authorizationService, auditWriter, Clock.systemUTC(),
                        new AssetTypeRepository(),
                        new et.edu.dbu.iams.server.inventory.AssetTagSequenceRepository(),
                        System.getenv("IAMS_INSTITUTION_CODE")),
                new InventoryQueryService(
                        transactionManager, new IndividualAssetRepository(),
                        new QuantityStockRepository(), authorizationService),
                new AllocationService(
                        transactionManager,
                        new M05CodeSequenceRepository(),
                        new BulkAllocationRepository(),
                        new MovementHistoryRepository(),
                        new IndividualAssetRepository(),
                        new QuantityStockRepository(),
                        new JdbcInventoryAssetLifecycleGateway(
                                new IndividualAssetRepository(),
                                new LocationRepository(),
                                new UserAccountRepository(),
                                new DepartmentRepository(),
                                new AssetCategoryRepository(),
                                new AssetTypeRepository()),
                        new JdbcStockLedgerGateway(
                                new QuantityStockRepository(),
                                new LocationRepository(),
                                new UserAccountRepository(),
                                new AssetCategoryRepository(),
                                new AssetTypeRepository(),
                                new DepartmentRepository()),
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE)),
                new InventoryMovementService(
                        transactionManager,
                        new MovementHistoryRepository(),
                        new IndividualAssetRepository(),
                        new QuantityStockRepository(),
                        new JdbcInventoryAssetLifecycleGateway(
                                new IndividualAssetRepository(),
                                new LocationRepository(),
                                new UserAccountRepository(),
                                new DepartmentRepository(),
                                new AssetCategoryRepository(),
                                new AssetTypeRepository()),
                        new JdbcStockLedgerGateway(
                                new QuantityStockRepository(),
                                new LocationRepository(),
                                new UserAccountRepository(),
                                new AssetCategoryRepository(),
                                new AssetTypeRepository(),
                                new DepartmentRepository()),
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC()),
                new TransferWorkflowService(
                        transactionManager,
                        new M05CodeSequenceRepository(),
                        new AssetTransferRepository(),
                        new MovementHistoryRepository(),
                        new JdbcInventoryAssetLifecycleGateway(
                                new IndividualAssetRepository(),
                                new LocationRepository(),
                                new UserAccountRepository(),
                                new DepartmentRepository(),
                                new AssetCategoryRepository(),
                                new AssetTypeRepository()),
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE))
        );
    }

    public ServerServices(
            TransactionManager transactionManager,
            AuditWriter auditWriter,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authorizationService,
            SessionService sessionService,
            AuthenticationService authenticationService,
            BootstrapService bootstrapService,
            SystemPolicyRepository policyRepository,
            UserAccountService userAccountService,
            AccountLifecycleService accountLifecycleService,
            DepartmentService departmentService,
            LocationService locationService,
            AssetCategoryService assetCategoryService,
            AssetTypeService assetTypeService,
            AcquisitionService acquisitionService,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            CorrectionAdjustmentService correctionAdjustmentService,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            StockLedgerGateway stockLedgerGateway,
            InventoryRegistrationService inventoryRegistrationService,
            InventoryQueryService inventoryQueryService
    ) {
        this(
                transactionManager,
                auditWriter,
                denialRecorder,
                authorizationService,
                sessionService,
                authenticationService,
                bootstrapService,
                policyRepository,
                userAccountService,
                accountLifecycleService,
                departmentService,
                locationService,
                assetCategoryService,
                assetTypeService,
                acquisitionService,
                acquisitionRegistrationGateway,
                correctionAdjustmentService,
                inventoryAssetLifecycleGateway,
                stockLedgerGateway,
                inventoryRegistrationService,
                inventoryQueryService,
                new AllocationService(
                        transactionManager,
                        new M05CodeSequenceRepository(),
                        new BulkAllocationRepository(),
                        new MovementHistoryRepository(),
                        new IndividualAssetRepository(),
                        new QuantityStockRepository(),
                        inventoryAssetLifecycleGateway,
                        stockLedgerGateway,
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE)),
                new InventoryMovementService(
                        transactionManager,
                        new MovementHistoryRepository(),
                        new IndividualAssetRepository(),
                        new QuantityStockRepository(),
                        inventoryAssetLifecycleGateway,
                        stockLedgerGateway,
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC()),
                new TransferWorkflowService(
                        transactionManager,
                        new M05CodeSequenceRepository(),
                        new AssetTransferRepository(),
                        new MovementHistoryRepository(),
                        inventoryAssetLifecycleGateway,
                        new UserRoleRepository(),
                        new UserMembershipRepository(),
                        authorizationService,
                        auditWriter,
                        Clock.systemUTC(),
                        java.time.ZoneId.of(ServerConfig.DEFAULT_TIMEZONE))
        );
    }

    public static ServerServices createDefault(ServerConfig config, DatabaseManager dbManager) {
        return create(
                config,
                dbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                new JdbcActiveCustodyQuery(),
                new JdbcM05DepartmentCustodyReferenceQuery(),
                new JdbcDispatchedTransferCustodyQuery(),
                new JdbcM05DeactivationTransferGuard(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new et.edu.dbu.iams.server.provisioning.JdbcProvisionRequestLineDirectory(
                        new et.edu.dbu.iams.server.provisioning.ProvisionRepository()),
                new JdbcLocationInventoryReferenceQuery(),
                new et.edu.dbu.iams.server.provisioning.CompositeDepartmentInventoryReferenceQuery(
                        new JdbcM05DepartmentInventoryReferenceQuery()),
                new JdbcM05MandatoryCustodianChangeGuardQuery(),
                Clock.systemUTC()
        );
    }

    public static ServerServices create(
            ServerConfig config,
            DatabaseManager dbManager,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            Clock clock
    ) {
        return create(
                config,
                dbManager,
                departmentDirectory,
                categoryDirectory,
                activeCustodyQuery,
                openWorkflowAssignmentGateway,
                escalationQueueGateway,
                new DefaultAssetTypeInventoryReferenceQuery(),
                new FailClosedProvisionRequestLineDirectory(),
                new DefaultLocationInventoryReferenceQuery(),
                clock
        );
    }

    public static ServerServices create(
            ServerConfig config,
            DatabaseManager dbManager,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            AssetTypeInventoryReferenceQuery assetTypeInventoryReferenceQuery,
            ProvisionRequestLineDirectory provisionRequestLineDirectory,
            Clock clock
    ) {
        return create(
                config,
                dbManager,
                departmentDirectory,
                categoryDirectory,
                activeCustodyQuery,
                openWorkflowAssignmentGateway,
                escalationQueueGateway,
                assetTypeInventoryReferenceQuery,
                provisionRequestLineDirectory,
                new DefaultLocationInventoryReferenceQuery(),
                clock
        );
    }

    public static ServerServices create(
            ServerConfig config,
            DatabaseManager dbManager,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            AssetTypeInventoryReferenceQuery assetTypeInventoryReferenceQuery,
            ProvisionRequestLineDirectory provisionRequestLineDirectory,
            LocationInventoryReferenceQuery locationInventoryReferenceQuery,
            Clock clock
    ) {
        DefaultDispatchedTransferCustodyQuery defaultDispatchedQuery = new DefaultDispatchedTransferCustodyQuery();
        return create(
                config,
                dbManager,
                departmentDirectory,
                categoryDirectory,
                activeCustodyQuery,
                new DefaultDepartmentCustodyReferenceQuery(),
                defaultDispatchedQuery,
                new PreM05DeactivationTransferGuard(
                        defaultDispatchedQuery,
                        openWorkflowAssignmentGateway instanceof FailClosedOpenWorkflowAssignmentGateway),
                openWorkflowAssignmentGateway,
                escalationQueueGateway,
                assetTypeInventoryReferenceQuery,
                provisionRequestLineDirectory,
                locationInventoryReferenceQuery,
                new DefaultDepartmentInventoryReferenceQuery(),
                new DefaultMandatoryCustodianChangeGuardQuery(),
                clock
        );
    }

    public static ServerServices create(
            ServerConfig config,
            DatabaseManager dbManager,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            DepartmentCustodyReferenceQuery departmentCustodyReferenceQuery,
            DispatchedTransferCustodyQuery dispatchedTransferCustodyQuery,
            DeactivationTransferGuard deactivationTransferGuard,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            AssetTypeInventoryReferenceQuery assetTypeInventoryReferenceQuery,
            ProvisionRequestLineDirectory provisionRequestLineDirectory,
            LocationInventoryReferenceQuery locationInventoryReferenceQuery,
            DepartmentInventoryReferenceQuery departmentInventoryReferenceQuery,
            MandatoryCustodianChangeGuardQuery mandatoryCustodianChangeGuardQuery,
            Clock clock
    ) {
        TransactionManager txManager = new TransactionManager(dbManager.getDataSource());
        AuditWriter auditWriter = new JdbcAuditWriter();
        AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(txManager, auditWriter);
        AuthorizationService authorizationService = new AuthorizationService(denialRecorder);

        UserAccountRepository accountRepository = new UserAccountRepository();
        UserCredentialRepository credentialRepository = new UserCredentialRepository();
        UserAffiliationRepository affiliationRepository = new UserAffiliationRepository();
        UserRoleRepository roleRepository = new UserRoleRepository();
        UserMembershipRepository membershipRepository = new UserMembershipRepository();
        UserInventoryScopeRepository scopeRepository = new UserInventoryScopeRepository();
        SessionRepository sessionRepository = new SessionRepository();
        BootstrapRepository bootstrapRepository = new BootstrapRepository();
        SystemPolicyRepository policyRepository = new SystemPolicyRepository();

        PasswordHasher passwordHasher = new PasswordHasher();
        PasswordPolicyValidator passwordPolicyValidator = new PasswordPolicyValidator(config.passwordMinLength());
        SessionTokenGenerator tokenGenerator = new SessionTokenGenerator();
        LoginThrottle loginThrottle = new LoginThrottle(
                LoginThrottle.DEFAULT_MAX_CONSECUTIVE_FAILURES,
                LoginThrottle.DEFAULT_COOLDOWN_DURATION,
                clock
        );

        SessionService sessionService = new SessionService(
                txManager,
                sessionRepository,
                policyRepository,
                roleRepository,
                affiliationRepository,
                membershipRepository,
                scopeRepository,
                auditWriter,
                authorizationService,
                tokenGenerator,
                clock
        );

        AuthenticationService authenticationService = new AuthenticationService(
                txManager,
                accountRepository,
                credentialRepository,
                sessionRepository,
                sessionService,
                passwordHasher,
                passwordPolicyValidator,
                loginThrottle,
                auditWriter,
                denialRecorder,
                clock
        );

        BootstrapService bootstrapService = new BootstrapService(
                txManager,
                bootstrapRepository,
                accountRepository,
                credentialRepository,
                affiliationRepository,
                roleRepository,
                passwordHasher,
                passwordPolicyValidator,
                tokenGenerator,
                auditWriter,
                denialRecorder,
                clock
        );

        UserAccountService userAccountService = new UserAccountService(
                txManager,
                accountRepository,
                credentialRepository,
                affiliationRepository,
                roleRepository,
                membershipRepository,
                scopeRepository,
                departmentDirectory,
                categoryDirectory,
                activeCustodyQuery,
                departmentCustodyReferenceQuery,
                dispatchedTransferCustodyQuery,
                passwordHasher,
                passwordPolicyValidator,
                authorizationService,
                auditWriter,
                clock
        );

        AccountLifecycleService accountLifecycleService = new AccountLifecycleService(
                txManager,
                accountRepository,
                credentialRepository,
                affiliationRepository,
                roleRepository,
                membershipRepository,
                userAccountService,
                departmentDirectory,
                activeCustodyQuery,
                deactivationTransferGuard,
                openWorkflowAssignmentGateway,
                escalationQueueGateway,
                sessionService,
                passwordHasher,
                passwordPolicyValidator,
                authorizationService,
                auditWriter,
                clock
        );

        DepartmentRepository departmentRepository = new DepartmentRepository();
        LocationRepository locationRepository = new LocationRepository();
        DepartmentService departmentService = new DepartmentService(
                txManager,
                departmentRepository,
                departmentInventoryReferenceQuery,
                authorizationService,
                auditWriter,
                clock
        );
        LocationService locationService = new LocationService(
                txManager,
                locationRepository,
                locationInventoryReferenceQuery,
                accountRepository,
                roleRepository,
                authorizationService,
                auditWriter,
                clock
        );

        AssetCategoryRepository assetCategoryRepository = new AssetCategoryRepository();
        AssetTypeRepository assetTypeRepository = new AssetTypeRepository();
        AssetCategoryService assetCategoryService = new AssetCategoryService(
                txManager,
                assetCategoryRepository,
                authorizationService,
                auditWriter,
                clock
        );
        AssetTypeService assetTypeService = new AssetTypeService(
                txManager,
                assetCategoryRepository,
                assetTypeRepository,
                assetTypeInventoryReferenceQuery,
                mandatoryCustodianChangeGuardQuery,
                authorizationService,
                auditWriter,
                clock
        );
        AcquisitionRepository acquisitionRepository = new AcquisitionRepository();
        CorrectionNoteRepository correctionNoteRepository = new CorrectionNoteRepository();
        AcquisitionService acquisitionService = new AcquisitionService(
                txManager,
                assetTypeRepository,
                acquisitionRepository,
                correctionNoteRepository,
                provisionRequestLineDirectory,
                authorizationService,
                auditWriter,
                clock,
                config.institutionalTimezone()
        );
        AcquisitionRegistrationGateway acquisitionRegistrationGateway = new JdbcAcquisitionRegistrationGateway(
                assetTypeRepository,
                acquisitionRepository,
                auditWriter,
                clock
        );
        CorrectionAdjustmentService correctionAdjustmentService = new CorrectionAdjustmentService(
                txManager,
                assetTypeRepository,
                acquisitionRepository,
                correctionNoteRepository,
                authorizationService,
                auditWriter,
                clock,
                config.institutionalTimezone()
        );

        IndividualAssetRepository individualAssetRepository = new IndividualAssetRepository();
        QuantityStockRepository quantityStockRepository = new QuantityStockRepository();
        InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway =
                new JdbcInventoryAssetLifecycleGateway(
                        individualAssetRepository,
                        locationRepository,
                        accountRepository,
                        departmentRepository,
                        assetCategoryRepository,
                        assetTypeRepository);
        StockLedgerGateway stockLedgerGateway =
                new JdbcStockLedgerGateway(
                        quantityStockRepository,
                        locationRepository,
                        accountRepository,
                        assetCategoryRepository,
                        assetTypeRepository,
                        departmentRepository);
        InventoryRegistrationService inventoryRegistrationService = new InventoryRegistrationService(
                txManager,
                acquisitionRepository,
                locationRepository,
                individualAssetRepository,
                quantityStockRepository,
                acquisitionRegistrationGateway,
                authorizationService,
                auditWriter,
                clock,
                assetTypeRepository,
                new et.edu.dbu.iams.server.inventory.AssetTagSequenceRepository(),
                System.getenv("IAMS_INSTITUTION_CODE")
        );
        InventoryQueryService inventoryQueryService = new InventoryQueryService(
                txManager,
                individualAssetRepository,
                quantityStockRepository,
                authorizationService
        );

        M05CodeSequenceRepository m05CodeSequenceRepository = new M05CodeSequenceRepository();
        BulkAllocationRepository bulkAllocationRepository = new BulkAllocationRepository();
        MovementHistoryRepository movementHistoryRepository = new MovementHistoryRepository();
        AssetTransferRepository assetTransferRepository = new AssetTransferRepository();
        AllocationService allocationService = new AllocationService(
                txManager,
                m05CodeSequenceRepository,
                bulkAllocationRepository,
                movementHistoryRepository,
                individualAssetRepository,
                quantityStockRepository,
                inventoryAssetLifecycleGateway,
                stockLedgerGateway,
                roleRepository,
                membershipRepository,
                authorizationService,
                auditWriter,
                clock,
                config.institutionalTimezone()
        );
        InventoryMovementService inventoryMovementService = new InventoryMovementService(
                txManager,
                movementHistoryRepository,
                individualAssetRepository,
                quantityStockRepository,
                inventoryAssetLifecycleGateway,
                stockLedgerGateway,
                roleRepository,
                membershipRepository,
                authorizationService,
                auditWriter,
                clock
        );
        TransferWorkflowService transferWorkflowService = new TransferWorkflowService(
                txManager,
                m05CodeSequenceRepository,
                assetTransferRepository,
                movementHistoryRepository,
                inventoryAssetLifecycleGateway,
                roleRepository,
                membershipRepository,
                authorizationService,
                auditWriter,
                clock,
                config.institutionalTimezone()
        );

        // Wire M06 Resource Provisioning & Fulfillment services + deactivation guard
        boolean m06Enabled = !(provisionRequestLineDirectory instanceof FailClosedProvisionRequestLineDirectory);
        et.edu.dbu.iams.server.provisioning.ProvisionPolicyService provisionPolicyService = null;
        et.edu.dbu.iams.server.provisioning.ProvisionRequestService provisionRequestService = null;
        et.edu.dbu.iams.server.provisioning.ProvisionReservationAndFulfillmentService provisionReservationService = null;
        if (m06Enabled) {
            et.edu.dbu.iams.server.provisioning.JdbcM06DeactivationProvisionGuard m06Guard =
                    new et.edu.dbu.iams.server.provisioning.JdbcM06DeactivationProvisionGuard();
            userAccountService.setProvisionDeactivationGuard(m06Guard);
            accountLifecycleService.setProvisionDeactivationGuard(m06Guard);
            et.edu.dbu.iams.server.provisioning.M06CodeSequenceRepository m06SeqRepo =
                    new et.edu.dbu.iams.server.provisioning.M06CodeSequenceRepository();
            et.edu.dbu.iams.server.provisioning.ProvisionPolicyRepository m06PolicyRepo =
                    new et.edu.dbu.iams.server.provisioning.ProvisionPolicyRepository();
            et.edu.dbu.iams.server.provisioning.ProvisionRepository m06Repo =
                    new et.edu.dbu.iams.server.provisioning.ProvisionRepository();
            et.edu.dbu.iams.server.movement.JdbcProvisionFulfillmentGateway fulfillmentGateway =
                    new et.edu.dbu.iams.server.movement.JdbcProvisionFulfillmentGateway(
                            m05CodeSequenceRepository, bulkAllocationRepository,
                            movementHistoryRepository, config.institutionalTimezone());
            provisionPolicyService = new et.edu.dbu.iams.server.provisioning.ProvisionPolicyService(
                    txManager, m06PolicyRepo, assetCategoryRepository, authorizationService, auditWriter, clock);
            provisionRequestService = new et.edu.dbu.iams.server.provisioning.ProvisionRequestService(
                    txManager, m06SeqRepo, m06Repo, accountRepository, roleRepository, membershipRepository,
                    scopeRepository, departmentRepository, assetTypeRepository, assetTypeService,
                    inventoryAssetLifecycleGateway, stockLedgerGateway, authorizationService, auditWriter,
                    clock, config.institutionalTimezone());
            provisionReservationService = new et.edu.dbu.iams.server.provisioning.ProvisionReservationAndFulfillmentService(
                    txManager, m06SeqRepo, m06PolicyRepo, m06Repo, inventoryAssetLifecycleGateway,
                    stockLedgerGateway, fulfillmentGateway, accountRepository, roleRepository,
                    membershipRepository, departmentRepository, authorizationService, auditWriter,
                    clock, config.institutionalTimezone());
            et.edu.dbu.iams.server.notification.JdbcNotificationPublisher publisher =
                    new et.edu.dbu.iams.server.notification.JdbcNotificationPublisher();
            provisionRequestService.setNotificationPublisher(publisher);
            provisionReservationService.setNotificationPublisher(publisher);
            correctionAdjustmentService.setNotificationPublisher(publisher);
        }

        et.edu.dbu.iams.server.notification.NotificationService notificationService =
                new et.edu.dbu.iams.server.notification.NotificationService(txManager, clock);
        et.edu.dbu.iams.server.audit.AuditLogQueryService auditLogQueryService =
                new et.edu.dbu.iams.server.audit.AuditLogQueryService(txManager, authorizationService);
        et.edu.dbu.iams.server.operations.OperationsService operationsService =
                new et.edu.dbu.iams.server.operations.OperationsService(
                        txManager, individualAssetRepository, quantityStockRepository,
                        inventoryAssetLifecycleGateway, stockLedgerGateway, roleRepository,
                        authorizationService, auditWriter, clock, config.institutionalTimezone());
        et.edu.dbu.iams.server.notification.JdbcNotificationPublisher sharedPublisher =
                new et.edu.dbu.iams.server.notification.JdbcNotificationPublisher();
        operationsService.setNotificationPublisher(sharedPublisher);
        transferWorkflowService.setNotificationPublisher(sharedPublisher);
        et.edu.dbu.iams.server.reporting.ReportingService reportingService =
                new et.edu.dbu.iams.server.reporting.ReportingService(txManager);

        return new ServerServices(
                txManager,
                auditWriter,
                denialRecorder,
                authorizationService,
                sessionService,
                authenticationService,
                bootstrapService,
                policyRepository,
                userAccountService,
                accountLifecycleService,
                departmentService,
                locationService,
                assetCategoryService,
                assetTypeService,
                acquisitionService,
                acquisitionRegistrationGateway,
                correctionAdjustmentService,
                inventoryAssetLifecycleGateway,
                stockLedgerGateway,
                inventoryRegistrationService,
                inventoryQueryService,
                allocationService,
                inventoryMovementService,
                transferWorkflowService,
                provisionPolicyService,
                provisionRequestService,
                provisionReservationService,
                notificationService,
                auditLogQueryService,
                operationsService,
                reportingService
        );
    }
}
