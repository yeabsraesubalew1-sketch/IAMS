package et.edu.dbu.iams.server.audit;

import et.edu.dbu.iams.server.json.JsonCodec;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditEventTest {

    @Test
    void buildsImmutableEventWithNullableActorReferences() {
        Instant now = Instant.parse("2026-12-04T21:15:30.123456Z");
        AuditEvent event = AuditEvent.builder()
                .occurredAt(now)
                .actorType("SYSTEM")
                .actingUserId(null)
                .institutionalPersonId(null)
                .category(AuditCategory.SYSTEM)
                .actionType("STARTUP_CHECK")
                .targetEntityType("APPLICATION")
                .targetEntityId("iams-server")
                .beforeSummary(null)
                .afterSummary(Map.of("status", "UP"))
                .reason("Health probe")
                .requestId("req-abc-123")
                .build();

        assertNull(event.actingUserId());
        assertNull(event.institutionalPersonId());
        assertEquals(AuditCategory.SYSTEM, event.category());
        assertEquals("UP", event.afterSummary().get("status"));
        assertThrows(UnsupportedOperationException.class, () -> event.afterSummary().put("x", "y"));
    }

    @Test
    void rejectsSensitiveKeysInBeforeAndAfterSummaries() {
        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("USER")
                .category(AuditCategory.AUTHENTICATION)
                .actionType("LOGIN")
                .targetEntityType("SESSION")
                .afterSummary(Map.of("password", "raw-secret"))
                .requestId("req-1")
                .build());

        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("USER")
                .category(AuditCategory.AUTHENTICATION)
                .actionType("LOGIN")
                .targetEntityType("SESSION")
                .beforeSummary(Map.of("nested", Map.of("sessionToken", "abc")))
                .requestId("req-2")
                .build());
    }

    @Test
    void rejectsMissingMandatoryFields() {
        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType(" ")
                .category(AuditCategory.BUSINESS)
                .actionType("CREATE")
                .targetEntityType("ASSET")
                .requestId("req-3")
                .build());

        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("SYSTEM")
                .category(AuditCategory.BUSINESS)
                .actionType("CREATE")
                .targetEntityType("ASSET")
                .requestId("")
                .build());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deeplyCopiesAndProtectsNestedMapsCollectionsAndArraysFromMutation() {
        Map<String, Object> nestedMap = new LinkedHashMap<>();
        nestedMap.put("room", "Lab-101");

        List<Object> nestedList = new ArrayList<>();
        nestedList.add("item-1");
        nestedList.add(nestedMap);

        String[] tagsArray = new String[]{"AST-001", "AST-002"};

        Map<String, Object> topLevel = new LinkedHashMap<>();
        topLevel.put("location", nestedMap);
        topLevel.put("items", nestedList);
        topLevel.put("tags", tagsArray);
        topLevel.put("nullableField", null);

        AuditEvent event = AuditEvent.builder()
                .actorType("SYSTEM")
                .category(AuditCategory.BUSINESS)
                .actionType("DEEP_COPY_CHECK")
                .targetEntityType("ASSET")
                .afterSummary(topLevel)
                .requestId("req-deep-1")
                .build();

        // Mutate caller-owned top-level map, nested map, nested list, and array after construction
        topLevel.put("injected", "bad");
        nestedMap.put("room", "TAMPERED");
        nestedList.add("item-2");
        tagsArray[0] = "TAMPERED-TAG";

        Map<String, Object> storedLocation = (Map<String, Object>) event.afterSummary().get("location");
        List<Object> storedItems = (List<Object>) event.afterSummary().get("items");
        List<Object> storedTags = (List<Object>) event.afterSummary().get("tags");

        assertEquals(4, event.afterSummary().size());
        assertEquals("Lab-101", storedLocation.get("room"));
        assertEquals(2, storedItems.size());
        assertEquals("AST-001", storedTags.get(0));
        assertNull(event.afterSummary().get("nullableField"));

        // Returned nested maps and collections must reject subsequent mutations
        assertThrows(UnsupportedOperationException.class, () -> storedLocation.put("x", "y"));
        assertThrows(UnsupportedOperationException.class, () -> storedItems.add("x"));
        assertThrows(UnsupportedOperationException.class, () -> storedTags.set(0, "x"));

        // Serializes cleanly to JSON
        String json = JsonCodec.toJson(event.afterSummary());
        assertTrue(json.contains("\"Lab-101\""));
        assertTrue(json.contains("\"AST-001\""));
    }

    @Test
    void rejectsSensitiveKeysInsideNestedCollectionsAndArraysAndRejectsMutableTypes() {
        List<Object> collectionWithSecret = List.of(Map.of("nested", List.of(Map.of("token", "secret-jwt"))));
        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("USER")
                .category(AuditCategory.AUTHENTICATION)
                .actionType("LOGIN")
                .targetEntityType("SESSION")
                .afterSummary(Map.of("entries", collectionWithSecret))
                .requestId("req-col-secret")
                .build());

        Object[] arrayWithSecret = new Object[]{Map.of("password_hash", "hash-val")};
        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("USER")
                .category(AuditCategory.AUTHENTICATION)
                .actionType("LOGIN")
                .targetEntityType("SESSION")
                .beforeSummary(Map.of("items", arrayWithSecret))
                .requestId("req-arr-secret")
                .build());

        assertThrows(IllegalArgumentException.class, () -> AuditEvent.builder()
                .actorType("SYSTEM")
                .category(AuditCategory.SYSTEM)
                .actionType("CHECK")
                .targetEntityType("SERVER")
                .afterSummary(Map.of("mutable", new StringBuilder("abc")))
                .requestId("req-mutable")
                .build());
    }
}
