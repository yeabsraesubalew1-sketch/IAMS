package et.edu.dbu.iams.server.audit;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
}
