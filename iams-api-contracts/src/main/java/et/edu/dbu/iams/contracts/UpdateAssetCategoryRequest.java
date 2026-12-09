package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Presence-aware PATCH payload for updating an Asset Category.
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class UpdateAssetCategoryRequest {

    private String code;
    private boolean codePresent;

    private String name;
    private boolean namePresent;

    private String description;
    private boolean descriptionPresent;

    public UpdateAssetCategoryRequest() {
    }

    public UpdateAssetCategoryRequest(String code, String name, String description) {
        this.code = code;
        this.codePresent = true;
        this.name = name;
        this.namePresent = true;
        this.description = description;
        this.descriptionPresent = true;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String code() {
        return code;
    }

    public boolean isCodePresent() {
        return codePresent;
    }

    public String name() {
        return name;
    }

    public boolean isNamePresent() {
        return namePresent;
    }

    public String description() {
        return description;
    }

    public boolean isDescriptionPresent() {
        return descriptionPresent;
    }

    @JsonSetter("code")
    void setCode(String code) {
        this.code = code;
        this.codePresent = true;
    }

    @JsonSetter("name")
    void setName(String name) {
        this.name = name;
        this.namePresent = true;
    }

    @JsonSetter("description")
    void setDescription(String description) {
        this.description = description;
        this.descriptionPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (codePresent) {
            props.put("code", code);
        }
        if (namePresent) {
            props.put("name", name);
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
        if (!(o instanceof UpdateAssetCategoryRequest that)) {
            return false;
        }
        return codePresent == that.codePresent
                && namePresent == that.namePresent
                && descriptionPresent == that.descriptionPresent
                && Objects.equals(code, that.code)
                && Objects.equals(name, that.name)
                && Objects.equals(description, that.description);
    }

    @Override
    public int hashCode() {
        return Objects.hash(code, codePresent, name, namePresent, description, descriptionPresent);
    }

    @Override
    public String toString() {
        return "UpdateAssetCategoryRequest" + presentProperties();
    }

    public static final class Builder {
        private final UpdateAssetCategoryRequest request = new UpdateAssetCategoryRequest();

        private Builder() {
        }

        public Builder code(String code) {
            request.setCode(code);
            return this;
        }

        public Builder name(String name) {
            request.setName(name);
            return this;
        }

        public Builder description(String description) {
            request.setDescription(description);
            return this;
        }

        public UpdateAssetCategoryRequest build() {
            UpdateAssetCategoryRequest copy = new UpdateAssetCategoryRequest();
            if (request.codePresent) {
                copy.setCode(request.code);
            }
            if (request.namePresent) {
                copy.setName(request.name);
            }
            if (request.descriptionPresent) {
                copy.setDescription(request.description);
            }
            return copy;
        }
    }
}
