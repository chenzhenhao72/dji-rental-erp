package com.dji.config;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/**
 * Establishes the journal exclusion invariant before context refresh, web-server start and
 * scheduled jobs. Uses JDBC only: mapper/interceptor creation never depends back on this bean.
 * Migration remains an explicit operation; this initializer performs no writes and never
 * examines whether the journal is currently empty (an empty installed journal still needs protection).
 */
@Component
public class ScanJournalGuardInitializer implements SmartInitializingSingleton {
    private static final String JOURNAL = "scan_action_journal";
    private static final String PROBE = "SELECT request_id,order_id,equipment_id,actor_id,action,"
            + "payload_hash,payload_json,status,message,order_status,created_at,updated_at,"
            + "active_order_id,active_equipment_id FROM scan_action_journal WHERE 1=0";
    private final ScanWorkbenchProperties properties;
    private final DataSource dataSource;

    public ScanJournalGuardInitializer(ScanWorkbenchProperties properties, DataSource dataSource) {
        this.properties = properties;
        this.dataSource = dataSource;
    }

    @Override
    public void afterSingletonsInstantiated() {
        try (Connection connection = dataSource.getConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(PROBE)) {
                statement.setQueryTimeout(10);
                try (ResultSet result = statement.executeQuery()) {
                    validateNullableActiveKeys(result.getMetaData());
                }
            } catch (SQLException failure) {
                // Only MySQL's exact missing-table response proves pre-migration compatibility.
                // Permission, connectivity, missing-column and all other errors fail closed.
                if (failure.getErrorCode() == 1146 && "42S02".equals(failure.getSQLState())
                        && !properties.guardEnabled()) {
                    return;
                }
                throw failure;
            }
            validateTransactionalTable(connection);
            validateUniqueKeys(connection);
            properties.activateInstalledJournalGuard();
        } catch (SQLException failure) {
            throw new IllegalStateException("Scan journal protection startup validation failed; "
                    + "check database access and apply the scan_action_journal migration before enabling it", failure);
        }
    }

    private static void validateNullableActiveKeys(ResultSetMetaData metadata) throws SQLException {
        Set<String> remaining = new HashSet<>(Arrays.asList("active_order_id", "active_equipment_id"));
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
            String column = metadata.getColumnLabel(i).toLowerCase(Locale.ROOT);
            if (remaining.remove(column) && metadata.isNullable(i) != ResultSetMetaData.columnNullable) {
                throw new SQLException("Scan journal active exclusion columns must be nullable: " + column);
            }
        }
        if (!remaining.isEmpty()) throw new SQLException("Scan journal active exclusion columns are missing");
    }

    private static void validateTransactionalTable(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT ENGINE FROM information_schema.tables "
                        + "WHERE table_schema=DATABASE() AND table_name='scan_action_journal'")) {
            statement.setQueryTimeout(10);
            try (ResultSet table = statement.executeQuery()) {
                if (!table.next() || !"InnoDB".equalsIgnoreCase(table.getString("ENGINE"))) {
                    throw new SQLException("Scan journal must be an InnoDB table");
                }
            }
        }
    }

    private static void validateUniqueKeys(Connection connection) throws SQLException {
        Map<String, List<String>> uniqueIndexes = new HashMap<>();
        try (ResultSet indexes = connection.getMetaData().getIndexInfo(
                connection.getCatalog(), null, JOURNAL, true, false)) {
            while (indexes.next()) {
                if (indexes.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic
                        || indexes.getBoolean("NON_UNIQUE")) continue;
                String name = indexes.getString("INDEX_NAME");
                String column = indexes.getString("COLUMN_NAME");
                if (name == null) continue;
                uniqueIndexes.computeIfAbsent(name, ignored -> new ArrayList<>())
                        .add(column == null ? null : column.toLowerCase(Locale.ROOT));
            }
        }
        for (String required : Arrays.asList("request_id", "active_order_id", "active_equipment_id")) {
            if (!uniqueIndexes.containsValue(Collections.singletonList(required))) {
                throw new SQLException("Scan journal requires a single-column unique key on " + required);
            }
        }
    }
}
