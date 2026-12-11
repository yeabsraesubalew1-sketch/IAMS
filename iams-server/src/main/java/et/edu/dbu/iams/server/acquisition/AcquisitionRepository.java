package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Parameterized JDBC repository for {@code acquisition_code_sequence}, {@code acquisition},
 * {@code acquisition_line}, and append-only {@code acquisition_delivery}.
 *
 * <p>Immutability invariant: exposes zero {@code UPDATE} statements touching Tier 1 committed
 * columns and zero {@code UPDATE}/{@code DELETE} statements on {@code acquisition_delivery}.
 */
public class AcquisitionRepository {

    private static final String SELECT_HEADER = """
            SELECT a.acquisition_id,
                   a.acquisition_code,
                   a.acquisition_code_canonical,
                   a.acquisition_type,
                   a.original_acquisition_date,
                   a.effective_acquisition_date,
                   a.source_details,
                   a.notes,
                   a.created_by_user_id,
                   u.display_name AS created_by_display_name,
                   a.created_at_utc,
                   a.updated_at_utc
            FROM acquisition a
            JOIN user_account u ON u.user_id = a.created_by_user_id
            """;

    private static final String SELECT_LINE = """
            SELECT l.acquisition_line_id,
                   l.acquisition_id,
                   l.line_number,
                   l.asset_type_id,
                   t.type_name AS asset_type_name,
                   t.category_id,
                   c.category_name,
                   t.inventory_mode,
                   t.borrow_eligible,
                   t.mandatory_custodian,
                   l.original_unit_cost,
                   l.original_currency,
                   l.effective_unit_cost,
                   l.effective_currency,
                   l.expected_quantity,
                   l.cumulative_received_quantity,
                   l.cumulative_registered_quantity,
                   l.originating_provision_request_line_id,
                   l.line_notes,
                   l.created_at_utc,
                   l.updated_at_utc
            FROM acquisition_line l
            JOIN asset_type t ON t.asset_type_id = l.asset_type_id
            JOIN asset_category c ON c.category_id = t.category_id
            """;

    /**
     * Atomically allocates the next {@code ACQ-<YYYY>-<NNNN>} code using a row lock on
     * {@code acquisition_code_sequence} (Global Lock Hierarchy step 3).
     */
    public String nextAcquisitionCode(Connection connection, int sequenceYear) {
        String ensureSql = """
                INSERT INTO acquisition_code_sequence (sequence_year, last_sequence)
                VALUES (?, 0)
                ON DUPLICATE KEY UPDATE sequence_year = sequence_year
                """;
        try (PreparedStatement ensureStmt = connection.prepareStatement(ensureSql)) {
            ensureStmt.setInt(1, sequenceYear);
            ensureStmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to initialize acquisition code sequence.", ex);
        }

        long current = 0L;
        String lockSql = "SELECT last_sequence FROM acquisition_code_sequence WHERE sequence_year = ? FOR UPDATE";
        try (PreparedStatement lockStmt = connection.prepareStatement(lockSql)) {
            lockStmt.setInt(1, sequenceYear);
            try (ResultSet rs = lockStmt.executeQuery()) {
                if (rs.next()) {
                    current = rs.getLong("last_sequence");
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock acquisition code sequence.", ex);
        }

        long next = current + 1L;
        String candidate = formatSequenceCode(sequenceYear, next);
        while (existsByCanonicalCode(connection, candidate)) {
            next++;
            candidate = formatSequenceCode(sequenceYear, next);
        }

        String updateSql = "UPDATE acquisition_code_sequence SET last_sequence = ? WHERE sequence_year = ?";
        try (PreparedStatement updateStmt = connection.prepareStatement(updateSql)) {
            updateStmt.setLong(1, next);
            updateStmt.setInt(2, sequenceYear);
            updateStmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to advance acquisition code sequence.", ex);
        }
        return candidate;
    }

    public AcquisitionRecord insertAcquisition(
            Connection connection,
            String acquisitionCode,
            String acquisitionCodeCanonical,
            AcquisitionType acquisitionType,
            LocalDate acquisitionDate,
            String sourceDetails,
            String notes,
            long createdByUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO acquisition (
                    acquisition_code, acquisition_code_canonical, acquisition_type,
                    original_acquisition_date, effective_acquisition_date,
                    source_details, notes, created_by_user_id, created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, acquisitionCode);
            stmt.setString(2, acquisitionCodeCanonical);
            stmt.setString(3, acquisitionType.name());
            stmt.setString(4, acquisitionDate.toString());
            stmt.setString(5, acquisitionDate.toString());
            stmt.setString(6, sourceDetails);
            setNullableString(stmt, 7, notes);
            stmt.setLong(8, createdByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 9, now);
            JdbcSupport.setUtcTimestamp(stmt, 10, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated acquisition_id.", null);
                }
                long acquisitionId = keys.getLong(1);
                return findById(connection, acquisitionId)
                        .orElseThrow(() -> new DatabaseException("Inserted acquisition not found.", null));
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw ApiException.conflict("An acquisition with code '" + acquisitionCode + "' already exists.");
            }
            throw new DatabaseException("Failed to insert acquisition.", ex);
        }
    }

