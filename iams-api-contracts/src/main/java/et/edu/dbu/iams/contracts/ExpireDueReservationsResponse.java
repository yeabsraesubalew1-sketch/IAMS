package et.edu.dbu.iams.contracts;

public record ExpireDueReservationsResponse(
        int scannedCount,
        int expiredCount,
        int skippedCount,
        int failedCount,
        int releasedUnitsTotal
) {
}
