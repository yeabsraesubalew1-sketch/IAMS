package et.edu.dbu.iams.server.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.server.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Centralized Jackson JSON configuration and servlet request/response helpers.
 */
public final class JsonCodec {

    private static final ObjectMapper MAPPER = createObjectMapper();

    private JsonCodec() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static <T> T readJson(HttpServletRequest request, Class<T> type) throws IOException {
        try (InputStream in = request.getInputStream()) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                throw ApiException.malformedJson("Request body must not be empty.");
            }
            return readJson(new String(bytes, StandardCharsets.UTF_8), type);
        }
    }

    public static <T> T readJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            throw ApiException.malformedJson("JSON payload must not be empty.");
        }
        try {
            return MAPPER.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw ApiException.malformedJson("Malformed JSON request payload.");
        }
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON payload", ex);
        }
    }

    public static void writeJson(HttpServletResponse response, int status, Object payload) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(TransportHeaders.CONTENT_TYPE_JSON);
        MAPPER.writeValue(response.getWriter(), payload);
    }

    private static ObjectMapper createObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        return mapper;
    }
}
