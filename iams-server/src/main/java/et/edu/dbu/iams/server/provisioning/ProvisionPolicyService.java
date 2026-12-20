package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ProvisionPoliciesResponse;
import et.edu.dbu.iams.contracts.UpdateCategoryProvisionPolicyRequest;
import et.edu.dbu.iams.contracts.UpdateGlobalProvisionPolicyRequest;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRecord;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRepository;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ProvisionPolicyService {

    private final TransactionManager transactionManager;
    private final ProvisionPolicyRepository policyRepository;
    private final AssetCategoryRepository categoryRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public ProvisionPolicyService(
            TransactionManager transactionManager,
            ProvisionPolicyRepository policyRepository,
            AssetCategoryRepository categoryRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.policyRepository = Objects.requireNonNull(policyRepository);
        this.categoryRepository = Objects.requireNonNull(categoryRepository);
        this.authorizationService = Objects.requireNonNull(authorizationService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
    }

    public ProvisionPoliciesResponse getPolicies(AuthenticatedPrincipal principal, String requestId) {
        authorizationService.requireAuthorized(
                principal, Permission.ORG_POLICY_READ, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "PROVISION_POLICY", "GLOBAL", requestId);
        return transactionManager.executeInTransaction(conn -> {
            ProvisionPoliciesResponse.GlobalProvisionPolicyDto global = policyRepository.getGlobal(conn, false);
            List<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> overrides =
                    policyRepository.listCategoryOverrides(conn, global);
            return new ProvisionPoliciesResponse(global, overrides);
        });
    }

    public ProvisionPoliciesResponse.GlobalProvisionPolicyDto updateGlobal(
            AuthenticatedPrincipal principal,
            UpdateGlobalProvisionPolicyRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal, Permission.ORG_POLICY_MANAGE, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "PROVISION_POLICY", "GLOBAL", requestId);
        if (request == null) {
            throw ApiException.malformedJson("Global provision policy payload is required.");
        }
        validateRange(request.defaultReservationDays(), 1, 30, "defaultReservationDays");
        validateRange(request.maxReservationExtensions(), 0, 5, "maxReservationExtensions");
        validateRange(request.maxExtensionDays(), 1, 30, "maxExtensionDays");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionPoliciesResponse.GlobalProvisionPolicyDto before = policyRepository.getGlobal(conn, true);
            policyRepository.updateGlobal(
                    conn, request.defaultReservationDays(), request.maxReservationExtensions(),
                    request.maxExtensionDays(), principal.userId(), now);
            auditWriter.append(conn, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("PROVISION_POLICY_GLOBAL_UPDATED")
                    .targetEntityType("PROVISION_POLICY")
                    .targetEntityId("GLOBAL")
                    .beforeSummary(Map.of(
                            "defaultReservationDays", before.defaultReservationDays(),
                            "maxReservationExtensions", before.maxReservationExtensions(),
                            "maxExtensionDays", before.maxExtensionDays()))
                    .afterSummary(Map.of(
                            "defaultReservationDays", request.defaultReservationDays(),
                            "maxReservationExtensions", request.maxReservationExtensions(),
                            "maxExtensionDays", request.maxExtensionDays()))
                    .reason("Updated global provisioning reservation policy")
                    .requestId(requestId)
                    .build());
            return policyRepository.getGlobal(conn, false);
        });
    }

    public ProvisionPoliciesResponse.CategoryProvisionPolicyDto updateCategoryOverride(
            AuthenticatedPrincipal principal,
            long categoryId,
            UpdateCategoryProvisionPolicyRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal, Permission.ORG_POLICY_MANAGE, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "PROVISION_POLICY_OVERRIDE", String.valueOf(categoryId), requestId);
        if (request == null) {
            throw ApiException.malformedJson("Category provision policy override payload is required.");
        }
        if (request.defaultReservationDays() != null) {
            validateRange(request.defaultReservationDays(), 1, 30, "defaultReservationDays");
        }
        if (request.maxReservationExtensions() != null) {
            validateRange(request.maxReservationExtensions(), 0, 5, "maxReservationExtensions");
        }
        if (request.maxExtensionDays() != null) {
            validateRange(request.maxExtensionDays(), 1, 30, "maxExtensionDays");
        }
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            AssetCategoryRecord category = categoryRepository.lockByIdForUpdate(conn, categoryId)
                    .orElseThrow(() -> ApiException.notFound("Asset category not found."));
            policyRepository.upsertCategoryOverride(
                    conn, categoryId, request.defaultReservationDays(),
                    request.maxReservationExtensions(), request.maxExtensionDays(),
                    principal.userId(), now);
            ProvisionPoliciesResponse.GlobalProvisionPolicyDto global = policyRepository.getGlobal(conn, true);
            auditWriter.append(conn, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("PROVISION_POLICY_CATEGORY_UPDATED")
                    .targetEntityType("PROVISION_POLICY_OVERRIDE")
                    .targetEntityId(String.valueOf(categoryId))
                    .afterSummary(Map.of(
                            "categoryId", categoryId,
                            "categoryName", category.name(),
                            "defaultReservationDays", request.defaultReservationDays() != null ? request.defaultReservationDays() : "GLOBAL",
                            "maxReservationExtensions", request.maxReservationExtensions() != null ? request.maxReservationExtensions() : "GLOBAL",
                            "maxExtensionDays", request.maxExtensionDays() != null ? request.maxExtensionDays() : "GLOBAL"))
                    .reason("Updated category provisioning reservation policy override")
                    .requestId(requestId)
                    .build());
            return new ProvisionPoliciesResponse.CategoryProvisionPolicyDto(
                    categoryId,
                    category.name(),
                    request.defaultReservationDays(),
                    request.maxReservationExtensions(),
                    request.maxExtensionDays(),
                    request.defaultReservationDays() != null ? request.defaultReservationDays() : global.defaultReservationDays(),
                    request.maxReservationExtensions() != null ? request.maxReservationExtensions() : global.maxReservationExtensions(),
                    request.maxExtensionDays() != null ? request.maxExtensionDays() : global.maxExtensionDays(),
                    now
            );
        });
    }

    private static void validateRange(int value, int min, int max, String field) {
        if (value < min || value > max) {
            throw ApiException.validation(
                    field + " must be between " + min + " and " + max + ".", Map.of("field", field));
        }
    }
}
