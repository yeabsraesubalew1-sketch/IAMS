package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC repository for descriptive {@code user_affiliation} associations.
 */
public class UserAffiliationRepository {

    public Set<AffiliationCode> findAffiliations(Connection connection, long userId) {
        Map<Long, Set<AffiliationCode>> map = findAffiliationsForUsers(connection, Set.of(userId));
        return map.getOrDefault(userId, Set.of());
    }

    public Map<Long, Set<AffiliationCode>> findAffiliationsForUsers(Connection connection, Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = userIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT user_id, affiliation_code FROM user_affiliation WHERE user_id IN ("
                + placeholders + ") ORDER BY affiliation_code ASC";

        Map<Long, Set<AffiliationCode>> result = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long userId : userIds) {
                stmt.setLong(idx++, userId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long uid = rs.getLong("user_id");
                    AffiliationCode code = AffiliationCode.valueOf(rs.getString("affiliation_code"));
                    result.computeIfAbsent(uid, k -> EnumSet.noneOf(AffiliationCode.class)).add(code);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load user affiliations.", ex);
        }
        Map<Long, Set<AffiliationCode>> immutable = new LinkedHashMap<>();
        result.forEach((k, v) -> immutable.put(k, Collections.unmodifiableSet(v)));
        return immutable;
    }

    public void replaceAffiliations(
            Connection connection,
            long userId,
            Set<AffiliationCode> affiliations,
            Instant now
    ) {
        String deleteSql = "DELETE FROM user_affiliation WHERE user_id = ?";
        try (PreparedStatement del = connection.prepareStatement(deleteSql)) {
            del.setLong(1, userId);
            del.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to clear previous affiliations.", ex);
        }

        if (affiliations == null || affiliations.isEmpty()) {
            return;
        }
        String insertSql = """
                INSERT INTO user_affiliation (user_id, affiliation_code, assigned_at_utc)
                VALUES (?, ?, ?)
                """;
        try (PreparedStatement ins = connection.prepareStatement(insertSql)) {
            for (AffiliationCode code : affiliations) {
                ins.setLong(1, userId);
                ins.setString(2, code.name());
                JdbcSupport.setUtcTimestamp(ins, 3, now);
                ins.addBatch();
            }
            ins.executeBatch();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to save user affiliations.", ex);
        }
    }
}
