package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class M02ContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void locationTypesAreFrozenToApprovedSixValues() {
        assertEquals(
                Set.of(
                        LocationType.SITE,
                        LocationType.BUILDING,
                        LocationType.FLOOR,
                        LocationType.ROOM,
                        LocationType.STORAGE_AREA,
                        LocationType.OTHER
                ),
                Set.of(LocationType.values())
        );
        assertEquals(6, LocationType.values().length);
    }

    @Test
    void departmentContractsSerializeImmutably() throws Exception {
        Instant now = Instant.parse("2026-12-08T12:00:00Z");
        DepartmentDto dept = new DepartmentDto(10L, "CS", "Computer Science", OrganizationStatus.ACTIVE, now, now);
        List<DepartmentDto> mutable = new ArrayList<>(List.of(dept));
        DepartmentListResponse list = new DepartmentListResponse(mutable);
        mutable.clear();

        assertEquals(1, list.departments().size());
        assertThrows(UnsupportedOperationException.class, () -> list.departments().add(dept));

        String json = mapper.writeValueAsString(list);
        assertEquals(list, mapper.readValue(json, DepartmentListResponse.class));

        CreateDepartmentRequest createReq = new CreateDepartmentRequest("CS", "Computer Science");
        assertEquals(createReq, mapper.readValue(mapper.writeValueAsString(createReq), CreateDepartmentRequest.class));

        UpdateDepartmentRequest updateReq = new UpdateDepartmentRequest("CS", "Computer Science & IT");
        assertEquals(updateReq, mapper.readValue(mapper.writeValueAsString(updateReq), UpdateDepartmentRequest.class));

        ArchiveOrganizationRequest archiveReq = new ArchiveOrganizationRequest("Restructured");
        assertEquals(archiveReq, mapper.readValue(mapper.writeValueAsString(archiveReq), ArchiveOrganizationRequest.class));
    }

    @Test
    void locationContractsSerializeImmutably() throws Exception {
        Instant now = Instant.parse("2026-12-08T12:00:00Z");
        LocationDto root = new LocationDto(
                1L, null, null, LocationType.SITE, "Main Campus", "MAIN",
                "Primary campus", OrganizationStatus.ACTIVE, "Main Campus", 0, 1, 1, now, now
        );
        LocationDto room = new LocationDto(
                4L, 2L, "Engineering Block", LocationType.ROOM, "Lab 101", null,
                "Networking laboratory", OrganizationStatus.ACTIVE, "Main Campus / Engineering Block / Lab 101", 2, 0, 0, now, now
        );
        List<LocationDto> mutable = new ArrayList<>(List.of(root, room));
        LocationListResponse response = new LocationListResponse(mutable);
        mutable.clear();

        assertEquals(2, response.locations().size());
        assertThrows(UnsupportedOperationException.class, () -> response.locations().add(root));

        String json = mapper.writeValueAsString(response);
        assertEquals(response, mapper.readValue(json, LocationListResponse.class));

        CreateLocationRequest createReq = new CreateLocationRequest(
                2L, LocationType.OTHER, "Chemistry Wet Lab", "LAB-CHEM", "Science block laboratory");
        assertEquals(createReq, mapper.readValue(mapper.writeValueAsString(createReq), CreateLocationRequest.class));

        UpdateLocationRequest updateReq = new UpdateLocationRequest(
                null, LocationType.BUILDING, "Engineering Block", "ENG-B1", "Updated");
        assertEquals(updateReq, mapper.readValue(mapper.writeValueAsString(updateReq), UpdateLocationRequest.class));
    }
}
