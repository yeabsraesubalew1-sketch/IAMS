package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.DefaultDepartmentInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DepartmentInventoryReferenceQuery;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Transactional domain service managing flat institutional departments with
 * server-side RBAC enforcement and append-only business auditing.
 */
public class DepartmentService {

    private static final String TARGET_ENTITY_TYPE = "DEPARTMENT";

    private final TransactionManager transactionManager;
    private final DepartmentRepository departmentRepository;
    private final DepartmentInventoryReferenceQuery inventoryReferenceQuery;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public DepartmentService(
            TransactionManager transactionManager,
            DepartmentRepository departmentRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this(
                transactionManager,
                departmentRepository,
                new DefaultDepartmentInventoryReferenceQuery(),
                authorizationService,
                auditWriter,
                clock
        );
    }

    public DepartmentService(
            TransactionManager transactionManager,
            DepartmentRepository departmentRepository,
            DepartmentInventoryReferenceQuery inventoryReferenceQuery,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.departmentRepository = Objects.requireNonNull(departmentRepository, "departmentRepository must not be null");
        this.inventoryReferenceQuery = Objects.requireNonNull(inventoryReferenceQuery, "inventoryReferenceQuery must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public DepartmentListResponse listDepartments(
            AuthenticatedPrincipal principal,
            String searchQuery,
            OrganizationStatus statusFilter,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "LIST",
                requestId
        );

        return transactionManager.executeInTransaction(connection -> {
            List<DepartmentDto> items = departmentRepository.list(connection, searchQuery, statusFilter).stream()
                    .map(DepartmentRecord::toDto)
                    .toList();
            return new DepartmentListResponse(items);
        });
    }

    public DepartmentDto getDepartment(
            AuthenticatedPrincipal principal,
            long departmentId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(departmentId),
                requestId
        );
        validatePositiveId(departmentId, "departmentId");

        return transactionManager.executeInTransaction(connection ->
                departmentRepository.findById(connection, departmentId)
                        .map(DepartmentRecord::toDto)
                        .orElseThrow(() -> ApiException.notFound("Department not found."))
        );
    }

    public DepartmentDto createDepartment(
            AuthenticatedPrincipal principal,
            CreateDepartmentRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Department creation payload is required.");
        }

        String code = OrganizationNormalizer.normalizeRequiredCode(request.code(), "code");
        String name = OrganizationNormalizer.normalizeRequiredName(request.name(), "name");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            DepartmentRecord created = departmentRepository.insert(connection, code, name, now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("DEPARTMENT_CREATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(created.departmentId()))
                    .afterSummary(summaryMap(created))
                    .reason("Department created")
                    .requestId(requestId)
                    .build());
            return created.toDto();
        });
    }

    public DepartmentDto updateDepartment(
            AuthenticatedPrincipal principal,
            long departmentId,
            UpdateDepartmentRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(departmentId),
                requestId
        );
        validatePositiveId(departmentId, "departmentId");
        if (request == null) {
            throw ApiException.malformedJson("Department update payload is required.");
        }

        String validatedCode = request.isCodePresent()
                ? OrganizationNormalizer.normalizeRequiredCode(request.code(), "code")
                : null;
        String validatedName = request.isNamePresent()
                ? OrganizationNormalizer.normalizeRequiredName(request.name(), "name")
                : null;
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            DepartmentRecord existing = departmentRepository.lockByIdForUpdate(connection, departmentId)
                    .orElseThrow(() -> ApiException.notFound("Department not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Archived departments cannot be updated.");
            }

            String targetCode = request.isCodePresent() ? validatedCode : existing.code();
            String targetName = request.isNamePresent() ? validatedName : existing.name();
            if (Objects.equals(existing.code(), targetCode) && Objects.equals(existing.name(), targetName)) {
                return existing.toDto();
            }

            DepartmentRecord updated = departmentRepository.update(connection, departmentId, targetCode, targetName, now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("DEPARTMENT_UPDATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(departmentId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(updated))
                    .reason("Department updated")
                    .requestId(requestId)
                    .build());
            return updated.toDto();
        });
    }

    public DepartmentDto archiveDepartment(
            AuthenticatedPrincipal principal,
            long departmentId,
            String reason,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(departmentId),
                requestId
        );
        validatePositiveId(departmentId, "departmentId");

        String normalizedReason = OrganizationNormalizer.normalizeOptionalReason(reason, "Department archived");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            DepartmentRecord existing = departmentRepository.lockByIdForUpdate(connection, departmentId)
                    .orElseThrow(() -> ApiException.notFound("Department not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Department is already archived.");
            }
            if (inventoryReferenceQuery.hasActiveInventoryOrOpenWorkflows(connection, departmentId)) {
                throw ApiException.conflict(
                        "Cannot archive department while active inventory or open transfer workflows reference it.");
            }

            DepartmentRecord archived = departmentRepository.archive(connection, departmentId, now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("DEPARTMENT_ARCHIVED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(departmentId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(archived))
                    .reason(normalizedReason)
                    .requestId(requestId)
                    .build());
            return archived.toDto();
        });
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }

    private static Map<String, Object> summaryMap(DepartmentRecord record) {
        return Map.of(
                "departmentId", record.departmentId(),
                "code", record.code(),
                "name", record.name(),
                "status", record.status().name()
        );
    }
}
