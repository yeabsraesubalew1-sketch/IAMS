package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ExpireDueReservationsResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight JDK 21 daemon scheduler invoking {@link ProvisionReservationAndFulfillmentService#expireDueReservations}
 * every 15 minutes (configurable). Never crashes on transient database errors and shuts down cleanly
 * before {@code DatabaseManager.close()}.
 */
public final class ReservationExpiryScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryScheduler.class);

    private final ProvisionReservationAndFulfillmentService service;
    private final long intervalMinutes;
    private final int batchSize;
    private ScheduledExecutorService executor;

    public ReservationExpiryScheduler(
            ProvisionReservationAndFulfillmentService service,
            long intervalMinutes,
            int batchSize
    ) {
        this.service = service;
        this.intervalMinutes = Math.max(1L, intervalMinutes);
        this.batchSize = Math.max(1, batchSize);
    }

    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "iams-provision-expiry-scheduler");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::runSafely, intervalMinutes, intervalMinutes, TimeUnit.MINUTES);
        log.info("Started M06 reservation expiry scheduler (interval={} min, batchSize={}).", intervalMinutes, batchSize);
    }

    private void runSafely() {
        String corrId = "sched-expiry-" + UUID.randomUUID();
        try {
            ExpireDueReservationsResponse result = service.expireDueReservations(batchSize, corrId);
            if (result.scannedCount() > 0) {
                log.info("Reservation expiry tick [{}]: scanned={}, expired={}, skipped={}, failed={}, releasedUnits={}",
                        corrId, result.scannedCount(), result.expiredCount(), result.skippedCount(),
                        result.failedCount(), result.releasedUnitsTotal());
            }
        } catch (Throwable ex) {
            log.warn("Reservation expiry scheduler tick failed safely [{}]: {}", corrId, ex.getMessage());
        }
    }

    @Override
    public synchronized void close() {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        executor = null;
        log.info("Stopped M06 reservation expiry scheduler.");
    }
}
