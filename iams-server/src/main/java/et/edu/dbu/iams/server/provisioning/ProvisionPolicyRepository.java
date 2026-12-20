package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ProvisionPoliciesResponse;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads/updates M06 global defaults in {@code system_policy} and per-category overrides
 * in {@code provision_policy_override}.
 */
public class ProvisionPolicyRepository {

    public static final String KEY_DEFAULT_DAYS = "PROVISION_DEFAULT_RESERVATION_DAYS";
    public static final String KEY_MAX_EXTENSIONS = "PROVISION_MAX_RESERVATION_EXTENSIONS";
    public static final String KEY_MAX_EXT_DAYS = "PROVISION_MAX_EXTENSION_DAYS";

    public record EffectivePolicy(int defaultReservationDays, int maxReservationExtensions, int maxExtensionDays) {
    }

    public ProvisionPoliciesResponse.GlobalProvisionPolicyDto getGlobal(Connection connection, boolean forShare) {
        String sql = "SELECT policy_key, numeric_value, updated_at_utc FROM system_policy "
                + "WHERE policy_key IN (?, ?, ?)" + (forShare ? " FOR SHARE" : "");
        Map<String, Integer> values = new HashMap<>();
        Instant latest = null;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, KEY_DEFAULT_DAYS);
            stmt.setString(2, KEY_MAX_EXTENSIONS);
            stmt.setString(3, KEY_MAX_EXT_DAYS);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    values.put(rs.getString("policy_key"), rs.getInt("numeric_value"));
                    Instant ts = JdbcSupport.getUtcTimestamp(rs, "updated_at_utc");
                    if (ts != null && (latest == null || ts.isAfter(latest))) {
                        latest = ts;
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load global provision policy.", ex);
        }
        return new ProvisionPoliciesResponse.GlobalProvisionPolicyDto(
                values.getOrDefault(KEY_DEFAULT_DAYS, 7),
                values.getOrDefault(KEY_MAX_EXTENSIONS, 2),
                values.getOrDefault(KEY_MAX_EXT_DAYS, 7),
                latest
        );
    }

    public void updateGlobal(
            Connection connection,
            int defaultDays,
            int maxExtensions,
            int maxExtensionDays,
            long actorUserId,
            Instant now
    ) {
        String sql = "UPDATE system_policy SET numeric_value = ?, updated_by_user_id = ?, updated_at_utc = ? WHERE policy_key = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            updateOne(stmt, KEY_DEFAULT_DAYS, defaultDays, actorUserId, now);
            updateOne(stmt, KEY_MAX_EXTENSIONS, maxExtensions, actorUserId, now);
            updateOne(stmt, KEY_MAX_EXT_DAYS, maxExtensionDays, actorUserId, now);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update global provision policy.", ex);
        }
    }

    private static void updateOne(PreparedStatement stmt, String key, int value, long actorUserId, Instant now)
            throws SQLException {
        stmt.setInt(1, value);
        stmt.setLong(2, actorUserId);
        JdbcSupport.setUtcTimestamp(stmt, 3, now);
        stmt.setString(4, key);
        stmt.executeUpdate();
    }

    public List<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> listCategoryOverrides(
            Connection connection,
            ProvisionPoliciesResponse.GlobalProvisionPolicyDto global
    ) {
        String sql = """
                SELECT ppo.category_id, ac.category_name, ppo.default_reservation_days,
                       ppo.max_reservation_extensions, ppo.max_extension_days, ppo.updated_at_utc
                FROM provision_policy_override ppo
                JOIN asset_category ac ON ac.category_id = ppo.category_id
                ORDER BY ac.category_name ASC
                """;
        List<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> list = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                Integer dDays = getNullableInt(rs, "default_reservation_days");
                Integer mExt = getNullableInt(rs, "max_reservation_extensions");
                Integer mExtDays = getNullableInt(rs, "max_extension_days");
                list.add(new ProvisionPoliciesResponse.CategoryProvisionPolicyDto(
                        rs.getLong("category_id"),
                        rs.getString("category_name"),
                        dDays,
                        mExt,
                        mExtDays,
                        dDays != null ? dDays : global.defaultReservationDays(),
                        mExt != null ? mExt : global.maxReservationExtensions(),
                        mExtDays != null ? mExtDays : global.maxExtensionDays(),
                        JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load category provision policy overrides.", ex);
        }
        return list;
    }

    public void upsertCategoryOverride(
            Connection connection,
            long categoryId,
            Integer defaultDays,
            Integer maxExtensions,
            Integer maxExtensionDays,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_policy_override (
                    category_id, default_reservation_days, max_reservation_extensions,
                    max_extension_days, updated_by_user_id, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    default_reservation_days = VALUES(default_reservation_days),
                    max_reservation_extensions = VALUES(max_reservation_extensions),
                    max_extension_days = VALUES(max_extension_days),
                    updated_by_user_id = VALUES(updated_by_user_id),
                    updated_at_utc = VALUES(updated_at_utc)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            setNullableInt(stmt, 2, defaultDays);
            setNullableInt(stmt, 3, maxExtensions);
            setNullableInt(stmt, 4, maxExtensionDays);
            stmt.setLong(5, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to upsert category provision policy override.", ex);
        }
    }

    public EffectivePolicy resolveEffectivePolicy(Connection connection, long categoryId) {
        ProvisionPoliciesResponse.GlobalProvisionPolicyDto global = getGlobal(connection, true);
        String sql = """
                SELECT default_reservation_days, max_reservation_extensions, max_extension_days
                FROM provision_policy_override
                WHERE category_id = ?
                FOR SHARE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return new EffectivePolicy(
                            global.defaultReservationDays(),
                            global.maxReservationExtensions(),
                            global.maxExtensionDays()
                    );
                }
                Integer dDays = getNullableInt(rs, "default_reservation_days");
                Integer mExt = getNullableInt(rs, "max_reservation_extensions");
                Integer mExtDays = getNullableInt(rs, "max_extension_days");
                return new EffectivePolicy(
                        dDays != null ? dDays : global.defaultReservationDays(),
                        mExt != null ? mExt : global.maxReservationExtensions(),
                        mExtDays != null ? mExtDays : global.maxExtensionDays()
                );
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to resolve effective provision policy.", ex);
        }
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullableInt(PreparedStatement stmt, int idx, Integer val) throws SQLException {
        if (val == null) {
            stmt.setNull(idx, Types.INTEGER);
        } else {
            stmt.setInt(idx, val);
        }
    }
}
