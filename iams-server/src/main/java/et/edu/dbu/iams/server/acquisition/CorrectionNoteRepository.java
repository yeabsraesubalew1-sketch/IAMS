package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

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
import java.util.List;
import java.util.Optional;

/**
 * Parameterized JDBC repository for {@code acquisition_correction_note}.
 *
 * <p>Immutability invariant: never updates {@code before_*}, {@code after_*}, {@code reason},
 * or {@code submitted_by_*}; transitions only from {@code PENDING_APPROVAL}.
 */
public class CorrectionNoteRepository {

    private static final String SELECT_JOINED = """
            SELECT cn.correction_note_id,
                   cn.note_code,
                   cn.acquisition_id,
                   a.acquisition_code,
                   cn.acquisition_line_id,
                   l.line_number,
                   cn.correction_type,
                   cn.correction_status,
                   cn.requires_admin_approval,
                   cn.before_unit_cost,
                   cn.after_unit_cost,
                   cn.before_currency,
                   cn.after_currency,
                   cn.before_received_quantity,
                   cn.after_received_quantity,
                   cn.before_acquisition_date,
                   cn.after_acquisition_date,
                   cn.reason,
                   cn.submitted_by_user_id,
                   su.display_name AS submitted_by_display_name,
                   cn.submitted_by_person_id,
                   cn.submitted_at_utc,
                   cn.reviewed_by_user_id,
                   ru.display_name AS reviewed_by_display_name,
                   cn.reviewed_by_person_id,
                   cn.reviewed_at_utc,
                   cn.review_notes,
                   cn.applied_at_utc
            FROM acquisition_correction_note cn
            JOIN acquisition a ON a.acquisition_id = cn.acquisition_id
            LEFT JOIN acquisition_line l ON l.acquisition_line_id = cn.acquisition_line_id
            JOIN user_account su ON su.user_id = cn.submitted_by_user_id
            LEFT JOIN user_account ru ON ru.user_id = cn.reviewed_by_user_id
            """;

