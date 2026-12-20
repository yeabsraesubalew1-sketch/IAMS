package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class M06ContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void roundTripsReservationSummaryPreservingIsExpiredFlag() throws Exception {
        Instant now = Instant.parse("2026-12-20T12:00:00Z");
        ProvisionReservationSummaryDto dto = new ProvisionReservationSummaryDto(
                10L, "RSV-2026-0001", 2L, "PRV-2026-0002", 5L,
                1L, "Computer Science", ProvisionReservationKind.QUANTITY_STOCK,
                9L, 5, 2, 0, 3, ProvisionReservationState.PARTIALLY_FULFILLED,
                7, 2, 7, 1, now.minusSeconds(60), true,
                3L, now.minusSeconds(86400), null, null, 2L
        );

        String json = mapper.writeValueAsString(dto);
        assertTrue(json.contains("\"isExpired\":true"));
        ProvisionReservationSummaryDto back = mapper.readValue(json, ProvisionReservationSummaryDto.class);
        assertEquals(dto, back);
    }

    @Test
    void roundTripsProvisionRequestDetailWithHistoricalEstimate() throws Exception {
        Instant now = Instant.parse("2026-12-20T12:00:00Z");
        ProvisionRequestLineDto line = new ProvisionRequestLineDto(
                5L, 1, ProvisionLineKind.CATALOGUE_TYPE, 7L, "Desktop PC",
                InventoryMode.INDIVIDUALLY_TRACKED, true, 1L, "Computing",
                null, null, null, null, null, null, ProposedTypeStatus.NOT_APPLICABLE,
                null, null, null, 10, 8, 5, 2, 1, 5,
                ProvisionFulfillmentState.PARTIALLY_FULFILLED, "Lab 1",
                new HistoricalCostEstimateDto(
                        HistoricalCostEstimateDto.NON_ACCOUNTING_LABEL,
                        new BigDecimal("45000.00"), "ETB", LocalDate.of(2026, 11, 1), "ACQ-2026-0001")
        );
        ProvisionRequestSummaryDto summary = new ProvisionRequestSummaryDto(
                2L, "PRV-2026-0002", 1L, "Computer Science", "Lab Expansion",
                ProvisionApprovalState.PARTIALLY_APPROVED, ProvisionFulfillmentState.PARTIALLY_FULFILLED,
                1, 10L, "Requester A", false, 1, "Urgent semester lab",
                10, 8, 5, 2, 1, 5, 3L, now, now
        );
        ProvisionRequestDetailDto detail = new ProvisionRequestDetailDto(
                summary, "Need desktops", null, null,
                11L, "Dept Sup", now, 12L, "Asset Mgr", now,
                null, null, null, 12L, now,
                List.of(line), List.of(), List.of(), List.of()
        );
        String json = mapper.writeValueAsString(detail);
        ProvisionRequestDetailDto back = mapper.readValue(json, ProvisionRequestDetailDto.class);
        assertEquals(detail, back);
    }
}
