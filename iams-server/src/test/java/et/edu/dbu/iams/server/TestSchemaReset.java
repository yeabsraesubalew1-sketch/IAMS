package et.edu.dbu.iams.server;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared test schema cleanup utility that drops all base tables in a *_test catalog.
 * Dynamically queries information_schema.TABLES so newly added Flyway migrations
 * (V12+, V13+, etc.) never leave orphaned tables behind without flyway_schema_history.
 */
final class TestSchemaReset {

    private TestSchemaReset() {
    }

    static void dropAllTestTables(Statement stmt) throws SQLException {
        dropAllTestTables(stmt.getConnection());
    }

    static void dropAllTestTables(Connection conn) throws SQLException {
        String catalog = conn.getCatalog();
        if (catalog == null || !catalog.endsWith("_test")) {
            throw new IllegalStateException("Refusing to reset non-test catalog: " + catalog);
        }
        List<String> tables = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT TABLE_NAME
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
                ORDER BY TABLE_NAME
                """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        if (tables.isEmpty()) {
            return;
        }
        try (Statement dropStmt = conn.createStatement()) {
            dropStmt.execute("SET FOREIGN_KEY_CHECKS = 0");
            try {
                for (String table : tables) {
                    dropStmt.execute("DROP TABLE IF EXISTS `" + table.replace("`", "``") + "`");
                }
            } finally {
                dropStmt.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
        }
    }
}
