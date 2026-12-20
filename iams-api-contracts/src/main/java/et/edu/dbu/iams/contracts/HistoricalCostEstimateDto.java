package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;
import java.time.LocalDate;

public record HistoricalCostEstimateDto(
        String label,
        BigDecimal unitCost,
        String currency,
        LocalDate referenceDate,
        String acquisitionCode
) {
    public static final String NON_ACCOUNTING_LABEL = "Historical Estimate (Non-Accounting)";
}
