package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Presence-aware PATCH payload for updating mutable department metadata,
 * preserving omitted fields.
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class UpdateDepartmentRequest {

    private String code;
    private boolean codePresent;

    private String name;
    private boolean namePresent;

    public UpdateDepartmentRequest() {
    }

    public UpdateDepartmentRequest(String code, String name) {
        this.code = code;
        this.codePresent = true;
        this.name = name;
        this.namePresent = true;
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

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (codePresent) {
            props.put("code", code);
        }
        if (namePresent) {
            props.put("name", name);
        }
        return Collections.unmodifiableMap(props);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UpdateDepartmentRequest that)) {
            return false;
        }
        return codePresent == that.codePresent
                && namePresent == that.namePresent
                && Objects.equals(code, that.code)
                && Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(code, codePresent, name, namePresent);
    }

    @Override
    public String toString() {
        return "UpdateDepartmentRequest" + presentProperties();
    }

    public static final class Builder {
        private final UpdateDepartmentRequest request = new UpdateDepartmentRequest();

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

        public UpdateDepartmentRequest build() {
            UpdateDepartmentRequest copy = new UpdateDepartmentRequest();
            if (request.codePresent) {
                copy.setCode(request.code);
            }
            if (request.namePresent) {
                copy.setName(request.name);
            }
            return copy;
        }
    }
}
