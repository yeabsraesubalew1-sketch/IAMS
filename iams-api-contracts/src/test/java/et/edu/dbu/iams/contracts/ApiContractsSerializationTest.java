package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void apiErrorResponseMatchesCanonicalJsonStructure() throws Exception {
        Map<String, Object> details = new HashMap<>();
        details.put("field", "assetTag");
        details.put("reason", "must not be blank");

        ApiErrorResponse original = ApiErrorResponse.of(
                ApiErrorCodes.VALIDATION_ERROR,
                "The supplied request is invalid.",
                "req-uuid-123",
                details
        );

        String json = mapper.writeValueAsString(original);
        JsonNode root = mapper.readTree(json);

        assertTrue(root.has("error"));
        JsonNode err = root.get("error");
        assertEquals("VALIDATION_ERROR", err.get("code").asText());
        assertEquals("The supplied request is invalid.", err.get("message").asText());
        assertEquals("req-uuid-123", err.get("requestId").asText());
        assertEquals("assetTag", err.get("details").get("field").asText());

        ApiErrorResponse roundTrip = mapper.readValue(json, ApiErrorResponse.class);
        assertEquals(original, roundTrip);
    }

    @Test
    void healthResponsesSerializeAndDeserializeIsoTimestamps() throws Exception {
        Instant now = Instant.parse("2026-12-04T20:00:00.123456Z");
        LiveHealthResponse live = new LiveHealthResponse(
                HealthStatus.UP, "iams-server", "1.0.0-M00", now, "req-1"
        );
        String liveJson = mapper.writeValueAsString(live);
        assertTrue(liveJson.contains("2026-12-04T20:00:00.123456Z"));
        assertEquals(live, mapper.readValue(liveJson, LiveHealthResponse.class));

        ReadyHealthResponse ready = new ReadyHealthResponse(
                HealthStatus.DOWN,
                "iams-server",
                "1.0.0-M00",
                now,
                "req-2",
                Map.of("database", new HealthCheckItem(HealthStatus.DOWN, "Unavailable"))
        );
        String readyJson = mapper.writeValueAsString(ready);
        ReadyHealthResponse readyParsed = mapper.readValue(readyJson, ReadyHealthResponse.class);
        assertEquals(ready, readyParsed);
        assertThrows(UnsupportedOperationException.class,
                () -> readyParsed.checks().put("other", new HealthCheckItem(HealthStatus.UP, "x")));
    }
}