    /**
     * Generates the next per-acquisition correction note code while caller holds {@code acquisition FOR UPDATE}.
     */
    public String nextNoteCode(Connection connection, long acquisitionId) {
        String sql = "SELECT COUNT(*) + 1 FROM acquisition_correction_note WHERE acquisition_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                long seq = rs.getLong(1);
                return "CORR-%d-%03d".formatted(acquisitionId, seq);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to compute next correction note code.", ex);
        }
    }

    public boolean hasPendingCostCorrection(Connection connection, long acquisitionId, long acquisitionLineId) {
        String sql = """
                SELECT 1
                FROM acquisition_correction_note
                WHERE acquisition_id = ?
                  AND acquisition_line_id = ?
                  AND correction_type = 'COST_CORRECTION'
                  AND correction_status = 'PENDING_APPROVAL'
                LIMIT 1
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, acquisitionId);
            stmt.setLong(2, acquisitionLineId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to check pending cost corrections.", ex);
        }
    }

    public CorrectionNoteRecord insert(
            Connection connection,
            String noteCode,
            long acquisitionId,
            Long acquisitionLineId,
            CorrectionType correctionType,
            CorrectionStatus correctionStatus,
            boolean requiresAdminApproval,
            BigDecimal beforeUnitCost,
            BigDecimal afterUnitCost,
            String beforeCurrency,
            String afterCurrency,
            Integer beforeReceivedQuantity,
            Integer afterReceivedQuantity,
            LocalDate beforeAcquisitionDate,
            LocalDate afterAcquisitionDate,
            String reason,
            long submittedByUserId,
            String submittedByPersonId,
            Instant submittedAtUtc,
            Instant appliedAtUtc
    ) {
        String sql = """
                INSERT INTO acquisition_correction_note (
                    note_code, acquisition_id, acquisition_line_id,
                    correction_type, correction_status, requires_admin_approval,
                    before_unit_cost, after_unit_cost,
                    before_currency, after_currency,
                    before_received_quantity, after_received_quantity,
                    before_acquisition_date, after_acquisition_date,
                    reason,
                    submitted_by_user_id, submitted_by_person_id, submitted_at_utc,
                    applied_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, noteCode);
            stmt.setLong(2, acquisitionId);
            setNullableLong(stmt, 3, acquisitionLineId);
            stmt.setString(4, correctionType.name());
            stmt.setString(5, correctionStatus.name());
            stmt.setInt(6, requiresAdminApproval ? 1 : 0);
            setNullableBigDecimal(stmt, 7, beforeUnitCost);
            setNullableBigDecimal(stmt, 8, afterUnitCost);
            setNullableString(stmt, 9, beforeCurrency);
            setNullableString(stmt, 10, afterCurrency);
            setNullableInteger(stmt, 11, beforeReceivedQuantity);
            setNullableInteger(stmt, 12, afterReceivedQuantity);
            setNullableLocalDate(stmt, 13, beforeAcquisitionDate);
            setNullableLocalDate(stmt, 14, afterAcquisitionDate);
            stmt.setString(15, reason);
            stmt.setLong(16, submittedByUserId);
            stmt.setString(17, submittedByPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 18, submittedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 19, appliedAtUtc);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated correction_note_id.", null);
                }
                long noteId = keys.getLong(1);
                return findById(connection, noteId)
                        .orElseThrow(() -> new DatabaseException("Inserted correction note not found.", null));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to insert correction note.", ex);
        }
    }

    public Optional<CorrectionNoteRecord> findById(Connection connection, long noteId) {
        String sql = SELECT_JOINED + " WHERE cn.correction_note_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, noteId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load correction note.", ex);
        }
    }

    public Optional<CorrectionNoteRecord> lockByIdForUpdate(Connection connection, long noteId) {
        String sql = """
                SELECT correction_note_id,
                       note_code,
                       acquisition_id,
                       acquisition_line_id,
                       correction_type,
                       correction_status,
                       requires_admin_approval,
                       before_unit_cost,
                       after_unit_cost,
                       before_currency,
                       after_currency,
                       before_received_quantity,
                       after_received_quantity,
                       before_acquisition_date,
                       after_acquisition_date,
                       reason,
                       submitted_by_user_id,
                       submitted_by_person_id,
                       submitted_at_utc,
                       reviewed_by_user_id,
                       reviewed_by_person_id,
                       reviewed_at_utc,
                       review_notes,
                       applied_at_utc
                FROM acquisition_correction_note
                WHERE correction_note_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, noteId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long acquisitionId = rs.getLong("acquisition_id");
                Number lineIdNum = (Number) rs.getObject("acquisition_line_id");
                Long lineId = lineIdNum != null ? lineIdNum.longValue() : null;
                long submittedByUserId = rs.getLong("submitted_by_user_id");
                Number reviewerIdNum = (Number) rs.getObject("reviewed_by_user_id");
                Long reviewedByUserId = reviewerIdNum != null ? reviewerIdNum.longValue() : null;

                String acquisitionCode = loadAcquisitionCode(connection, acquisitionId);
                Integer lineNumber = lineId != null ? loadLineNumber(connection, lineId) : null;
                String submittedByDisplayName = loadUserDisplayName(connection, submittedByUserId);
                String reviewedByDisplayName = reviewedByUserId != null
                        ? loadUserDisplayName(connection, reviewedByUserId)
                        : null;

                Number beforeQty = (Number) rs.getObject("before_received_quantity");
                Number afterQty = (Number) rs.getObject("after_received_quantity");
                return Optional.of(new CorrectionNoteRecord(
                        rs.getLong("correction_note_id"),
                        rs.getString("note_code"),
                        acquisitionId,
                        acquisitionCode,
                        lineId,
                        lineNumber,
                        CorrectionType.valueOf(rs.getString("correction_type")),
                        CorrectionStatus.valueOf(rs.getString("correction_status")),
                        rs.getInt("requires_admin_approval") == 1,
                        rs.getBigDecimal("before_unit_cost"),
                        rs.getBigDecimal("after_unit_cost"),
                        rs.getString("before_currency"),
                        rs.getString("after_currency"),
                        beforeQty != null ? beforeQty.intValue() : null,
                        afterQty != null ? afterQty.intValue() : null,
                        getLocalDate(rs, "before_acquisition_date"),
                        getLocalDate(rs, "after_acquisition_date"),
                        rs.getString("reason"),
                        submittedByUserId,
                        submittedByDisplayName,
                        rs.getString("submitted_by_person_id"),
                        JdbcSupport.getUtcInstant(rs, "submitted_at_utc"),
                        reviewedByUserId,
                        reviewedByDisplayName,
                        rs.getString("reviewed_by_person_id"),
                        JdbcSupport.getUtcInstant(rs, "reviewed_at_utc"),
                        rs.getString("review_notes"),
                        JdbcSupport.getUtcInstant(rs, "applied_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock correction note row.", ex);
        }
    }

    private String loadAcquisitionCode(Connection connection, long acquisitionId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT acquisition_code FROM acquisition WHERE acquisition_id = ?")) {
            stmt.setLong(1, acquisitionId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString("acquisition_code") : "";
            }
        }
    }

    private Integer loadLineNumber(Connection connection, long lineId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT line_number FROM acquisition_line WHERE acquisition_line_id = ?")) {
            stmt.setLong(1, lineId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt("line_number") : null;
            }
        }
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

    public List<CorrectionNoteRecord> findByAcquisitionId(Connection connection, long acquisitionId) {
        return list(connection, null, null, acquisitionId);
    }

    public List<CorrectionNoteRecord> list(
            Connection connection,
            CorrectionStatus statusFilter,
            CorrectionType typeFilter,
            Long acquisitionId
    ) {
        StringBuilder sql = new StringBuilder(SELECT_JOINED).append(" WHERE 1=1");
        if (statusFilter != null) {
            sql.append(" AND cn.correction_status = ?");
        }
        if (typeFilter != null) {
            sql.append(" AND cn.correction_type = ?");
        }
        if (acquisitionId != null) {
            sql.append(" AND cn.acquisition_id = ?");
        }
        sql.append(" ORDER BY cn.submitted_at_utc DESC, cn.correction_note_id DESC");

        List<CorrectionNoteRecord> results = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (statusFilter != null) {
                stmt.setString(idx++, statusFilter.name());
            }
            if (typeFilter != null) {
                stmt.setString(idx++, typeFilter.name());
            }
            if (acquisitionId != null) {
                stmt.setLong(idx, acquisitionId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
            return results;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list correction notes.", ex);
        }
    }

    public boolean markApproved(
            Connection connection,
            long noteId,
            long reviewerUserId,
            String reviewerPersonId,
            String reviewNotes,
            Instant now
    ) {
        String sql = """
                UPDATE acquisition_correction_note
                SET correction_status = 'APPLIED',
                    reviewed_by_user_id = ?,
                    reviewed_by_person_id = ?,
                    reviewed_at_utc = ?,
                    review_notes = ?,
                    applied_at_utc = ?
                WHERE correction_note_id = ?
                  AND correction_status = 'PENDING_APPROVAL'
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, reviewerUserId);
            stmt.setString(2, reviewerPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            setNullableString(stmt, 4, reviewNotes);
            JdbcSupport.setUtcTimestamp(stmt, 5, now);
            stmt.setLong(6, noteId);
            return stmt.executeUpdate() == 1;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to approve correction note.", ex);
        }
    }

    public boolean markRejected(
            Connection connection,
            long noteId,
            long reviewerUserId,
            String reviewerPersonId,
            String reviewNotes,
            Instant now
    ) {
        String sql = """
                UPDATE acquisition_correction_note
                SET correction_status = 'REJECTED',
                    reviewed_by_user_id = ?,
                    reviewed_by_person_id = ?,
                    reviewed_at_utc = ?,
                    review_notes = ?
                WHERE correction_note_id = ?
                  AND correction_status = 'PENDING_APPROVAL'
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, reviewerUserId);
            stmt.setString(2, reviewerPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            setNullableString(stmt, 4, reviewNotes);
            stmt.setLong(5, noteId);
            return stmt.executeUpdate() == 1;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to reject correction note.", ex);
        }
    }

    public boolean markCancelled(Connection connection, long noteId, String reviewNotes) {
        String sql = """
                UPDATE acquisition_correction_note
                SET correction_status = 'CANCELLED',
                    review_notes = ?
                WHERE correction_note_id = ?
                  AND correction_status = 'PENDING_APPROVAL'
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableString(stmt, 1, reviewNotes);
            stmt.setLong(2, noteId);
            return stmt.executeUpdate() == 1;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to cancel correction note.", ex);
        }
    }

    private static CorrectionNoteRecord mapRow(ResultSet rs) throws SQLException {
        Number lineId = (Number) rs.getObject("acquisition_line_id");
        Number lineNumber = (Number) rs.getObject("line_number");
        Number beforeQty = (Number) rs.getObject("before_received_quantity");
        Number afterQty = (Number) rs.getObject("after_received_quantity");
        Number reviewerId = (Number) rs.getObject("reviewed_by_user_id");
        return new CorrectionNoteRecord(
                rs.getLong("correction_note_id"),
                rs.getString("note_code"),
                rs.getLong("acquisition_id"),
                rs.getString("acquisition_code"),
                lineId != null ? lineId.longValue() : null,
                lineNumber != null ? lineNumber.intValue() : null,
                CorrectionType.valueOf(rs.getString("correction_type")),
                CorrectionStatus.valueOf(rs.getString("correction_status")),
                rs.getInt("requires_admin_approval") == 1,
                rs.getBigDecimal("before_unit_cost"),
                rs.getBigDecimal("after_unit_cost"),
                rs.getString("before_currency"),
                rs.getString("after_currency"),
                beforeQty != null ? beforeQty.intValue() : null,
                afterQty != null ? afterQty.intValue() : null,
                getLocalDate(rs, "before_acquisition_date"),
                getLocalDate(rs, "after_acquisition_date"),
                rs.getString("reason"),
                rs.getLong("submitted_by_user_id"),
                rs.getString("submitted_by_display_name"),
                rs.getString("submitted_by_person_id"),
                JdbcSupport.getUtcInstant(rs, "submitted_at_utc"),
                reviewerId != null ? reviewerId.longValue() : null,
                rs.getString("reviewed_by_display_name"),
                rs.getString("reviewed_by_person_id"),
                JdbcSupport.getUtcInstant(rs, "reviewed_at_utc"),
                rs.getString("review_notes"),
                JdbcSupport.getUtcInstant(rs, "applied_at_utc")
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

    private static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }

    private static void setNullableInteger(PreparedStatement stmt, int idx, Integer value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.INTEGER);
        } else {
            stmt.setInt(idx, value);
        }
    }

    private static void setNullableBigDecimal(PreparedStatement stmt, int idx, BigDecimal value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.DECIMAL);
        } else {
            stmt.setBigDecimal(idx, value);
        }
    }

    private static void setNullableLocalDate(PreparedStatement stmt, int idx, LocalDate value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.DATE);
        } else {
            stmt.setString(idx, value.toString());
        }
    }
}
