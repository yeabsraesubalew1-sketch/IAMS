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
 * Presence-aware PATCH payload for an acquisition header. Only {@code notes} is directly
 * mutable; protected immutable header fields are explicitly declared with presence tracking
 * so direct overwrite attempts deterministically return {@code 409 CONFLICT}.
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class PatchAcquisitionRequest {

    private String notes;
    private boolean notesPresent;

    private Object acquisitionCode;
    private boolean acquisitionCodePresent;

    private Object acquisitionType;
    private boolean acquisitionTypePresent;

    private Object acquisitionDate;
    private boolean acquisitionDatePresent;

    private Object originalAcquisitionDate;
    private boolean originalAcquisitionDatePresent;

    private Object effectiveAcquisitionDate;
    private boolean effectiveAcquisitionDatePresent;

    private Object sourceDetails;
    private boolean sourceDetailsPresent;

    public PatchAcquisitionRequest() {
    }

    public PatchAcquisitionRequest(String notes) {
        this.notes = notes;
        this.notesPresent = true;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String notes() {
        return notes;
    }

    public boolean isNotesPresent() {
        return notesPresent;
    }

    public List<String> presentProtectedFields() {
        List<String> fields = new ArrayList<>();
        if (acquisitionCodePresent) {
            fields.add("acquisitionCode");
        }
        if (acquisitionTypePresent) {
            fields.add("acquisitionType");
        }
        if (acquisitionDatePresent) {
            fields.add("acquisitionDate");
        }
        if (originalAcquisitionDatePresent) {
            fields.add("originalAcquisitionDate");
        }
        if (effectiveAcquisitionDatePresent) {
            fields.add("effectiveAcquisitionDate");
        }
        if (sourceDetailsPresent) {
            fields.add("sourceDetails");
        }
        return Collections.unmodifiableList(fields);
    }

    @JsonSetter("notes")
    void setNotes(String notes) {
        this.notes = notes;
        this.notesPresent = true;
    }

    @JsonSetter("acquisitionCode")
    void setAcquisitionCode(Object acquisitionCode) {
        this.acquisitionCode = acquisitionCode;
        this.acquisitionCodePresent = true;
    }

    @JsonSetter("acquisitionType")
    void setAcquisitionType(Object acquisitionType) {
        this.acquisitionType = acquisitionType;
        this.acquisitionTypePresent = true;
    }

    @JsonSetter("acquisitionDate")
    void setAcquisitionDate(Object acquisitionDate) {
        this.acquisitionDate = acquisitionDate;
        this.acquisitionDatePresent = true;
    }

    @JsonSetter("originalAcquisitionDate")
    void setOriginalAcquisitionDate(Object originalAcquisitionDate) {
        this.originalAcquisitionDate = originalAcquisitionDate;
        this.originalAcquisitionDatePresent = true;
    }

    @JsonSetter("effectiveAcquisitionDate")
    void setEffectiveAcquisitionDate(Object effectiveAcquisitionDate) {
        this.effectiveAcquisitionDate = effectiveAcquisitionDate;
        this.effectiveAcquisitionDatePresent = true;
    }

    @JsonSetter("sourceDetails")
    void setSourceDetails(Object sourceDetails) {
        this.sourceDetails = sourceDetails;
        this.sourceDetailsPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (notesPresent) {
            props.put("notes", notes);
        }
        if (acquisitionCodePresent) {
            props.put("acquisitionCode", acquisitionCode);
        }
        if (acquisitionTypePresent) {
            props.put("acquisitionType", acquisitionType);
        }
        if (acquisitionDatePresent) {
            props.put("acquisitionDate", acquisitionDate);
        }
        if (originalAcquisitionDatePresent) {
            props.put("originalAcquisitionDate", originalAcquisitionDate);
        }
        if (effectiveAcquisitionDatePresent) {
            props.put("effectiveAcquisitionDate", effectiveAcquisitionDate);
        }
        if (sourceDetailsPresent) {
            props.put("sourceDetails", sourceDetails);
        }
        return Collections.unmodifiableMap(props);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PatchAcquisitionRequest that)) {
            return false;
        }
        return notesPresent == that.notesPresent
                && acquisitionCodePresent == that.acquisitionCodePresent
                && acquisitionTypePresent == that.acquisitionTypePresent
                && acquisitionDatePresent == that.acquisitionDatePresent
                && originalAcquisitionDatePresent == that.originalAcquisitionDatePresent
                && effectiveAcquisitionDatePresent == that.effectiveAcquisitionDatePresent
                && sourceDetailsPresent == that.sourceDetailsPresent
                && Objects.equals(notes, that.notes)
                && Objects.equals(acquisitionCode, that.acquisitionCode)
                && Objects.equals(acquisitionType, that.acquisitionType)
                && Objects.equals(acquisitionDate, that.acquisitionDate)
                && Objects.equals(originalAcquisitionDate, that.originalAcquisitionDate)
                && Objects.equals(effectiveAcquisitionDate, that.effectiveAcquisitionDate)
                && Objects.equals(sourceDetails, that.sourceDetails);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                notes, notesPresent,
                acquisitionCode, acquisitionCodePresent,
                acquisitionType, acquisitionTypePresent,
                acquisitionDate, acquisitionDatePresent,
                originalAcquisitionDate, originalAcquisitionDatePresent,
                effectiveAcquisitionDate, effectiveAcquisitionDatePresent,
                sourceDetails, sourceDetailsPresent
        );
    }

    @Override
    public String toString() {
        return "PatchAcquisitionRequest" + presentProperties();
    }

    public static final class Builder {
        private final PatchAcquisitionRequest request = new PatchAcquisitionRequest();

        private Builder() {
        }

        public Builder notes(String notes) {
            request.setNotes(notes);
            return this;
        }

        public PatchAcquisitionRequest build() {
            PatchAcquisitionRequest copy = new PatchAcquisitionRequest();
            if (request.notesPresent) {
                copy.setNotes(request.notes);
            }
            return copy;
        }
    }
}
