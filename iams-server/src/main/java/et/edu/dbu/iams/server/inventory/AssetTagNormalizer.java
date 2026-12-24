package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Canonical Institutional Asset Tag normalizer, format validator, and auto-generation helper.
 * Trims leading/trailing whitespace, enforces {@code ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$},
 * and produces {@code asset_tag_canonical = asset_tag.toUpperCase(Locale.ROOT)}.
 *
 * <p>Auto-generated tags follow {@code <INST_CODE>-<TYPE_SEGMENT>-<0001>} (expanding naturally
 * beyond 4 digits past 9,999).
 */
public final class AssetTagNormalizer {

    public static final String DEFAULT_INSTITUTION_PREFIX = "DBU";
    public static final Pattern VALID_TAG_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    public static final Pattern VALID_INSTITUTION_PREFIX = Pattern.compile("^[A-Z0-9]{2,12}$");
    private static final int MAX_TYPE_SEGMENT_LENGTH = 16;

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

    /**
     * Validates and normalizes an institution prefix (defaults to {@code DBU} when blank).
     */
    public static String resolveInstitutionPrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return DEFAULT_INSTITUTION_PREFIX;
        }
        String candidate = rawPrefix.trim().toUpperCase(Locale.ROOT);
        if (!VALID_INSTITUTION_PREFIX.matcher(candidate).matches()) {
            throw new IllegalArgumentException(
                    "Institution tag prefix must be 2..12 uppercase ASCII letters or digits: " + candidate);
        }
        return candidate;
    }

    /**
     * Derives a safe uppercase tag segment (max 16 chars, no leading/trailing/double dashes)
     * from {@code asset_type.code}, falling back to {@code asset_type.name}, then {@code T<id>}.
     */
    public static String deriveTypeSegment(String assetTypeCode, String assetTypeName, long assetTypeId) {
        String source = (assetTypeCode != null && !assetTypeCode.isBlank())
                ? assetTypeCode
                : (assetTypeName != null ? assetTypeName : "");
        String cleaned = source.trim().toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (cleaned.length() > MAX_TYPE_SEGMENT_LENGTH) {
            cleaned = cleaned.substring(0, MAX_TYPE_SEGMENT_LENGTH).replaceAll("-+$", "");
        }
        if (cleaned.isEmpty()) {
            cleaned = "T" + Math.max(1L, assetTypeId);
            if (cleaned.length() > MAX_TYPE_SEGMENT_LENGTH) {
                cleaned = cleaned.substring(0, MAX_TYPE_SEGMENT_LENGTH);
            }
        }
        return cleaned;
    }

    /**
     * Formats and validates a generated asset tag {@code <PREFIX>-<SEGMENT>-<0001>}.
     */
    public static NormalizedAssetTag formatGeneratedTag(String institutionPrefix, String typeSegment, long sequenceNumber) {
        if (sequenceNumber < 1L) {
            throw new IllegalArgumentException("sequenceNumber must be >= 1");
        }
        String prefix = resolveInstitutionPrefix(institutionPrefix);
        String segment = deriveTypeSegment(typeSegment, null, 1L);
        String formatted = String.format(Locale.ROOT, "%s-%s-%04d", prefix, segment, sequenceNumber);
        return normalize(formatted);
    }

    public record NormalizedAssetTag(String displayTag, String canonicalTag) {
    }
}
