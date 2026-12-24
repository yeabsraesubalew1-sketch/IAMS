package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import et.edu.dbu.iams.contracts.OperationalRoleCode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Local desktop persistence for named custom role presets (~/.iams/role-presets.json).
 * Keeps built-in presets locked while allowing admins to save, rename, and delete custom combos.
 */
public final class CustomRolePresetStore {

    public record CustomPreset(
            String name,
            Set<OperationalRoleCode> roles,
            boolean institutionWideScope
    ) {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private final Path storagePath;

    public CustomRolePresetStore() {
        this(Path.of(System.getProperty("user.home"), ".iams", "role-presets.json"));
    }

    public CustomRolePresetStore(Path storagePath) {
        this.storagePath = storagePath;
    }

    public synchronized List<CustomPreset> loadAll() {
        if (!Files.exists(storagePath)) {
            return List.of();
        }
        try {
            List<CustomPreset> loaded = MAPPER.readValue(
                    storagePath.toFile(),
                    new TypeReference<List<CustomPreset>>() {}
            );
            if (loaded == null) return List.of();
            return loaded.stream()
                    .filter(p -> p != null && p.name() != null && !p.name().isBlank() && p.roles() != null && !p.roles().isEmpty())
                    .map(p -> new CustomPreset(p.name().trim(), new LinkedHashSet<>(p.roles()), p.institutionWideScope()))
                    .sorted(Comparator.comparing(CustomPreset::name, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    public synchronized void save(CustomPreset preset) throws IOException {
        if (preset == null || preset.name() == null || preset.name().isBlank()) {
            throw new IllegalArgumentException("Preset name is required.");
        }
        if (preset.roles() == null || preset.roles().isEmpty()) {
            throw new IllegalArgumentException("Select at least one role before saving a preset.");
        }
        List<CustomPreset> all = new ArrayList<>(loadAll());
        String trimmed = preset.name().trim();
        all.removeIf(p -> p.name().equalsIgnoreCase(trimmed));
        all.add(new CustomPreset(trimmed, new LinkedHashSet<>(preset.roles()), preset.institutionWideScope()));
        all.sort(Comparator.comparing(CustomPreset::name, String.CASE_INSENSITIVE_ORDER));
        writeAll(all);
    }

    public synchronized void rename(String oldName, String newName) throws IOException {
        if (newName == null || newName.isBlank()) {
            throw new IllegalArgumentException("New preset name is required.");
        }
        String trimmedNew = newName.trim();
        List<CustomPreset> all = new ArrayList<>(loadAll());
        boolean exists = all.stream().anyMatch(p -> p.name().equalsIgnoreCase(trimmedNew) && !p.name().equalsIgnoreCase(oldName));
        if (exists) {
            throw new IllegalArgumentException("A custom preset named '" + trimmedNew + "' already exists.");
        }
        boolean found = false;
        for (int i = 0; i < all.size(); i++) {
            CustomPreset p = all.get(i);
            if (p.name().equalsIgnoreCase(oldName)) {
                all.set(i, new CustomPreset(trimmedNew, p.roles(), p.institutionWideScope()));
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalArgumentException("Preset '" + oldName + "' was not found.");
        }
        all.sort(Comparator.comparing(CustomPreset::name, String.CASE_INSENSITIVE_ORDER));
        writeAll(all);
    }

    public synchronized void delete(String name) throws IOException {
        List<CustomPreset> all = new ArrayList<>(loadAll());
        all.removeIf(p -> p.name().equalsIgnoreCase(name));
        writeAll(all);
    }

    private void writeAll(List<CustomPreset> presets) throws IOException {
        Path parent = storagePath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        MAPPER.writeValue(storagePath.toFile(), presets);
    }
}
