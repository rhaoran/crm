package com.kakarote.ai_crm.config;

import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.BaseCallback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Adopts V55 objects created outside Flyway without rewriting the published migration. */
@Component
public class CustomerCloseApprovalMigrationCallback extends BaseCallback {
    private static final String SCRIPT = "V55__customer_close_approval.sql";
    private static final String TABLE = "crm_customer_close_approval";
    private static final String FUNCTION = "cancel_customer_close_approval()";
    private static final String STAGING = "crm_v55_approval_adoption";
    private static final List<String> INDEXES = List.of("uq_customer_close_approval_pending",
            "idx_customer_close_approval_customer", "idx_customer_close_approval_queue");

    @Override
    public boolean supports(Event event, Context context) {
        return (event == Event.BEFORE_EACH_MIGRATE || event == Event.AFTER_EACH_MIGRATE)
                && context.getMigrationInfo() != null
                && SCRIPT.equals(context.getMigrationInfo().getScript());
    }

    @Override
    public void handle(Event event, Context context) {
        Connection connection = context.getConnection();
        try {
            if (connection.getAutoCommit()) {
                throw new FlywayException("V55 成交审批迁移必须在事务内运行");
            }
            String schema = quoteIdentifier(connection.getSchema());
            if (event == Event.BEFORE_EACH_MIGRATE) {
                stageExistingObjects(connection, schema);
            } else if ("active".equals(scalar(connection, "SELECT current_setting('crm.v55_adoption', true)", null))) {
                restoreExistingTable(connection, schema);
            }
        } catch (SQLException e) {
            throw new FlywayException("无法接管数据库中已经存在的 V55 成交审批对象", e);
        }
    }

    private void stageExistingObjects(Connection connection, String schema) throws SQLException {
        String table = schema + "." + TABLE;
        String function = schema + "." + FUNCTION;
        boolean tableExists = relationExists(connection, table);
        boolean functionExists = Boolean.TRUE.equals(scalar(connection, "SELECT to_regprocedure(?) IS NOT NULL", function));
        if (!tableExists && !functionExists) {
            return;
        }

        execute(connection, "CREATE SCHEMA " + STAGING);
        execute(connection, "SET LOCAL crm.v55_adoption = 'active'");
        if (tableExists) {
            execute(connection, "ALTER TABLE " + table + " SET SCHEMA " + STAGING);
        }
        execute(connection, "DROP TRIGGER IF EXISTS trg_cancel_customer_close_approval ON " + schema + ".crm_customer");
        if (functionExists) {
            execute(connection, "ALTER FUNCTION " + function + " SET SCHEMA " + STAGING);
        }
    }

    private void restoreExistingTable(Connection connection, String schema) throws SQLException {
        String existingTable = STAGING + "." + TABLE;
        if (relationExists(connection, existingTable)) {
            String newTable = schema + "." + TABLE;
            if (!tableDefinition(connection, existingTable).equals(tableDefinition(connection, newTable))) {
                throw new FlywayException("已有成交审批表的结构与 V55 不一致，请核对字段和约束");
            }

            List<String> missingIndexes = new ArrayList<>();
            for (String name : INDEXES) {
                String definition = indexDefinition(connection, schema + "." + name, newTable);
                String previousIndex = STAGING + "." + name;
                if (!relationExists(connection, previousIndex)) {
                    missingIndexes.add(definition);
                } else if (!indexSignature(definition).equals(indexSignature(
                        indexDefinition(connection, previousIndex, existingTable)))) {
                    throw new FlywayException("已有成交审批索引与 V55 不一致，请核对索引 " + name);
                }
            }
            if (Boolean.TRUE.equals(scalar(connection, "SELECT EXISTS (SELECT 1 FROM " + newTable + ")", null))) {
                throw new FlywayException("V55 临时创建的成交审批表包含数据，无法安全还原已有审批表");
            }
            // Only the empty table created by V55 is removed. The existing table keeps its rows and identity.
            execute(connection, "DROP TABLE " + newTable);
            execute(connection, "ALTER TABLE " + existingTable + " SET SCHEMA " + schema);
            for (String sql : missingIndexes) {
                execute(connection, sql);
            }
        }
        execute(connection, "DROP FUNCTION IF EXISTS " + STAGING + "." + FUNCTION);
        execute(connection, "DROP SCHEMA " + STAGING);
    }

    private Set<String> tableDefinition(Connection connection, String table) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT 'column:' || a.attname || ':' || pg_catalog.format_type(a.atttypid, a.atttypmod)
                       || ':' || a.attnotnull || ':' || COALESCE(pg_get_expr(d.adbin, d.adrelid), '')
                FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
                WHERE a.attrelid = to_regclass(?) AND a.attnum > 0 AND NOT a.attisdropped
                UNION ALL
                SELECT 'constraint:' || pg_get_constraintdef(oid) || ':' || convalidated
                FROM pg_constraint WHERE conrelid = to_regclass(?)
                """)) {
            query.setString(1, table);
            query.setString(2, table);
            try (var rows = query.executeQuery()) {
                Set<String> definition = new HashSet<>();
                while (rows.next()) {
                    definition.add(rows.getString(1));
                }
                return definition;
            }
        }
    }

    private String indexDefinition(Connection connection, String index, String table) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT pg_get_indexdef(indexrelid)
                FROM pg_index WHERE indexrelid = to_regclass(?) AND indrelid = to_regclass(?) AND indisvalid
                """)) {
            query.setString(1, index);
            query.setString(2, table);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) {
                    throw new FlywayException("成交审批索引无效：" + index);
                }
                return rows.getString(1);
            }
        }
    }

    private String indexSignature(String definition) {
        return definition.substring(0, definition.indexOf("INDEX ")) + definition.substring(definition.indexOf(" USING "));
    }

    private boolean relationExists(Connection connection, String relation) throws SQLException {
        return Boolean.TRUE.equals(scalar(connection, "SELECT to_regclass(?) IS NOT NULL", relation));
    }

    private Object scalar(Connection connection, String sql, String argument) throws SQLException {
        try (var query = connection.prepareStatement(sql)) {
            if (argument != null) {
                query.setString(1, argument);
            }
            try (var rows = query.executeQuery()) {
                rows.next();
                return rows.getObject(1);
            }
        }
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}

