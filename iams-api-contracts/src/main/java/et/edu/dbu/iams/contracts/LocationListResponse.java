package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection envelope for physical location listing and hierarchy queries.
 */
public record LocationListResponse(List<LocationDto> locations) {

    public LocationListResponse {
        locations = ContractCollections.immutableList(locations);
    }
}
