package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class OperationsContracts {

    private OperationsContracts() {
    }

    public record IncidentDto(
            long incidentId, String incidentCode, long assetId, String assetTag,
            String incidentType, LocalDate incidentDate, Long locationId,
            String description, String externalRef, String status,
            boolean reviewerHoldPlaced, String resolutionNotes,
            long reportedByUserId, String reportedByName,
            Long reviewedByUserId, Instant reviewedAtUtc, Instant closedAtUtc,
            long version, Instant createdAtUtc
    ) {
    }

    public record CreateIncidentRequest(
            long assetId, String incidentType, LocalDate incidentDate,
            Long locationId, String description, String externalRef
    ) {
    }

    public record IncidentActionRequest(
            long expectedVersion, String action, String reason
    ) {
    }

    public record MaintenanceTaskDto(
            long taskId, String taskCode, long assetId, String assetTag, Long incidentId,
            String status, String title, String problemDescription,
            Long assignedTechUserId, String assignedTechName,
            LocalDate scheduledDate, String workNotes, BigDecimal partsCost,
            String outcome, AssetCondition updatedCondition,
            long createdByUserId, Long verifiedByUserId,
            Instant startedAtUtc, Instant completedAtUtc, String cancelReason,
            long version, Instant createdAtUtc
    ) {
    }

    public record CreateMaintenanceTaskRequest(
            long assetId, Long incidentId, String title, String problemDescription,
            Long assignedTechUserId, LocalDate scheduledDate
    ) {
    }

    public record MaintenanceActionRequest(
            long expectedVersion, String action, Long assignedTechUserId, LocalDate scheduledDate,
            String workNotes, BigDecimal partsCost, String outcome,
            AssetCondition updatedCondition, String reason
    ) {
    }

    public record DisposalRecordDto(
            long disposalId, String disposalCode, String targetKind,
            Long assetId, String assetTag, Long stockBucketId, int disposalQuantity,
            String disposalReason, String disposalMethod, BigDecimal recoveryValue, String currency,
            String notes, String status,
            long proposedByUserId, String proposedByName,
            Long approvedByUserId, String approvedByName, Instant approvedAtUtc,
            String decisionNotes, Long completedByUserId, Instant completedAtUtc,
            String completionNotes, long version, Instant createdAtUtc
    ) {
    }

    public record CreateDisposalRequest(
            String targetKind, Long assetId, Long stockBucketId, int disposalQuantity,
            String disposalReason, String disposalMethod, BigDecimal recoveryValue,
            String currency, String notes
    ) {
    }

    public record DisposalActionRequest(
            long expectedVersion, String action, String notes
    ) {
    }

    public record IncidentListResponse(List<IncidentDto> items) {
        public IncidentListResponse { items = items == null ? List.of() : List.copyOf(items); }
    }

    public record MaintenanceListResponse(List<MaintenanceTaskDto> items) {
        public MaintenanceListResponse { items = items == null ? List.of() : List.copyOf(items); }
    }

    public record DisposalListResponse(List<DisposalRecordDto> items) {
        public DisposalListResponse { items = items == null ? List.of() : List.copyOf(items); }
    }

    public record DashboardSummaryResponse(
            long totalIndividualAssets,
            long inServiceAssets,
            long underMaintenanceAssets,
            long retiredAssets,
            long reviewerHoldAssets,
            long allocatedAssets,
            long centralPoolAvailableAssets,
            long totalStockOnHand,
            long totalStockReserved,
            long openProvisionRequests,
            long activeReservations,
            long openIncidents,
            long openMaintenanceTasks,
            long pendingDisposals,
            long unreadNotifications,
            List<CategoryCountItem> assetsByCategory,
            List<DepartmentCountItem> assetsByDepartment
    ) {
        public record CategoryCountItem(String categoryName, long count) {
        }
        public record DepartmentCountItem(String departmentName, long count) {
        }
    }
}
