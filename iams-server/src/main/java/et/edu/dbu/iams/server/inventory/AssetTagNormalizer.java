package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Canonical Institutional Asset Tag normalizer and format validator.
 * Trims leading/trailing whitespace, enforces {@code ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$},
 * and produces {@code asset_tag_canonical = asset_tag.toUpperCase(Locale.ROOT)}.
 */
public final class AssetTagNormalizer {

    public static final Pattern VALID_TAG_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");

    private AssetTagNormalizer() {
    }

    public static NormalizedAssetTag normalize(String rawTag) {
        if (rawTag == null || rawTag.isBlank()) {
            throw ApiException.validation("assetTag is required.", Map.of("field", "assetTag"));
        }
        String trimmed = rawTag.trim();
        if (trimmed.length() > 64 || !VALID_TAG_PATTERN.matcher(trimmed).matches()) {
            throw ApiException.validation(
                    "assetTag must be 1..64 characters starting with alphanumeric and containing only letters, digits, '.', '_', or '-'.",
                    Map.of("field", "assetTag", "value", trimmed)
            );
        }
        return new NormalizedAssetTag(trimmed, trimmed.toUpperCase(Locale.ROOT));
    }

    public record NormalizedAssetTag(String displayTag, String canonicalTag) {
    }
}
