package com.kakarote.ai_crm.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** Rewrites every JDBC statement, including prepared/batch queries, before driver execution. */
@Configuration
public class TenantJdbcConfig {
    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLException { return scoped(DataSourceUtils.getConnection(dataSource), dataSource); }
            @Override public Connection getConnection(String user, String password) throws SQLException {
                return scoped(dataSource.getConnection(user, password), dataSource);
            }
        });
    }

    private Connection scoped(Connection connection, DataSource dataSource) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("close")) {
                        DataSourceUtils.releaseConnection(connection, dataSource);
                        return null;
                    }
                    if (args != null && args.length > 0 && args[0] instanceof String sql
                            && (method.getName().equals("prepareStatement") || method.getName().equals("prepareCall"))) {
                        args = args.clone();
                        args[0] = TenantSqlSupport.scopeJdbcSql(sql);
                    }
                    try {
                        Object result = method.invoke(connection, args);
                        if (method.getName().equals("createStatement")) return scopedStatement((Statement) result);
                        return result;
                    } catch (InvocationTargetException e) { throw e.getCause(); }
                });
    }

    private Statement scopedStatement(Statement statement) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if (args != null && args.length > 0 && args[0] instanceof String sql
                            && (method.getName().startsWith("execute") || method.getName().equals("addBatch"))) {
                        args = args.clone();
                        args[0] = TenantSqlSupport.scopeJdbcSql(sql);
                    }
                    try { return method.invoke(statement, args); }
                    catch (InvocationTargetException e) { throw e.getCause(); }
                });
    }
}
