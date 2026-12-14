package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Individual unit item inside a {@link RegisterIndividualAssetsRequest}. Explicitly tracks any
 * forbidden attempt to supply {@code derivedAvailability} so the server rejects it deterministically
 * with HTTP 400.
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class RegisterIndividualAssetItemRequest {

    private String assetTag;
    private String serialNumber;
    private Long locationId;
    private AssetCondition condition;
    private Object derivedAvailability;
    private boolean derivedAvailabilityPresent;

    public RegisterIndividualAssetItemRequest() {
    }

    public RegisterIndividualAssetItemRequest(
            String assetTag,
            String serialNumber,
            Long locationId,
            AssetCondition condition
    ) {
        this.assetTag = assetTag;
        this.serialNumber = serialNumber;
        this.locationId = locationId;
        this.condition = condition;
    }

    public String assetTag() {
        return assetTag;
    }

    public String serialNumber() {
        return serialNumber;
    }

    public Long locationId() {
        return locationId;
    }

    public AssetCondition condition() {
        return condition;
    }

    public Object derivedAvailability() {
        return derivedAvailability;
    }

    public boolean isDerivedAvailabilityPresent() {
        return derivedAvailabilityPresent;
    }

    @JsonSetter("assetTag")
    void setAssetTag(String assetTag) {
        this.assetTag = assetTag;
    }

    @JsonSetter("serialNumber")
    void setSerialNumber(String serialNumber) {
        this.serialNumber = serialNumber;
    }

    @JsonSetter("locationId")
    void setLocationId(Long locationId) {
        this.locationId = locationId;
    }

    @JsonSetter("condition")
    void setCondition(AssetCondition condition) {
        this.condition = condition;
    }

    @JsonSetter("derivedAvailability")
    void setDerivedAvailability(Object derivedAvailability) {
        this.derivedAvailability = derivedAvailability;
        this.derivedAvailabilityPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> serializedFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("assetTag", assetTag);
        fields.put("serialNumber", serialNumber);
        fields.put("locationId", locationId);
        fields.put("condition", condition);
        if (derivedAvailabilityPresent) {
            fields.put("derivedAvailability", derivedAvailability);
        }
        return Collections.unmodifiableMap(fields);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RegisterIndividualAssetItemRequest that)) {
            return false;
        }
        return derivedAvailabilityPresent == that.derivedAvailabilityPresent
                && Objects.equals(assetTag, that.assetTag)
                && Objects.equals(serialNumber, that.serialNumber)
                && Objects.equals(locationId, that.locationId)
                && condition == that.condition
                && Objects.equals(derivedAvailability, that.derivedAvailability);
    }

    @Override
    public int hashCode() {
        return Objects.hash(assetTag, serialNumber, locationId, condition, derivedAvailability, derivedAvailabilityPresent);
    }

    @Override
    public String toString() {
        return "RegisterIndividualAssetItemRequest" + serializedFields();
    }
}
