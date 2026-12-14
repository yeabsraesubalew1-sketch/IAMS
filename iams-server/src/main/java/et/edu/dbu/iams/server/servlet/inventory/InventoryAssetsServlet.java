package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * Resource servlet routing {@code /api/v1/inventory/assets} and {@code /api/v1/inventory/assets/{assetId}}.
 */
public class InventoryAssetsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/assets");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            Long departmentId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("departmentId"), "departmentId");
            Long categoryId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("categoryId"), "categoryId");
            Long assetTypeId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("assetTypeId"), "assetTypeId");
            Long locationId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("locationId"), "locationId");
            Long custodianUserId = InventoryServletParams.parseOptionalPositiveId(
                    req.getParameter("custodianUserId"), "custodianUserId");
            boolean centralPoolOnly = InventoryServletParams.parseOptionalBoolean(
                    req.getParameter("centralPoolOnly"), "centralPoolOnly");
            OperationalState operationalState = parseEnum(
                    req.getParameter("operationalState"), OperationalState.class, "operationalState");
            AssetCondition condition = parseEnum(req.getParameter("condition"), AssetCondition.class, "condition");
            AllocationState allocationState = parseEnum(
                    req.getParameter("allocationState"), AllocationState.class, "allocationState");
            VerificationState verificationState = parseEnum(
                    req.getParameter("verificationState"), VerificationState.class, "verificationState");
            Boolean reviewerHoldActive = InventoryServletParams.parseOptionalNullableBoolean(
                    req.getParameter("reviewerHoldActive"), "reviewerHoldActive");
            String assetTag = req.getParameter("assetTag");
            String serialNumber = req.getParameter("serialNumber");
            Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
            Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");

            IndividualAssetRepository.SearchCriteria criteria = new IndividualAssetRepository.SearchCriteria(
                    departmentId, categoryId, assetTypeId, locationId, custodianUserId, centralPoolOnly,
                    operationalState, condition, allocationState, verificationState, reviewerHoldActive,
                    assetTag, serialNumber
            );
            IndividualAssetListResponse result = services.inventoryQueryService().listIndividualAssets(
                    principal, criteria, page, size, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, result);
            return;
        }

        if (segments.length == 1) {
            long assetId = ServletSupport.parsePositiveId(segments[0], "assetId");
            IndividualAssetDto detail = services.inventoryQueryService()
                    .getIndividualAsset(principal, assetId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        throw ApiException.notFound("The requested inventory asset resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/assets");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            RegisterIndividualAssetsRequest payload = readJson(req, RegisterIndividualAssetsRequest.class);
            RegisterIndividualAssetsResponse created = services.inventoryRegistrationService()
                    .registerIndividualAssets(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (segments.length == 1) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested inventory asset resource does not exist.");
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumType, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid " + field + " value.", Map.of("field", field, "value", raw));
        }
    }
}
