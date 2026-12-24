package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.DerivedAvailabilityDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Parameterized JDBC repository for {@code individual_asset}.
 * Exposes zero {@code DELETE} statements and preserves canonical tag uniqueness.
 */
public class IndividualAssetRepository {

    private static final String TABLE_COLUMNS = """
            asset_id, asset_tag, asset_tag_canonical, serial_number, asset_type_id, acquisition_line_id,
            operational_state, asset_condition, allocation_state, reviewer_hold_active, reviewer_hold_reason,
            responsible_department_id, individual_custodian_user_id, location_id, verification_state,
            last_verified_at_utc, retired_at_utc, created_by_user_id, updated_by_user_id,
            created_at_utc, updated_at_utc
            """;

    private static final String DTO_FROM_JOINS = """
            FROM individual_asset ia
            JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
            JOIN asset_category ac ON ac.category_id = at.category_id
            JOIN acquisition_line al ON al.acquisition_line_id = ia.acquisition_line_id
            JOIN acquisition aq ON aq.acquisition_id = al.acquisition_id
            JOIN location loc ON loc.location_id = ia.location_id
            LEFT JOIN department dept ON dept.department_id = ia.responsible_department_id
            LEFT JOIN user_account cust ON cust.user_id = ia.individual_custodian_user_id
            """;

    private static final String DTO_SELECT = """
            SELECT ia.asset_id,
                   ia.asset_tag,
                   ia.asset_tag_canonical,
                   ia.serial_number,
                   ia.asset_type_id,
                   at.type_name AS asset_type_name,
                   at.category_id,
                   ac.category_name,
                   at.borrow_eligible,
                   at.mandatory_custodian,
                   ia.acquisition_line_id,
                   al.acquisition_id,
                   aq.acquisition_code,
                   ia.operational_state,
                   ia.asset_condition,
                   ia.allocation_state,
                   ia.reviewer_hold_active,
                   ia.reviewer_hold_reason,
                   ia.responsible_department_id,
                   dept.department_name AS responsible_department_name,
                   ia.individual_custodian_user_id,
                   cust.display_name AS individual_custodian_name,
                   ia.location_id,
                   loc.location_name,
                   ia.verification_state,
                   ia.last_verified_at_utc,
                   ia.retired_at_utc,
                   ia.created_by_user_id,
                   ia.updated_by_user_id,
                   ia.created_at_utc,
                   ia.updated_at_utc
            """ + DTO_FROM_JOINS;

