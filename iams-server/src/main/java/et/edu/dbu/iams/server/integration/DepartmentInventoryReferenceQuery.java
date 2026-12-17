package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * M02-owned transactional guard invoked by {@code DepartmentService.archiveDepartment} after locking
 * the target {@code department (Level 11 FOR UPDATE)} to verify whether active inventory or open
 * movement/transfer workflows depend on that department.
 *
 * <p>Implementations MUST execute on the caller's transaction connection in canonical lock order:
 * {@code quantity_stock_bucket (Level 12) -> individual_asset (Level 13) -> asset_transfer (Level 14)}.
 */
public interface DepartmentInventoryReferenceQuery {

    boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId);
}
