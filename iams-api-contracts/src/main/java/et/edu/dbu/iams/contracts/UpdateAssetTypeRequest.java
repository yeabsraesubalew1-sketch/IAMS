package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Presence-aware PATCH payload for updating an Asset Type, distinguishing omitted fields
 * from explicit {@code null} (e.g. clearing optional {@code manufacturer}, {@code model},
 * {@code code}, or {@code description}).
 */
@JsonAutoDetect(
        fieldVisibility = JsonAutoDetect.Visibility.NONE,
        getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE,
        setterVisibility = JsonAutoDetect.Visibility.NONE
)
public final class UpdateAssetTypeRequest {

    private Long categoryId;
    private boolean categoryIdPresent;

    private String code;
    private boolean codePresent;

    private String name;
    private boolean namePresent;

    private String manufacturer;
    private boolean manufacturerPresent;

    private String model;
    private boolean modelPresent;

    private String description;
    private boolean descriptionPresent;

    private InventoryMode inventoryMode;
    private boolean inventoryModePresent;

    private Boolean borrowEligible;
    private boolean borrowEligiblePresent;

    private Boolean mandatoryCustodian;
    private boolean mandatoryCustodianPresent;

    public UpdateAssetTypeRequest() {
    }

    public UpdateAssetTypeRequest(
            Long categoryId,
            String code,
            String name,
            String manufacturer,
            String model,
            String description,
            InventoryMode inventoryMode,
            Boolean borrowEligible,
            Boolean mandatoryCustodian
    ) {
        this.categoryId = categoryId;
        this.categoryIdPresent = true;
        this.code = code;
        this.codePresent = true;
        this.name = name;
        this.namePresent = true;
        this.manufacturer = manufacturer;
        this.manufacturerPresent = true;
        this.model = model;
        this.modelPresent = true;
        this.description = description;
        this.descriptionPresent = true;
        this.inventoryMode = inventoryMode;
        this.inventoryModePresent = true;
        this.borrowEligible = borrowEligible;
        this.borrowEligiblePresent = true;
        this.mandatoryCustodian = mandatoryCustodian;
        this.mandatoryCustodianPresent = true;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Long categoryId() {
        return categoryId;
    }

    public boolean isCategoryIdPresent() {
        return categoryIdPresent;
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

    public String manufacturer() {
        return manufacturer;
    }

    public boolean isManufacturerPresent() {
        return manufacturerPresent;
    }

    public String model() {
        return model;
    }

    public boolean isModelPresent() {
        return modelPresent;
    }

    public String description() {
        return description;
    }

    public boolean isDescriptionPresent() {
        return descriptionPresent;
    }

    public InventoryMode inventoryMode() {
        return inventoryMode;
    }

    public boolean isInventoryModePresent() {
        return inventoryModePresent;
    }

    public Boolean borrowEligible() {
        return borrowEligible;
    }

    public boolean isBorrowEligiblePresent() {
        return borrowEligiblePresent;
    }

    public Boolean mandatoryCustodian() {
        return mandatoryCustodian;
    }

    public boolean isMandatoryCustodianPresent() {
        return mandatoryCustodianPresent;
    }

    @JsonSetter("categoryId")
    void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
        this.categoryIdPresent = true;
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

    @JsonSetter("manufacturer")
    void setManufacturer(String manufacturer) {
        this.manufacturer = manufacturer;
        this.manufacturerPresent = true;
    }

    @JsonSetter("model")
    void setModel(String model) {
        this.model = model;
        this.modelPresent = true;
    }

    @JsonSetter("description")
    void setDescription(String description) {
        this.description = description;
        this.descriptionPresent = true;
    }

    @JsonSetter("inventoryMode")
    void setInventoryMode(InventoryMode inventoryMode) {
        this.inventoryMode = inventoryMode;
        this.inventoryModePresent = true;
    }

    @JsonSetter("borrowEligible")
    void setBorrowEligible(Boolean borrowEligible) {
        this.borrowEligible = borrowEligible;
        this.borrowEligiblePresent = true;
    }

    @JsonSetter("mandatoryCustodian")
    void setMandatoryCustodian(Boolean mandatoryCustodian) {
        this.mandatoryCustodian = mandatoryCustodian;
        this.mandatoryCustodianPresent = true;
    }

    @JsonAnyGetter
    Map<String, Object> presentProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        if (categoryIdPresent) {
            props.put("categoryId", categoryId);
        }
        if (codePresent) {
            props.put("code", code);
        }
        if (namePresent) {
            props.put("name", name);
        }
        if (manufacturerPresent) {
            props.put("manufacturer", manufacturer);
        }
        if (modelPresent) {
            props.put("model", model);
        }
        if (descriptionPresent) {
            props.put("description", description);
        }
        if (inventoryModePresent) {
            props.put("inventoryMode", inventoryMode);
        }
        if (borrowEligiblePresent) {
            props.put("borrowEligible", borrowEligible);
        }
        if (mandatoryCustodianPresent) {
            props.put("mandatoryCustodian", mandatoryCustodian);
        }
        return Collections.unmodifiableMap(props);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UpdateAssetTypeRequest that)) {
            return false;
        }
        return categoryIdPresent == that.categoryIdPresent
                && codePresent == that.codePresent
                && namePresent == that.namePresent
                && manufacturerPresent == that.manufacturerPresent
                && modelPresent == that.modelPresent
                && descriptionPresent == that.descriptionPresent
                && inventoryModePresent == that.inventoryModePresent
                && borrowEligiblePresent == that.borrowEligiblePresent
                && mandatoryCustodianPresent == that.mandatoryCustodianPresent
                && Objects.equals(categoryId, that.categoryId)
                && Objects.equals(code, that.code)
                && Objects.equals(name, that.name)
                && Objects.equals(manufacturer, that.manufacturer)
                && Objects.equals(model, that.model)
                && Objects.equals(description, that.description)
                && inventoryMode == that.inventoryMode
                && Objects.equals(borrowEligible, that.borrowEligible)
                && Objects.equals(mandatoryCustodian, that.mandatoryCustodian);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                categoryId, categoryIdPresent,
                code, codePresent,
                name, namePresent,
                manufacturer, manufacturerPresent,
                model, modelPresent,
                description, descriptionPresent,
                inventoryMode, inventoryModePresent,
                borrowEligible, borrowEligiblePresent,
                mandatoryCustodian, mandatoryCustodianPresent
        );
    }

    @Override
    public String toString() {
        return "UpdateAssetTypeRequest" + presentProperties();
    }

    public static final class Builder {
        private final UpdateAssetTypeRequest request = new UpdateAssetTypeRequest();

        private Builder() {
        }

        public Builder categoryId(Long categoryId) {
            request.setCategoryId(categoryId);
            return this;
        }

        public Builder code(String code) {
            request.setCode(code);
            return this;
        }

        public Builder name(String name) {
            request.setName(name);
            return this;
        }

        public Builder manufacturer(String manufacturer) {
            request.setManufacturer(manufacturer);
            return this;
        }

        public Builder model(String model) {
            request.setModel(model);
            return this;
        }

        public Builder description(String description) {
            request.setDescription(description);
            return this;
        }

        public Builder inventoryMode(InventoryMode inventoryMode) {
            request.setInventoryMode(inventoryMode);
            return this;
        }

        public Builder borrowEligible(Boolean borrowEligible) {
            request.setBorrowEligible(borrowEligible);
            return this;
        }

        public Builder mandatoryCustodian(Boolean mandatoryCustodian) {
            request.setMandatoryCustodian(mandatoryCustodian);
            return this;
        }

        public UpdateAssetTypeRequest build() {
            UpdateAssetTypeRequest copy = new UpdateAssetTypeRequest();
            if (request.categoryIdPresent) {
                copy.setCategoryId(request.categoryId);
            }
            if (request.codePresent) {
                copy.setCode(request.code);
            }
            if (request.namePresent) {
                copy.setName(request.name);
            }
            if (request.manufacturerPresent) {
                copy.setManufacturer(request.manufacturer);
            }
            if (request.modelPresent) {
                copy.setModel(request.model);
            }
            if (request.descriptionPresent) {
                copy.setDescription(request.description);
            }
            if (request.inventoryModePresent) {
                copy.setInventoryMode(request.inventoryMode);
            }
            if (request.borrowEligiblePresent) {
                copy.setBorrowEligible(request.borrowEligible);
            }
            if (request.mandatoryCustodianPresent) {
                copy.setMandatoryCustodian(request.mandatoryCustodian);
            }
            return copy;
        }
    }
}