    public AcquisitionLineRecord insertLine(
            Connection connection,
            long acquisitionId,
            int lineNumber,
            long assetTypeId,
            BigDecimal unitCost,
            String currency,
            Integer expectedQuantity,
            int initialReceivedQuantity,
            Long originatingProvisionRequestLineId,
            String lineNotes,
            Instant now
    ) {
        String sql = """
                INSERT INTO acquisition_line (
                    acquisition_id, line_number, asset_type_id,
                    original_unit_cost, original_currency,
                    effective_unit_cost, effective_currency,
                    expected_quantity, cumulative_received_quantity, cumulative_registered_quantity,
                    originating_provision_request_line_id, line_notes,
                    created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, acquisitionId);
            stmt.setInt(2, lineNumber);
            stmt.setLong(3, assetTypeId);
            stmt.setBigDecimal(4, unitCost);
            stmt.setString(5, currency);
            stmt.setBigDecimal(6, unitCost);
            stmt.setString(7, currency);
            setNullableInteger(stmt, 8, expectedQuantity);
            stmt.setInt(9, initialReceivedQuantity);
            setNullableLong(stmt, 10, originatingProvisionRequestLineId);
            setNullableString(stmt, 11, lineNotes);
            JdbcSupport.setUtcTimestamp(stmt, 12, now);
            JdbcSupport.setUtcTimestamp(stmt, 13, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated acquisition_line_id.", null);
                }
                long lineId = keys.getLong(1);
                return findLineById(connection, lineId)
                        .orElseThrow(() -> new DatabaseException("Inserted acquisition line not found.", null));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to insert acquisition line.", ex);
        }
    }

    public AcquisitionDeliveryRecord insertDelivery(
            Connection connection,
            long acquisitionLineId,
            int deliverySequence,
            LocalDate deliveryDate,
            int quantityReceived,
            String deliveryReference,
            String notes,
            long recordedByUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO acquisition_delivery (
                    acquisition_line_id, delivery_sequence, delivery_date,
                    quantity_received, delivery_reference, notes,
                    recorded_by_user_id, recorded_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, acquisitionLineId);
            stmt.setInt(2, deliverySequence);
            stmt.setString(3, deliveryDate.toString());
            stmt.setInt(4, quantityReceived);
            setNullableString(stmt, 5, deliveryReference);
            setNullableString(stmt, 6, notes);
            stmt.setLong(7, recordedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 8, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated delivery_id.", null);
                }
                long deliveryId = keys.getLong(1);
                return findDeliveryById(connection, deliveryId)
                        .orElseThrow(() -> new DatabaseException("Inserted acquisition delivery not found.", null));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to insert acquisition delivery.", ex);
        }
    }

    public Optional<AcquisitionRecord> findById(Connection connection, long acquisitionId) {
        String sql = SELECT_HEADER + " WHERE a.acquisition_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapHeader(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load acquisition.", ex);
        }
    }

    public Optional<AcquisitionRecord> lockAcquisitionForUpdate(Connection connection, long acquisitionId) {
        String sql = """
                SELECT acquisition_id,
                       acquisition_code,
                       acquisition_code_canonical,
                       acquisition_type,
                       original_acquisition_date,
                       effective_acquisition_date,
                       source_details,
                       notes,
                       created_by_user_id,
                       created_at_utc,
                       updated_at_utc
                FROM acquisition
                WHERE acquisition_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long createdByUserId = rs.getLong("created_by_user_id");
                String displayName = loadUserDisplayName(connection, createdByUserId);
                return Optional.of(new AcquisitionRecord(
                        rs.getLong("acquisition_id"),
                        rs.getString("acquisition_code"),
                        rs.getString("acquisition_code_canonical"),
                        AcquisitionType.valueOf(rs.getString("acquisition_type")),
                        getLocalDate(rs, "original_acquisition_date"),
                        getLocalDate(rs, "effective_acquisition_date"),
                        rs.getString("source_details"),
                        rs.getString("notes"),
                        createdByUserId,
                        displayName,
                        JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                        JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock acquisition row.", ex);
        }
    }

    public Optional<AcquisitionLineRecord> findLineById(Connection connection, long lineId) {
        String sql = SELECT_LINE + " WHERE l.acquisition_line_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, lineId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapLine(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load acquisition line.", ex);
        }
    }

    public Optional<AcquisitionLineRecord> lockLineForUpdate(Connection connection, long lineId) {
        String sql = """
                SELECT acquisition_line_id,
                       acquisition_id,
                       line_number,
                       asset_type_id,
                       original_unit_cost,
                       original_currency,
                       effective_unit_cost,
                       effective_currency,
                       expected_quantity,
                       cumulative_received_quantity,
                       cumulative_registered_quantity,
                       originating_provision_request_line_id,
                       line_notes,
                       created_at_utc,
                       updated_at_utc
                FROM acquisition_line
                WHERE acquisition_line_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, lineId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapBaseLineWithLookup(connection, rs));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock acquisition line row.", ex);
        }
    }

    public List<AcquisitionLineRecord> findLinesByAcquisitionId(Connection connection, long acquisitionId) {
        String sql = SELECT_LINE + " WHERE l.acquisition_id = ? ORDER BY l.line_number ASC, l.acquisition_line_id ASC";
        List<AcquisitionLineRecord> lines = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    lines.add(mapLine(rs));
                }
            }
            return lines;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list acquisition lines.", ex);
        }
    }

    public List<AcquisitionLineRecord> lockLinesByAcquisitionForUpdate(Connection connection, long acquisitionId) {
        String sql = """
                SELECT acquisition_line_id,
                       acquisition_id,
                       line_number,
                       asset_type_id,
                       original_unit_cost,
                       original_currency,
                       effective_unit_cost,
                       effective_currency,
                       expected_quantity,
                       cumulative_received_quantity,
                       cumulative_registered_quantity,
                       originating_provision_request_line_id,
                       line_notes,
                       created_at_utc,
                       updated_at_utc
                FROM acquisition_line
                WHERE acquisition_id = ?
                ORDER BY acquisition_line_id ASC
                FOR UPDATE
                """;
        List<AcquisitionLineRecord> lines = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    lines.add(mapBaseLineWithLookup(connection, rs));
                }
            }
            return lines;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock acquisition lines.", ex);
        }
    }

    public Map<Long, List<AcquisitionDeliveryRecord>> findDeliveriesByLineIds(
            Connection connection,
            List<Long> lineIds
    ) {
        if (lineIds == null || lineIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = lineIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT d.delivery_id,
                       d.acquisition_line_id,
                       d.delivery_sequence,
                       d.delivery_date,
                       d.quantity_received,
                       d.delivery_reference,
                       d.notes,
                       d.recorded_by_user_id,
                       u.display_name AS recorded_by_display_name,
                       d.recorded_at_utc
                FROM acquisition_delivery d
                JOIN user_account u ON u.user_id = d.recorded_by_user_id
                WHERE d.acquisition_line_id IN (%s)
                ORDER BY d.acquisition_line_id ASC, d.delivery_sequence ASC
                """.formatted(placeholders);
        Map<Long, List<AcquisitionDeliveryRecord>> grouped = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long lineId : lineIds) {
                stmt.setLong(idx++, lineId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    AcquisitionDeliveryRecord rec = mapDelivery(rs);
                    grouped.computeIfAbsent(rec.acquisitionLineId(), k -> new ArrayList<>()).add(rec);
                }
            }
            return grouped;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load acquisition deliveries.", ex);
        }
    }

    public int nextDeliverySequence(Connection connection, long lineId) {
        String sql = "SELECT COALESCE(MAX(delivery_sequence), 0) + 1 FROM acquisition_delivery WHERE acquisition_line_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, lineId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to compute next delivery sequence.", ex);
        }
    }

    public void updateReceivedQuantity(Connection connection, long lineId, int newCumulativeReceived, Instant now) {
        String sql = """
                UPDATE acquisition_line
                SET cumulative_received_quantity = ?,
                    updated_at_utc = ?
                WHERE acquisition_line_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setInt(1, newCumulativeReceived);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update cumulative received quantity.", ex);
        }
    }

    public void updateRegisteredQuantity(Connection connection, long lineId, int newCumulativeRegistered, Instant now) {
        String sql = """
                UPDATE acquisition_line
                SET cumulative_registered_quantity = ?,
                    updated_at_utc = ?
                WHERE acquisition_line_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setInt(1, newCumulativeRegistered);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update cumulative registered quantity.", ex);
        }
    }

    public void updateHeaderNotes(Connection connection, long acquisitionId, String notes, Instant now) {
        String sql = "UPDATE acquisition SET notes = ?, updated_at_utc = ? WHERE acquisition_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableString(stmt, 1, notes);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, acquisitionId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update acquisition notes.", ex);
        }
    }

    public void updateLineNotes(Connection connection, long lineId, String lineNotes, Instant now) {
        String sql = "UPDATE acquisition_line SET line_notes = ?, updated_at_utc = ? WHERE acquisition_line_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableString(stmt, 1, lineNotes);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update acquisition line notes.", ex);
        }
    }

    public void updateEffectiveAcquisitionDate(
            Connection connection,
            long acquisitionId,
            LocalDate newEffectiveDate,
            Instant now
    ) {
        String sql = """
                UPDATE acquisition
                SET effective_acquisition_date = ?,
                    updated_at_utc = ?
                WHERE acquisition_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, newEffectiveDate.toString());
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, acquisitionId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update effective acquisition date.", ex);
        }
    }

    public void updateEffectiveCost(
            Connection connection,
            long lineId,
            BigDecimal newUnitCost,
            String newCurrency,
            Instant now
    ) {
        String sql = """
                UPDATE acquisition_line
                SET effective_unit_cost = ?,
                    effective_currency = ?,
                    updated_at_utc = ?
                WHERE acquisition_line_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setBigDecimal(1, newUnitCost);
            stmt.setString(2, newCurrency);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            stmt.setLong(4, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update effective unit cost.", ex);
        }
    }

    public List<AcquisitionSummaryDto> listSummaries(
            Connection connection,
            String searchQuery,
            AcquisitionType typeFilter,
            Long categoryId,
            Long assetTypeId,
            LocalDate fromDate,
            LocalDate toDate,
            boolean pendingRegistrationOnly
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.acquisition_id,
                       a.acquisition_code,
                       a.acquisition_type,
                       a.original_acquisition_date,
                       a.effective_acquisition_date,
                       a.source_details,
                       a.notes,
                       a.created_by_user_id,
                       u.display_name AS created_by_display_name,
                       a.created_at_utc,
                       a.updated_at_utc,
                       (SELECT COUNT(*) FROM acquisition_line l WHERE l.acquisition_id = a.acquisition_id) AS line_count,
                       (SELECT SUM(l.expected_quantity)
                        FROM acquisition_line l
                        WHERE l.acquisition_id = a.acquisition_id AND l.expected_quantity IS NOT NULL) AS total_expected_qty,
                       (SELECT COALESCE(SUM(l.cumulative_received_quantity), 0)
                        FROM acquisition_line l
                        WHERE l.acquisition_id = a.acquisition_id) AS total_received_qty,
                       (SELECT COALESCE(SUM(l.cumulative_registered_quantity), 0)
                        FROM acquisition_line l
                        WHERE l.acquisition_id = a.acquisition_id) AS total_registered_qty,
                       (SELECT COUNT(*)
                        FROM acquisition_correction_note cn
                        WHERE cn.acquisition_id = a.acquisition_id
                          AND cn.correction_type = 'COST_CORRECTION'
                          AND cn.correction_status = 'PENDING_APPROVAL') AS pending_cost_corr_count
                FROM acquisition a
                JOIN user_account u ON u.user_id = a.created_by_user_id
                WHERE 1=1
                """);

        List<Object> params = new ArrayList<>();
        if (searchQuery != null && !searchQuery.isBlank()) {
            sql.append("""
                     AND (LOWER(a.acquisition_code) LIKE ? ESCAPE '!'
                          OR LOWER(a.source_details) LIKE ? ESCAPE '!'
                          OR LOWER(COALESCE(a.notes, '')) LIKE ? ESCAPE '!')
                    """);
            String pattern = AcquisitionNormalizer.escapeLikePattern(searchQuery);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (typeFilter != null) {
            sql.append(" AND a.acquisition_type = ?");
            params.add(typeFilter.name());
        }
        if (categoryId != null) {
            sql.append("""
                     AND EXISTS (
                         SELECT 1
                         FROM acquisition_line l
                         JOIN asset_type t ON t.asset_type_id = l.asset_type_id
                         WHERE l.acquisition_id = a.acquisition_id
                           AND t.category_id = ?
                     )
                    """);
            params.add(categoryId);
        }
        if (assetTypeId != null) {
            sql.append("""
                     AND EXISTS (
                         SELECT 1
                         FROM acquisition_line l
                         WHERE l.acquisition_id = a.acquisition_id
                           AND l.asset_type_id = ?
                     )
                    """);
            params.add(assetTypeId);
        }
        if (fromDate != null) {
            sql.append(" AND a.effective_acquisition_date >= ?");
            params.add(fromDate.toString());
        }
        if (toDate != null) {
            sql.append(" AND a.effective_acquisition_date <= ?");
            params.add(toDate.toString());
        }
        if (pendingRegistrationOnly) {
            sql.append("""
                     AND EXISTS (
                         SELECT 1
                         FROM acquisition_line l
                         WHERE l.acquisition_id = a.acquisition_id
                           AND l.cumulative_registered_quantity < l.cumulative_received_quantity
                     )
                    """);
        }
        sql.append(" ORDER BY a.effective_acquisition_date DESC, a.acquisition_id DESC");

        List<AcquisitionSummaryDto> summaries = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object val = params.get(i);
                if (val instanceof Long l) {
                    stmt.setLong(i + 1, l);
                } else {
                    stmt.setString(i + 1, Objects.toString(val));
                }
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Number expectedNum = (Number) rs.getObject("total_expected_qty");
                    Integer totalExpected = expectedNum != null ? expectedNum.intValue() : null;
                    summaries.add(new AcquisitionSummaryDto(
                            rs.getLong("acquisition_id"),
                            rs.getString("acquisition_code"),
                            AcquisitionType.valueOf(rs.getString("acquisition_type")),
                            getLocalDate(rs, "original_acquisition_date"),
                            getLocalDate(rs, "effective_acquisition_date"),
                            rs.getString("source_details"),
                            rs.getString("notes"),
                            rs.getInt("line_count"),
                            totalExpected,
                            rs.getInt("total_received_qty"),
                            rs.getInt("total_registered_qty"),
                            rs.getInt("pending_cost_corr_count"),
                            rs.getLong("created_by_user_id"),
                            rs.getString("created_by_display_name"),
                            JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                            JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                    ));
                }
            }
            return summaries;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list acquisitions.", ex);
        }
    }

    private Optional<AcquisitionDeliveryRecord> findDeliveryById(Connection connection, long deliveryId) {
        String sql = """
                SELECT d.delivery_id,
                       d.acquisition_line_id,
                       d.delivery_sequence,
                       d.delivery_date,
                       d.quantity_received,
                       d.delivery_reference,
                       d.notes,
                       d.recorded_by_user_id,
                       u.display_name AS recorded_by_display_name,
                       d.recorded_at_utc
                FROM acquisition_delivery d
                JOIN user_account u ON u.user_id = d.recorded_by_user_id
                WHERE d.delivery_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, deliveryId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapDelivery(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load acquisition delivery.", ex);
        }
    }

    private boolean existsByCanonicalCode(Connection connection, String canonicalCode) {
        String sql = "SELECT 1 FROM acquisition WHERE acquisition_code_canonical = ? LIMIT 1";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, canonicalCode);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to check acquisition code availability.", ex);
        }
    }

    private static String formatSequenceCode(int year, long seq) {
        return "ACQ-%04d-%04d".formatted(year, seq);
    }

    private String loadUserDisplayName(Connection connection, long userId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT display_name FROM user_account WHERE user_id = ?")) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString("display_name") : "";
            }
        }
    }

    private AcquisitionLineRecord mapBaseLineWithLookup(Connection connection, ResultSet rs) throws SQLException {
        long assetTypeId = rs.getLong("asset_type_id");
        String typeMetaSql = """
                SELECT t.type_name, t.category_id, c.category_name,
                       t.inventory_mode, t.borrow_eligible, t.mandatory_custodian
                FROM asset_type t
                JOIN asset_category c ON c.category_id = t.category_id
                WHERE t.asset_type_id = ?
                """;
        String typeName;
        long categoryId;
        String categoryName;
        InventoryMode mode;
        boolean borrowEligible;
        boolean mandatoryCustodian;
        try (PreparedStatement metaStmt = connection.prepareStatement(typeMetaSql)) {
            metaStmt.setLong(1, assetTypeId);
            try (ResultSet metaRs = metaStmt.executeQuery()) {
                if (!metaRs.next()) {
                    throw new DatabaseException("Referenced asset_type not found for line: " + assetTypeId, null);
                }
                typeName = metaRs.getString("type_name");
                categoryId = metaRs.getLong("category_id");
                categoryName = metaRs.getString("category_name");
                mode = InventoryMode.valueOf(metaRs.getString("inventory_mode"));
                borrowEligible = metaRs.getInt("borrow_eligible") == 1;
                mandatoryCustodian = metaRs.getInt("mandatory_custodian") == 1;
            }
        }
        Number expected = (Number) rs.getObject("expected_quantity");
        Number provLineId = (Number) rs.getObject("originating_provision_request_line_id");
        return new AcquisitionLineRecord(
                rs.getLong("acquisition_line_id"),
                rs.getLong("acquisition_id"),
                rs.getInt("line_number"),
                assetTypeId,
                typeName,
                categoryId,
                categoryName,
                mode,
                borrowEligible,
                mandatoryCustodian,
                rs.getBigDecimal("original_unit_cost"),
                rs.getString("original_currency"),
                rs.getBigDecimal("effective_unit_cost"),
                rs.getString("effective_currency"),
                expected != null ? expected.intValue() : null,
                rs.getInt("cumulative_received_quantity"),
                rs.getInt("cumulative_registered_quantity"),
                provLineId != null ? provLineId.longValue() : null,
                rs.getString("line_notes"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static AcquisitionRecord mapHeader(ResultSet rs) throws SQLException {
        return new AcquisitionRecord(
                rs.getLong("acquisition_id"),
                rs.getString("acquisition_code"),
                rs.getString("acquisition_code_canonical"),
                AcquisitionType.valueOf(rs.getString("acquisition_type")),
                getLocalDate(rs, "original_acquisition_date"),
                getLocalDate(rs, "effective_acquisition_date"),
                rs.getString("source_details"),
                rs.getString("notes"),
                rs.getLong("created_by_user_id"),
                rs.getString("created_by_display_name"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static AcquisitionLineRecord mapLine(ResultSet rs) throws SQLException {
        Number expected = (Number) rs.getObject("expected_quantity");
        Number provLineId = (Number) rs.getObject("originating_provision_request_line_id");
        return new AcquisitionLineRecord(
                rs.getLong("acquisition_line_id"),
                rs.getLong("acquisition_id"),
                rs.getInt("line_number"),
                rs.getLong("asset_type_id"),
                rs.getString("asset_type_name"),
                rs.getLong("category_id"),
                rs.getString("category_name"),
                InventoryMode.valueOf(rs.getString("inventory_mode")),
                rs.getInt("borrow_eligible") == 1,
                rs.getInt("mandatory_custodian") == 1,
                rs.getBigDecimal("original_unit_cost"),
                rs.getString("original_currency"),
                rs.getBigDecimal("effective_unit_cost"),
                rs.getString("effective_currency"),
                expected != null ? expected.intValue() : null,
                rs.getInt("cumulative_received_quantity"),
                rs.getInt("cumulative_registered_quantity"),
                provLineId != null ? provLineId.longValue() : null,
                rs.getString("line_notes"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static AcquisitionDeliveryRecord mapDelivery(ResultSet rs) throws SQLException {
        return new AcquisitionDeliveryRecord(
                rs.getLong("delivery_id"),
                rs.getLong("acquisition_line_id"),
                rs.getInt("delivery_sequence"),
                getLocalDate(rs, "delivery_date"),
                rs.getInt("quantity_received"),
                rs.getString("delivery_reference"),
                rs.getString("notes"),
                rs.getLong("recorded_by_user_id"),
                rs.getString("recorded_by_display_name"),
                JdbcSupport.getUtcInstant(rs, "recorded_at_utc")
        );
    }

    private static LocalDate getLocalDate(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        return raw != null ? LocalDate.parse(raw) : null;
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }

    private static void setNullableInteger(PreparedStatement stmt, int idx, Integer value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.INTEGER);
        } else {
            stmt.setInt(idx, value);
        }
    }

    private static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }
}