    public IndividualAssetRecord insertCentralPoolAsset(
            Connection connection,
            String assetTag,
            String assetTagCanonical,
            String serialNumber,
            long assetTypeId,
            long acquisitionLineId,
            AssetCondition condition,
            long locationId,
            long actorUserId,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(condition, "condition must not be null");
        Objects.requireNonNull(now, "now must not be null");

        String sql = """
                INSERT INTO individual_asset (
                    asset_tag, asset_tag_canonical, serial_number, asset_type_id, acquisition_line_id,
                    operational_state, asset_condition, allocation_state, reviewer_hold_active, reviewer_hold_reason,
                    responsible_department_id, individual_custodian_user_id, location_id, verification_state,
                    last_verified_at_utc, retired_at_utc, created_by_user_id, updated_by_user_id,
                    created_at_utc, updated_at_utc
                ) VALUES (
                    ?, ?, ?, ?, ?,
                    'IN_SERVICE', ?, 'UNALLOCATED', 0, NULL,
                    NULL, NULL, ?, 'PENDING',
                    NULL, NULL, ?, ?,
                    ?, ?
                )
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, assetTag);
            stmt.setString(2, assetTagCanonical);
            if (serialNumber == null) {
                stmt.setNull(3, Types.VARCHAR);
            } else {
                stmt.setString(3, serialNumber);
            }
            stmt.setLong(4, assetTypeId);
            stmt.setLong(5, acquisitionLineId);
            stmt.setString(6, condition.name());
            stmt.setLong(7, locationId);
            stmt.setLong(8, actorUserId);
            stmt.setLong(9, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 10, now);
            JdbcSupport.setUtcTimestamp(stmt, 11, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated asset_id.", null);
                }
                long assetId = keys.getLong(1);
                return new IndividualAssetRecord(
                        assetId,
                        assetTag,
                        assetTagCanonical,
                        serialNumber,
                        assetTypeId,
                        acquisitionLineId,
                        OperationalState.IN_SERVICE,
                        condition,
                        AllocationState.UNALLOCATED,
                        false,
                        null,
                        null,
                        null,
                        locationId,
                        VerificationState.PENDING,
                        null,
                        null,
                        actorUserId,
                        actorUserId,
                        now,
                        now
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Institutional asset tag already exists: " + assetTag,
                        Map.of("offendingAssetTag", assetTag)
                );
            }
            throw InventorySqlSupport.translateException("Failed to insert individual asset.", ex);
        }
    }

    public boolean existsByCanonicalTag(Connection connection, String canonicalTag) {
        String sql = "SELECT 1 FROM individual_asset WHERE asset_tag_canonical = ? LIMIT 1";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, canonicalTag);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to check existing asset tag.", ex);
        }
    }

    public Optional<IndividualAssetRecord> findById(Connection connection, long assetId) {
        String sql = "SELECT " + TABLE_COLUMNS + " FROM individual_asset WHERE asset_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRecord(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load individual asset.", ex);
        }
    }

    /**
     * Non-locking lookup of current {@code location_id} values for {@code assetIds}, used strictly as a
     * pre-read hint so SPI gateways can lock physical {@code location} rows in ascending
     * {@code location_id} order before locking {@code individual_asset} rows. Callers MUST verify after
     * locking assets that no asset moved into an unlocked location concurrently.
     */
    /**
     * Non-locking lookup of current parent dependency IDs ({@code location_id},
     * {@code responsible_department_id}, {@code individual_custodian_user_id}) for {@code assetIds},
     * used strictly as a pre-read hint so SPI gateways can lock {@code user_account ASC},
     * {@code location ASC}, and {@code department ASC} rows before locking {@code individual_asset}
     * rows. Callers MUST verify after locking assets that no dependency changed concurrently to an
     * unlocked parent row.
     */
    public List<AssetLockHints> findLockHintsByAssetIds(Connection connection, List<Long> assetIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetIds == null || assetIds.isEmpty()) {
            return List.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(assetIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT asset_id, location_id, responsible_department_id, individual_custodian_user_id "
                + "FROM individual_asset WHERE asset_id IN ("
                + placeholders + ") ORDER BY asset_id ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                List<AssetLockHints> hints = new ArrayList<>();
                while (rs.next()) {
                    hints.add(new AssetLockHints(
                            rs.getLong("asset_id"),
                            rs.getLong("location_id"),
                            rs.getObject("responsible_department_id", Long.class),
                            rs.getObject("individual_custodian_user_id", Long.class)
                    ));
                }
                return Collections.unmodifiableList(hints);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load individual asset parent dependencies.", ex);
        }
    }

    /**
     * Additive non-locking lookup of {@code asset_type_id}, {@code category_id}, {@code location_id},
     * {@code responsible_department_id}, and {@code individual_custodian_user_id} for {@code assetIds},
     * used strictly as a pre-read hint by typed SPI locking before acquiring parent locks in canonical
     * {@code user_account -> asset_category -> asset_type -> location -> department -> individual_asset} order.
     */
    public List<TypedAssetLockHints> findTypedLockHintsByAssetIds(Connection connection, List<Long> assetIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetIds == null || assetIds.isEmpty()) {
            return List.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(assetIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT ia.asset_id, ia.asset_type_id, at.category_id, ia.location_id, "
                + "ia.responsible_department_id, ia.individual_custodian_user_id "
                + "FROM individual_asset ia "
                + "INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id "
                + "WHERE ia.asset_id IN (" + placeholders + ") ORDER BY ia.asset_id ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                List<TypedAssetLockHints> hints = new ArrayList<>();
                while (rs.next()) {
                    hints.add(new TypedAssetLockHints(
                            rs.getLong("asset_id"),
                            rs.getLong("asset_type_id"),
                            rs.getLong("category_id"),
                            rs.getLong("location_id"),
                            rs.getObject("responsible_department_id", Long.class),
                            rs.getObject("individual_custodian_user_id", Long.class)
                    ));
                }
                return Collections.unmodifiableList(hints);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load typed individual asset parent dependencies.", ex);
        }
    }

    public Map<Long, Long> findLocationsByAssetIds(Connection connection, List<Long> assetIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(assetIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT asset_id, location_id FROM individual_asset WHERE asset_id IN ("
                + placeholders + ") ORDER BY asset_id ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                Map<Long, Long> locations = new LinkedHashMap<>();
                while (rs.next()) {
                    locations.put(rs.getLong("asset_id"), rs.getLong("location_id"));
                }
                return Collections.unmodifiableMap(locations);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load individual asset locations.", ex);
        }
    }

    public List<IndividualAssetRecord> lockByIdsForUpdate(Connection connection, List<Long> assetIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetIds == null || assetIds.isEmpty()) {
            return List.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(assetIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT " + TABLE_COLUMNS + " FROM individual_asset WHERE asset_id IN ("
                + placeholders + ") ORDER BY asset_id ASC FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                List<IndividualAssetRecord> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(mapRecord(rs));
                }
                return Collections.unmodifiableList(rows);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to lock individual asset rows.", ex);
        }
    }

    public IndividualAssetRecord updateState(
            Connection connection,
            long assetId,
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            boolean reviewerHoldActive,
            String reviewerHoldReason,
            Long responsibleDepartmentId,
            Long individualCustodianUserId,
            long locationId,
            VerificationState verificationState,
            Instant lastVerifiedAtUtc,
            Instant retiredAtUtc,
            long updatedByUserId,
            Instant updatedAtUtc
    ) {
        String sql = """
                UPDATE individual_asset
                SET operational_state = ?,
                    asset_condition = ?,
                    allocation_state = ?,
                    reviewer_hold_active = ?,
                    reviewer_hold_reason = ?,
                    responsible_department_id = ?,
                    individual_custodian_user_id = ?,
                    location_id = ?,
                    verification_state = ?,
                    last_verified_at_utc = ?,
                    retired_at_utc = ?,
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE asset_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, operationalState.name());
            stmt.setString(2, condition.name());
            stmt.setString(3, allocationState.name());
            stmt.setInt(4, reviewerHoldActive ? 1 : 0);
            setNullableString(stmt, 5, reviewerHoldReason);
            setNullableLong(stmt, 6, responsibleDepartmentId);
            setNullableLong(stmt, 7, individualCustodianUserId);
            stmt.setLong(8, locationId);
            stmt.setString(9, verificationState.name());
            JdbcSupport.setUtcTimestamp(stmt, 10, lastVerifiedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 11, retiredAtUtc);
            stmt.setLong(12, updatedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 13, updatedAtUtc);
            stmt.setLong(14, assetId);
            int updated = stmt.executeUpdate();
            if (updated != 1) {
                throw new DatabaseException("Failed to update individual asset " + assetId, null);
            }
            return findById(connection, assetId)
                    .orElseThrow(() -> new DatabaseException("Updated individual asset disappeared: " + assetId, null));
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to update individual asset state.", ex);
        }
    }

    public Optional<IndividualAssetDto> findDtoById(Connection connection, long assetId) {
        String sql = DTO_SELECT + " WHERE ia.asset_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapDto(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load individual asset detail.", ex);
        }
    }

    public IndividualAssetListResponse searchDtos(
            Connection connection,
            InventoryCollectionScope scope,
            SearchCriteria criteria,
            int page,
            int size
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(criteria, "criteria must not be null");

        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE ");
        where.append(scope.appendSqlPredicate(
                "ia.responsible_department_id",
                "at.category_id",
                "ia.individual_custodian_user_id",
                params
        ));

        if (criteria.centralPoolOnly()) {
            where.append(" AND ia.responsible_department_id IS NULL");
        } else if (criteria.departmentId() != null) {
            where.append(" AND ia.responsible_department_id = ?");
            params.add(criteria.departmentId());
        }
        if (criteria.categoryId() != null) {
            where.append(" AND at.category_id = ?");
            params.add(criteria.categoryId());
        }
        if (criteria.assetTypeId() != null) {
            where.append(" AND ia.asset_type_id = ?");
            params.add(criteria.assetTypeId());
        }
        if (criteria.locationId() != null) {
            where.append(" AND ia.location_id = ?");
            params.add(criteria.locationId());
        }
        if (criteria.custodianUserId() != null) {
            where.append(" AND ia.individual_custodian_user_id = ?");
            params.add(criteria.custodianUserId());
        }
        if (criteria.operationalState() != null) {
            where.append(" AND ia.operational_state = ?");
            params.add(criteria.operationalState().name());
        }
        if (criteria.condition() != null) {
            where.append(" AND ia.asset_condition = ?");
            params.add(criteria.condition().name());
        }
        if (criteria.allocationState() != null) {
            where.append(" AND ia.allocation_state = ?");
            params.add(criteria.allocationState().name());
        }
        if (criteria.verificationState() != null) {
            where.append(" AND ia.verification_state = ?");
            params.add(criteria.verificationState().name());
        }
        if (criteria.reviewerHoldActive() != null) {
            where.append(" AND ia.reviewer_hold_active = ?");
            params.add(criteria.reviewerHoldActive() ? 1 : 0);
        }
        if (criteria.assetTag() != null && !criteria.assetTag().isBlank()) {
            where.append(" AND ia.asset_tag_canonical LIKE ?");
            params.add("%" + InventorySqlSupport.escapeLikePattern(
                    criteria.assetTag().trim().toUpperCase(Locale.ROOT)) + "%");
        }
        if (criteria.serialNumber() != null && !criteria.serialNumber().isBlank()) {
            where.append(" AND UPPER(ia.serial_number) LIKE ?");
            params.add("%" + InventorySqlSupport.escapeLikePattern(
                    criteria.serialNumber().trim().toUpperCase(Locale.ROOT)) + "%");
        }

        long totalElements = executeCount(connection, "SELECT COUNT(*) " + DTO_FROM_JOINS + where, params);
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + size - 1) / size);
        long offset = (long) page * (long) size;

        String querySql = DTO_SELECT + where + " ORDER BY ia.asset_id DESC LIMIT ? OFFSET ?";
        List<IndividualAssetDto> items = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(querySql)) {
            int idx = bindParams(stmt, params);
            stmt.setInt(idx++, size);
            stmt.setLong(idx, offset);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    items.add(mapDto(rs));
                }
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to search individual assets.", ex);
        }
        return new IndividualAssetListResponse(items, page, size, totalElements, totalPages);
    }

    private static long executeCount(Connection connection, String sql, List<Object> params) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            bindParams(stmt, params);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to count individual assets.", ex);
        }
    }

    private static int bindParams(PreparedStatement stmt, List<Object> params) throws SQLException {
        int idx = 1;
        for (Object param : params) {
            stmt.setObject(idx++, param);
        }
        return idx;
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }

    private static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }

    private static IndividualAssetRecord mapRecord(ResultSet rs) throws SQLException {
        return new IndividualAssetRecord(
                rs.getLong("asset_id"),
                rs.getString("asset_tag"),
                rs.getString("asset_tag_canonical"),
                rs.getString("serial_number"),
                rs.getLong("asset_type_id"),
                rs.getLong("acquisition_line_id"),
                OperationalState.valueOf(rs.getString("operational_state")),
                AssetCondition.valueOf(rs.getString("asset_condition")),
                AllocationState.valueOf(rs.getString("allocation_state")),
                rs.getInt("reviewer_hold_active") == 1,
                rs.getString("reviewer_hold_reason"),
                rs.getObject("responsible_department_id", Long.class),
                rs.getObject("individual_custodian_user_id", Long.class),
                rs.getLong("location_id"),
                VerificationState.valueOf(rs.getString("verification_state")),
                JdbcSupport.getUtcInstant(rs, "last_verified_at_utc"),
                JdbcSupport.getUtcInstant(rs, "retired_at_utc"),
                rs.getLong("created_by_user_id"),
                rs.getLong("updated_by_user_id"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static IndividualAssetDto mapDto(ResultSet rs) throws SQLException {
        OperationalState operationalState = OperationalState.valueOf(rs.getString("operational_state"));
        AssetCondition condition = AssetCondition.valueOf(rs.getString("asset_condition"));
        AllocationState allocationState = AllocationState.valueOf(rs.getString("allocation_state"));
        boolean reviewerHoldActive = rs.getInt("reviewer_hold_active") == 1;
        Long responsibleDeptId = rs.getObject("responsible_department_id", Long.class);
        boolean borrowEligible = rs.getInt("borrow_eligible") == 1;
        DerivedAvailabilityDto availability = DerivedAvailabilityEvaluator.evaluate(
                operationalState,
                condition,
                allocationState,
                reviewerHoldActive,
                responsibleDeptId,
                borrowEligible
        );
        return new IndividualAssetDto(
                rs.getLong("asset_id"),
                rs.getString("asset_tag"),
                rs.getString("asset_tag_canonical"),
                rs.getString("serial_number"),
                rs.getLong("asset_type_id"),
                rs.getString("asset_type_name"),
                rs.getLong("category_id"),
                rs.getString("category_name"),
                borrowEligible,
                rs.getInt("mandatory_custodian") == 1,
                rs.getLong("acquisition_line_id"),
                rs.getLong("acquisition_id"),
                rs.getString("acquisition_code"),
                operationalState,
                condition,
                allocationState,
                reviewerHoldActive,
                rs.getString("reviewer_hold_reason"),
                responsibleDeptId,
                rs.getString("responsible_department_name"),
                rs.getObject("individual_custodian_user_id", Long.class),
                rs.getString("individual_custodian_name"),
                rs.getLong("location_id"),
                rs.getString("location_name"),
                VerificationState.valueOf(rs.getString("verification_state")),
                JdbcSupport.getUtcInstant(rs, "last_verified_at_utc"),
                JdbcSupport.getUtcInstant(rs, "retired_at_utc"),
                availability,
                rs.getLong("created_by_user_id"),
                rs.getLong("updated_by_user_id"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    public record AssetLockHints(
            long assetId,
            long locationId,
            Long responsibleDepartmentId,
            Long individualCustodianUserId
    ) {
    }

    public record TypedAssetLockHints(
            long assetId,
            long assetTypeId,
            long categoryId,
            long locationId,
            Long responsibleDepartmentId,
            Long individualCustodianUserId
    ) {
    }

    public record SearchCriteria(
            Long departmentId,
            Long categoryId,
            Long assetTypeId,
            Long locationId,
            Long custodianUserId,
            boolean centralPoolOnly,
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            VerificationState verificationState,
            Boolean reviewerHoldActive,
            String assetTag,
            String serialNumber
    ) {
    }
}
