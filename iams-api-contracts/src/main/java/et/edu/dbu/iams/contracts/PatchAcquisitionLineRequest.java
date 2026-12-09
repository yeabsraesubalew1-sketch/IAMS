package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Presence-aware PATCH payload for an acquisition line. Only {@code lineNotes} is directly
 * mutable; protected financial, quantity, and provenance fields are explicitly tracked so
 * direct overwrite attempts deterministically return {@code 409 CONFLICT}.
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class PatchAcquisitionLineRequest {

    private String lineNotes;
    private boolean lineNotesPresent;

    private Object assetTypeId;
    private boolean assetTypeIdPresent;

    private Object unitCost;
    private boolean unitCostPresent;

    private Object originalUnitCost;
    private boolean originalUnitCostPresent;

    private Object effectiveUnitCost;
    private boolean effectiveUnitCostPresent;

    private Object currency;
    private boolean currencyPresent;

    private Object originalCurrency;
    private boolean originalCurrencyPresent;

    private Object effectiveCurrency;
    private boolean effectiveCurrencyPresent;

    private Object expectedQuantity;
    private boolean expectedQuantityPresent;

    private Object cumulativeReceivedQuantity;
    private boolean cumulativeReceivedQuantityPresent;

    private Object cumulativeRegisteredQuantity;
    private boolean cumulativeRegisteredQuantityPresent;

    private Object originatingProvisionRequestLineId;
    private boolean originatingProvisionRequestLineIdPresent;

    public PatchAcquisitionLineRequest() {
    }

    public PatchAcquisitionLineRequest(String lineNotes) {
        this.lineNotes = lineNotes;
        this.lineNotesPresent = true;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String lineNotes() {
        return lineNotes;
    }

    public boolean isLineNotesPresent() {
        return lineNotesPresent;
    }

    public List<String> presentProtectedFields() {
        List<String> fields = new ArrayList<>();
        if (assetTypeIdPresent) {
            fields.add("assetTypeId");
        }
        if (unitCostPresent) {
            fields.add("unitCost");
        }
        if (originalUnitCostPresent) {
            fields.add("originalUnitCost");
        }
        if (effectiveUnitCostPresent) {
            fields.add("effectiveUnitCost");
        }
        if (currencyPresent) {
            fields.add("currency");
        }
        if (originalCurrencyPresent) {
            fields.add("originalCurrency");
        }
        if (effectiveCurrencyPresent) {
            fields.add("effectiveCurrency");
        }
        if (expectedQuantityPresent) {
            fields.add("expectedQuantity");
        }
        if (cumulativeReceivedQuantityPresent) {
            fields.add("cumulativeReceivedQuantity");
        }
        if (cumulativeRegisteredQuantityPresent) {
            fields.add("cumulativeRegisteredQuantity");
        }
        if (originatingProvisionRequestLineIdPresent) {
            fields.add("originatingProvisionRequestLineId");
        }
        return Collections.unmodifiableList(fields);
    }

    @JsonSetter("lineNotes")
    void setLineNotes(String lineNotes) {
        this.lineNotes = lineNotes;
        this.lineNotesPresent = true;
    }

    @JsonSetter("assetTypeId")
    void setAssetTypeId(Object assetTypeId) {
        this.assetTypeId = assetTypeId;
        this.assetTypeIdPresent = true;
    }

    @JsonSetter("unitCost")
    void setUnitCost(Object unitCost) {
        this.unitCost = unitCost;
        this.unitCostPresent = true;
    }

    @JsonSetter("originalUnitCost")
    void setOriginalUnitCost(Object originalUnitCost) {
        this.originalUnitCost = originalUnitCost;
        this.originalUnitCostPresent = true;
    }

    @JsonSetter("effectiveUnitCost")
    void setEffectiveUnitCost(Object effectiveUnitCost) {
        this.effectiveUnitCost = effectiveUnitCost;
        this.effectiveUnitCostPresent = true;
    }

    @JsonSetter("currency")
    void setCurrency(Object currency) {
        this.currency = currency;
        this.currencyPresent = true;
    }

    @JsonSetter("originalCurrency")
    void setOriginalCurrency(Object originalCurrency) {
        this.originalCurrency = originalCurrency;
        this.originalCurrencyPresent = true;
    }

    @JsonSetter("effectiveCurrency")
    void setEffectiveCurrency(Object effectiveCurrency) {
        this.effectiveCurrency = effectiveCurrency;
        this.effectiveCurrencyPresent = true;
    }

    @JsonSetter("expectedQuantity")
    void setExpectedQuantity(Object expectedQuantity) {
        this.expectedQuantity = expectedQuantity;
        this.expectedQuantityPresent = true;
    }

    @JsonSetter("cumulativeReceivedQuantity")
    void setCumulativeReceivedQuantity(Object cumulativeReceivedQuantity) {
        this.cumulativeReceivedQuantity = cumulativeReceivedQuantity;
        this.cumulativeReceivedQuantityPresent = true;
    }

    @JsonSetter("cumulativeRegisteredQuantity")
    void setCumulativeRegisteredQuantity(Object cumulativeRegisteredQuantity) {
        this.cumulativeRegisteredQuantity = cumulativeRegisteredQuantity;
        this.cumulativeRegisteredQuantityPresent = true;
    }

    @JsonSetter("originatingProvisionRequestLineId")
    void setOriginatingProvisionRequestLineId(Object originatingProvisionRequestLineId) {
        this.originatingProvisionRequestLineId = originatingProvisionRequestLineId;
        this.originatingProvisionRequestLineIdPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (lineNotesPresent) {
            props.put("lineNotes", lineNotes);
        }
        if (assetTypeIdPresent) {
            props.put("assetTypeId", assetTypeId);
        }
        if (unitCostPresent) {
            props.put("unitCost", unitCost);
        }
        if (originalUnitCostPresent) {
            props.put("originalUnitCost", originalUnitCost);
        }
        if (effectiveUnitCostPresent) {
            props.put("effectiveUnitCost", effectiveUnitCost);
        }
        if (currencyPresent) {
            props.put("currency", currency);
        }
        if (originalCurrencyPresent) {
            props.put("originalCurrency", originalCurrency);
        }
        if (effectiveCurrencyPresent) {
            props.put("effectiveCurrency", effectiveCurrency);
        }
        if (expectedQuantityPresent) {
            props.put("expectedQuantity", expectedQuantity);
        }
        if (cumulativeReceivedQuantityPresent) {
            props.put("cumulativeReceivedQuantity", cumulativeReceivedQuantity);
        }
        if (cumulativeRegisteredQuantityPresent) {
            props.put("cumulativeRegisteredQuantity", cumulativeRegisteredQuantity);
        }
        if (originatingProvisionRequestLineIdPresent) {
            props.put("originatingProvisionRequestLineId", originatingProvisionRequestLineId);
        }
        return Collections.unmodifiableMap(props);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PatchAcquisitionLineRequest that)) {
            return false;
        }
        return lineNotesPresent == that.lineNotesPresent
                && assetTypeIdPresent == that.assetTypeIdPresent
                && unitCostPresent == that.unitCostPresent
                && originalUnitCostPresent == that.originalUnitCostPresent
                && effectiveUnitCostPresent == that.effectiveUnitCostPresent
                && currencyPresent == that.currencyPresent
                && originalCurrencyPresent == that.originalCurrencyPresent
                && effectiveCurrencyPresent == that.effectiveCurrencyPresent
                && expectedQuantityPresent == that.expectedQuantityPresent
                && cumulativeReceivedQuantityPresent == that.cumulativeReceivedQuantityPresent
                && cumulativeRegisteredQuantityPresent == that.cumulativeRegisteredQuantityPresent
                && originatingProvisionRequestLineIdPresent == that.originatingProvisionRequestLineIdPresent
                && Objects.equals(lineNotes, that.lineNotes)
                && Objects.equals(assetTypeId, that.assetTypeId)
                && Objects.equals(unitCost, that.unitCost)
                && Objects.equals(originalUnitCost, that.originalUnitCost)
                && Objects.equals(effectiveUnitCost, that.effectiveUnitCost)
                && Objects.equals(currency, that.currency)
                && Objects.equals(originalCurrency, that.originalCurrency)
                && Objects.equals(effectiveCurrency, that.effectiveCurrency)
                && Objects.equals(expectedQuantity, that.expectedQuantity)
                && Objects.equals(cumulativeReceivedQuantity, that.cumulativeReceivedQuantity)
                && Objects.equals(cumulativeRegisteredQuantity, that.cumulativeRegisteredQuantity)
                && Objects.equals(originatingProvisionRequestLineId, that.originatingProvisionRequestLineId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                lineNotes, lineNotesPresent,
                assetTypeId, assetTypeIdPresent,
                unitCost, unitCostPresent,
                originalUnitCost, originalUnitCostPresent,
                effectiveUnitCost, effectiveUnitCostPresent,
                currency, currencyPresent,
                originalCurrency, originalCurrencyPresent,
                effectiveCurrency, effectiveCurrencyPresent,
                expectedQuantity, expectedQuantityPresent,
                cumulativeReceivedQuantity, cumulativeReceivedQuantityPresent,
                cumulativeRegisteredQuantity, cumulativeRegisteredQuantityPresent,
                originatingProvisionRequestLineId, originatingProvisionRequestLineIdPresent
        );
    }

    @Override
    public String toString() {
        return "PatchAcquisitionLineRequest" + presentProperties();
    }

    public static final class Builder {
        private final PatchAcquisitionLineRequest request = new PatchAcquisitionLineRequest();

        private Builder() {
        }

        public Builder lineNotes(String lineNotes) {
            request.setLineNotes(lineNotes);
            return this;
        }

        public PatchAcquisitionLineRequest build() {
            PatchAcquisitionLineRequest copy = new PatchAcquisitionLineRequest();
            if (request.lineNotesPresent) {
                copy.setLineNotes(request.lineNotes);
            }
            return copy;
        }
    }
}
