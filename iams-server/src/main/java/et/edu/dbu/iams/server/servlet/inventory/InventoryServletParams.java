package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Locale;
import java.util.Map;

/**
 * Shared path-segment and query parameter parsers for M04 inventory servlets.
 */
final class InventoryServletParams {

    private InventoryServletParams() {
    }

    static String[] extractSegments(HttpServletRequest req, String basePath) {
        String rel = AuthenticationFilter.relativePath(req);
        if (basePath.equals(rel) || (basePath + "/").equals(rel)) {
            return new String[0];
        }
        String prefix = basePath + "/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested inventory endpoint does not exist.");
        }
        String tail = rel.substring(prefix.length());
        while (tail.endsWith("/")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        if (tail.isEmpty()) {
            return new String[0];
        }
        return tail.split("/");
    }

    static Long parseOptionalPositiveId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(raw.trim());
            if (id <= 0) {
                throw ApiException.validation(field + " must be positive.", Map.of("field", field));
            }
            return id;
        } catch (NumberFormatException ex) {
            throw ApiException.validation(field + " must be a positive integer.", Map.of("field", field));
        }
    }

    static Integer parseOptionalInt(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw ApiException.validation(field + " must be an integer.", Map.of("field", field));
        }
    }

    static boolean parseOptionalBoolean(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return true;
        }
        if ("false".equals(normalized)) {
            return false;
        }
        throw ApiException.validation(field + " must be true or false.", Map.of("field", field));
    }

    static Boolean parseOptionalNullableBoolean(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return parseOptionalBoolean(raw, field);
    }
}
