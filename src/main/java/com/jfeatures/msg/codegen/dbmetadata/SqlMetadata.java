package com.jfeatures.msg.codegen.dbmetadata;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Select;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

@Component
public class SqlMetadata {

    private static final Logger logger = LoggerFactory.getLogger(SqlMetadata.class);

    private final JdbcTemplate jdbcTemplate;

    public SqlMetadata(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ColumnMetadata> readSelectColumnMetadata(String sql) throws SQLException {
        String metadataSql = sqlForSelectMetadataLookup(sql);
        DataSource dataSource = jdbcTemplate.getDataSource();
        if (dataSource == null) {
            throw new IllegalStateException("A data source is required to read SELECT column metadata");
        }

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(metadataSql)) {
            ResultSetMetaData metadata = statement.getMetaData();
            int columnCount = metadata == null ? 0 : metadata.getColumnCount();
            if (columnCount == 0) {
                throw new IllegalStateException("The provided SQL query does not describe any result columns");
            }

            List<ColumnMetadata> columns = new ArrayList<>(columnCount);
            for (int index = 1; index <= columnCount; index++) {
                ColumnMetadata column = new ColumnMetadata();
                column.setColumnName(metadata.getColumnName(index));
                column.setColumnAlias(metadata.getColumnLabel(index));
                column.setColumnTypeName(metadata.getColumnTypeName(index));
                column.setColumnClassName(metadata.getColumnClassName(index));
                columns.add(column);
            }
            return columns;
        }
    }

    private String sqlForSelectMetadataLookup(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("A single SELECT statement is required");
        }

        List<Statement> statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql, parser -> parser.withSquareBracketQuotation(true));
        } catch (JSQLParserException e) {
            throw new IllegalArgumentException("A single SELECT statement is required", e);
        }
        if (statements.size() != 1 || !(statements.getFirst() instanceof Select select)) {
            throw new IllegalArgumentException("A single SELECT statement is required");
        }

        // SQL Server's driver prefixes SET FMTONLY ON. A top-level WITH clause needs that statement terminated.
        return select.getWithItemsList() == null || select.getWithItemsList().isEmpty() ? sql : ";" + sql;
    }

    public List<ColumnMetadata> getColumnMetadata(String query) {
        // Input validation to prevent SQL injection
        if (query == null || query.trim().isEmpty()) {
            throw new IllegalArgumentException("SQL query cannot be null or empty");
        }
        
        // Remove SQL comments before validation
        String sanitizedQuery = query
            .replaceAll("(?s)/\\*.*?\\*/", " ")
            .replaceAll("(?m)--.*$", " ");

        // Basic SQL injection prevention - validate query structure
        String normalizedQuery = sanitizedQuery.trim().replaceAll("\\s+", " ").toUpperCase();
        if (!isValidQueryStructure(normalizedQuery)) {
            throw new IllegalArgumentException("Invalid SQL query structure detected");
        }

        List<ColumnMetadata> columnMetadataList = new ArrayList<>();
        
        try {
            jdbcTemplate.query(query, new RowMapper<ColumnMetadata>() {
            @Override
            public ColumnMetadata mapRow(ResultSet rs, int rowNum) throws SQLException {
                ResultSetMetaData metadata = rs.getMetaData();

                int columnCount = metadata.getColumnCount();

                for (int i = 1; i <= columnCount; i++) {
                    ColumnMetadata columnMetadata = new ColumnMetadata();
                    columnMetadata.setColumnName(metadata.getColumnName(i));
                    columnMetadata.setColumnAlias(metadata.getColumnLabel(i));
                    columnMetadata.setTableName(metadata.getTableName(i));
                    columnMetadata.setColumnType(metadata.getColumnType(i));
                    columnMetadata.setColumnTypeName(metadata.getColumnTypeName(i));
                    columnMetadata.setColumnClassName(metadata.getColumnClassName(i));
                    columnMetadata.setColumnDisplaySize(metadata.getColumnDisplaySize(i));
                    columnMetadata.setPrecision(metadata.getPrecision(i));
                    columnMetadata.setScale(metadata.getScale(i));
                    columnMetadata.setIsNullable(metadata.isNullable(i));
                    columnMetadata.setAutoIncrement(metadata.isAutoIncrement(i));
                    columnMetadata.setCaseSensitive(metadata.isCaseSensitive(i));
                    columnMetadata.setReadOnly(metadata.isReadOnly(i));
                    columnMetadata.setWritable(metadata.isWritable(i));
                    columnMetadata.setDefinitelyWritable(metadata.isDefinitelyWritable(i));
                    columnMetadata.setCurrency(metadata.isCurrency(i));
                    columnMetadata.setSigned(metadata.isSigned(i));

                    columnMetadataList.add(columnMetadata);
                }

                return null;
            }
            });
        } catch (org.springframework.dao.DataAccessException e) {
            // Log error with contextual information for debugging
            logger.error("Failed to fetch column metadata for query: {}. Error: {}",
                         query.substring(0, Math.min(100, query.length())), e.getMessage(), e);
            // Re-throw with additional context to maintain test compatibility and provide debugging info
            throw new org.springframework.dao.DataAccessException(
                "Unable to retrieve column metadata from database for the provided SQL query", e) {};
        }
        
        return columnMetadataList;
    }
    
    /**
     * Validates SQL query structure to prevent basic SQL injection attacks.
     * Ensures the query follows expected patterns for SELECT, INSERT, UPDATE, DELETE operations.
     *
     * @param normalizedQuery the SQL query in uppercase and trimmed
     * @return true if the query structure is valid, false otherwise
     */
    private boolean isValidQueryStructure(String normalizedQuery) {
        // Allow standard CRUD operations and CTEs
        if (!normalizedQuery.startsWith("WITH ") &&
            !normalizedQuery.startsWith("SELECT ") &&
            !normalizedQuery.startsWith("INSERT ") &&
            !normalizedQuery.startsWith("UPDATE ") &&
            !normalizedQuery.startsWith("DELETE ")) {
            return false;
        }

        // Prevent dangerous SQL keywords and patterns (only multiple statements)
        // Using indexOf for better performance and to avoid ReDoS
        if (normalizedQuery.contains(";")) {
            String afterSemicolon = normalizedQuery.substring(normalizedQuery.indexOf(";") + 1).trim();
            if (afterSemicolon.startsWith("DROP ") ||
                afterSemicolon.startsWith("CREATE ") ||
                afterSemicolon.startsWith("ALTER ") ||
                afterSemicolon.startsWith("EXEC ") ||
                afterSemicolon.startsWith("EXECUTE ")) {
                return false;
            }
        }

        return true;
    }
}
