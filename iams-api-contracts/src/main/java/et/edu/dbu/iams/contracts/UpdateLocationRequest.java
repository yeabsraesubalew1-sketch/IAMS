package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Presence-aware PATCH payload for updating a physical location, distinguishing
 * omitted fields (preserve existing value) from explicit {@code null} (e.g. detach to root
 * or clear optional fields).
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class UpdateLocationRequest {

    private Long parentLocationId;
    private boolean parentLocationIdPresent;

    private LocationType locationType;
    private boolean locationTypePresent;

    private String name;
    private boolean namePresent;

    private String code;
    private boolean codePresent;

    private String description;
    private boolean descriptionPresent;

    public UpdateLocationRequest() {
    }

    /**
     * Full-replacement convenience constructor marking all five fields as explicitly supplied.
     */
    public UpdateLocationRequest(
            Long parentLocationId,
            LocationType locationType,
            String name,
            String code,
            String description
    ) {
        this.parentLocationId = parentLocationId;
        this.parentLocationIdPresent = true;
        this.locationType = locationType;
        this.locationTypePresent = true;
        this.name = name;
        this.namePresent = true;
        this.code = code;
        this.codePresent = true;
        this.description = description;
        this.descriptionPresent = true;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Long parentLocationId() {
        return parentLocationId;
    }

    public boolean isParentLocationIdPresent() {
        return parentLocationIdPresent;
    }

    public LocationType locationType() {
        return locationType;
    }

    public boolean isLocationTypePresent() {
        return locationTypePresent;
    }

    public String name() {
        return name;
    }

    public boolean isNamePresent() {
        return namePresent;
    }

    public String code() {
        return code;
    }

    public boolean isCodePresent() {
        return codePresent;
    }

    public String description() {
        return description;
    }

    public boolean isDescriptionPresent() {
        return descriptionPresent;
    }

    @JsonSetter("parentLocationId")
    void setParentLocationId(Long parentLocationId) {
        this.parentLocationId = parentLocationId;
        this.parentLocationIdPresent = true;
    }

    @JsonSetter("locationType")
    void setLocationType(LocationType locationType) {
        this.locationType = locationType;
        this.locationTypePresent = true;
    }

    @JsonSetter("name")
    void setName(String name) {
        this.name = name;
        this.namePresent = true;
    }

    @JsonSetter("code")
    void setCode(String code) {
        this.code = code;
        this.codePresent = true;
    }

    @JsonSetter("description")
    void setDescription(String description) {
        this.description = description;
        this.descriptionPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (parentLocationIdPresent) {
            props.put("parentLocationId", parentLocationId);
        }
        if (locationTypePresent) {
            props.put("locationType", locationType);
        }
        if (namePresent) {
            props.put("name", name);
        }
        if (codePresent) {
            props.put("code", code);
        }
        if (descriptionPresent) {
            props.put("description", description);
        }
        return Collections.unmodifiableMap(props);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UpdateLocationRequest that)) {
            return false;
        }
        return parentLocationIdPresent == that.parentLocationIdPresent
                && locationTypePresent == that.locationTypePresent
                && namePresent == that.namePresent
                && codePresent == that.codePresent
                && descriptionPresent == that.descriptionPresent
                && Objects.equals(parentLocationId, that.parentLocationId)
                && locationType == that.locationType
                && Objects.equals(name, that.name)
                && Objects.equals(code, that.code)
                && Objects.equals(description, that.description);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                parentLocationId, parentLocationIdPresent,
                locationType, locationTypePresent,
                name, namePresent,
                code, codePresent,
                description, descriptionPresent
        );
    }

    @Override
    public String toString() {
        return "UpdateLocationRequest" + presentProperties();
    }

    public static final class Builder {
        private final UpdateLocationRequest request = new UpdateLocationRequest();

        private Builder() {
        }

        public Builder parentLocationId(Long parentLocationId) {
            request.setParentLocationId(parentLocationId);
            return this;
        }

        public Builder locationType(LocationType locationType) {
            request.setLocationType(locationType);
            return this;
        }

        public Builder name(String name) {
            request.setName(name);
            return this;
        }

        public Builder code(String code) {
            request.setCode(code);
            return this;
        }

        public Builder description(String description) {
            request.setDescription(description);
            return this;
        }

        public UpdateLocationRequest build() {
            UpdateLocationRequest copy = new UpdateLocationRequest();
            if (request.parentLocationIdPresent) {
                copy.setParentLocationId(request.parentLocationId);
            }
            if (request.locationTypePresent) {
                copy.setLocationType(request.locationType);
            }
            if (request.namePresent) {
                copy.setName(request.name);
            }
            if (request.codePresent) {
                copy.setCode(request.code);
            }
            if (request.descriptionPresent) {
                copy.setDescription(request.description);
            }
            return copy;
        }
    }
}
