package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.server.error.ApiException;

import java.util.List;
import java.util.Map;

/**
 * Deterministic fulfillment-state accounting and validation helpers for M06 (FR-PRV-08).
 */
public final class ProvisionAccounting {

    public static final int MAX_LINES_PER_REQUEST = 50;
    public static final int MAX_INDIVIDUAL_ASSETS_BATCH = 100;

    private ProvisionAccounting() {
    }

    public static ProvisionFulfillmentState computeLineState(int approved, int fulfilled, int cancelled) {
        if (approved <= 0) {
            return ProvisionFulfillmentState.NOT_STARTED;
        }
        int remaining = approved - fulfilled - cancelled;
        if (fulfilled == 0 && cancelled == 0) {
            return ProvisionFulfillmentState.NOT_STARTED;
        }
        if (fulfilled == approved && cancelled == 0) {
            return ProvisionFulfillmentState.FULFILLED;
        }
        if (fulfilled == 0 && cancelled == approved) {
            return ProvisionFulfillmentState.CANCELLED;
        }
        if (fulfilled > 0 && cancelled > 0 && remaining == 0) {
            return ProvisionFulfillmentState.PARTIALLY_CANCELLED;
        }
        if (fulfilled > 0 && remaining > 0) {
            return ProvisionFulfillmentState.PARTIALLY_FULFILLED;
        }
        return ProvisionFulfillmentState.PARTIALLY_CANCELLED;
    }

    public static ProvisionFulfillmentState computeRequestRollup(List<ProvisionRepository.LineRow> activeLines) {
        long approved = 0;
        long fulfilled = 0;
        long cancelled = 0;
        for (ProvisionRepository.LineRow line : activeLines) {
            if (!line.removed() && line.approvedQuantity() > 0) {
                approved += line.approvedQuantity();
                fulfilled += line.fulfilledQuantity();
                cancelled += line.cancelledQuantity();
            }
        }
        if (approved == 0 || (fulfilled == 0 && cancelled == 0)) {
            return ProvisionFulfillmentState.NOT_STARTED;
        }
        long remaining = approved - fulfilled - cancelled;
        if (fulfilled == approved && cancelled == 0 && remaining == 0) {
            return ProvisionFulfillmentState.FULFILLED;
        }
        if (fulfilled == 0 && cancelled == approved && remaining == 0) {
            return ProvisionFulfillmentState.CANCELLED;
        }
        if (fulfilled > 0 && cancelled > 0 && remaining == 0) {
            return ProvisionFulfillmentState.PARTIALLY_CANCELLED;
        }
        if (fulfilled > 0 && remaining > 0) {
            return ProvisionFulfillmentState.PARTIALLY_FULFILLED;
        }
        return ProvisionFulfillmentState.PARTIALLY_CANCELLED;
    }

    public static String requireText(String value, String field, int maxLen) {
        if (value == null || value.isBlank()) {
            throw ApiException.validation(field + " is required.", Map.of("field", field));
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw ApiException.validation(field + " exceeds maximum length of " + maxLen + ".", Map.of("field", field));
        }
        return trimmed;
    }

    public static String optionalText(String value, String field, int maxLen) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw ApiException.validation(field + " exceeds maximum length of " + maxLen + ".", Map.of("field", field));
        }
        return trimmed;
    }

    public static int normalizePage(int page) {
        if (page < 0) {
            throw ApiException.validation("page must be >= 0.", Map.of("field", "page"));
        }
        return page;
    }

    public static int normalizeSize(int size) {
        if (size <= 0) {
            return 25;
        }
        if (size > 100) {
            throw ApiException.validation("size must be between 1 and 100.", Map.of("field", "size"));
        }
        return size;
    }

    public static int totalPages(long totalElements, int size) {
        return totalElements == 0 ? 0 : (int) ((totalElements + size - 1) / size);
    }
}
