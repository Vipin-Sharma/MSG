package com.jfeatures.msg.codegen.generator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.jfeatures.msg.codegen.MicroServiceGenerator;
import com.jfeatures.msg.codegen.ParameterMetadataExtractor;
import com.jfeatures.msg.codegen.domain.DBColumn;
import com.jfeatures.msg.codegen.domain.DatabaseConnection;
import com.jfeatures.msg.codegen.domain.GeneratedMicroservice;
import com.jfeatures.msg.codegen.util.SqlStatementType;
import java.sql.Connection;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@ExtendWith(MockitoExtension.class)
class SelectMicroserviceGeneratorTest {

    @Mock
    private DatabaseConnection databaseConnection;
    
    @Mock
    private DataSource dataSource;
    
    private SelectMicroserviceGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new SelectMicroserviceGenerator();
        lenient().when(databaseConnection.dataSource()).thenReturn(dataSource);
    }

    private ResultSetMetaData stubResultMetadata(String sql) throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSetMetaData columns = mock(ResultSetMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(sql)).thenReturn(statement);
        when(statement.getMetaData()).thenReturn(columns);
        return columns;
    }

    private void stubCustomerColumns(String sql) throws SQLException {
        ResultSetMetaData columns = stubResultMetadata(sql);
        when(columns.getColumnCount()).thenReturn(3);
        stubColumn(columns, 1, "customer_id", "int", "java.lang.Integer");
        stubColumn(columns, 2, "customer_name", "varchar", "java.lang.String");
        stubColumn(columns, 3, "email", "varchar", "java.lang.String");
    }

    private void stubColumn(ResultSetMetaData columns, int index, String name, String typeName, String className)
            throws SQLException {
        when(columns.getColumnName(index)).thenReturn(name);
        when(columns.getColumnTypeName(index)).thenReturn(typeName);
        when(columns.getColumnClassName(index)).thenReturn(className);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-- Projected offers\n/* Query */ WITH projected AS (SELECT * FROM offers)\n"})
    void testGenerateMicroserviceFromSql_ParameterizedSelectPreservesProjectionWithoutExecutingQuery(String prefix)
            throws Exception {
        String table = prefix.isEmpty() ? "offers" : "projected";
        String sql = prefix + "SELECT discount_points AS rewardBalance FROM " + table
            + " WHERE offer_id = ? AND 1 = 0";
        Connection connection = mock(Connection.class);
        PreparedStatement preparedStatement = mock(PreparedStatement.class, invocation -> {
            if (invocation.getMethod().getName().startsWith("execute")) {
                throw new AssertionError("Generating a SELECT microservice must not execute the query");
            }
            return RETURNS_DEFAULTS.answer(invocation);
        });
        Statement statement = mock(Statement.class);
        // Give the legacy Statement path an explicit failure if it attempts to read sample rows.
        lenient().when(connection.createStatement()).thenReturn(statement);
        lenient().when(statement.executeQuery(anyString())).thenThrow(
            new AssertionError("Generating a SELECT microservice must not execute the query"));

        ResultSetMetaData columns = mock(ResultSetMetaData.class);
        ParameterMetaData parameters = mock(ParameterMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(sql)).thenReturn(preparedStatement);
        if (!prefix.isEmpty()) {
            when(connection.prepareStatement(";" + sql)).thenReturn(preparedStatement);
        }
        when(preparedStatement.getMetaData()).thenReturn(columns);
        when(columns.getColumnCount()).thenReturn(1);
        when(columns.getColumnName(1)).thenReturn("discount_points");
        when(columns.getColumnLabel(1)).thenReturn("rewardBalance");
        when(columns.getColumnTypeName(1)).thenReturn("int");
        when(columns.getColumnClassName(1)).thenReturn("java.lang.Integer");
        when(preparedStatement.getParameterMetaData()).thenReturn(parameters);
        when(parameters.getParameterCount()).thenReturn(1);
        when(parameters.getParameterType(1)).thenReturn(Types.INTEGER);
        JdbcTemplate realJdbcTemplate = new JdbcTemplate(dataSource);
        DatabaseConnection db = new DatabaseConnection(
            dataSource, realJdbcTemplate, new NamedParameterJdbcTemplate(realJdbcTemplate));

        GeneratedMicroservice result = new MicroServiceGenerator().generateMicroserviceFromSql(sql, "Offer", db);

        assertEquals(SqlStatementType.SELECT, result.statementType());
        var fields = result.dtoFile().typeSpec.fieldSpecs;
        assertEquals(1, fields.size());
        assertEquals("rewardBalance", fields.getFirst().name);
        assertEquals("java.lang.Integer", fields.getFirst().type.toString());
        String dao = result.daoFile().toString();
        assertTrue(dao.replaceAll("\\s+", " ").matches(".*WHERE offer_id\\s*=\\s*:offerid AND 1 = 0.*"), dao);
        assertTrue(dao.contains("sqlParamMap.put(\"offerid\", offerid)"), dao);
        assertTrue(dao.contains(".rewardBalance(rs.getObject(\"rewardBalance\", java.lang.Integer.class))"), dao);
        if (!prefix.isEmpty()) {
            assertTrue(dao.contains("WITH projected AS"), dao);
            assertFalse(dao.contains(";-- Projected offers"), dao);
            verify(connection).prepareStatement(";" + sql);
        } else {
            verify(connection, times(2)).prepareStatement(sql);
        }
        verify(preparedStatement, times(2)).close();
        verify(connection, times(2)).close();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UPDATE customers SET customer_name = 'changed'",
        "SELECT * FROM customers; UPDATE customers SET customer_name = 'changed'"
    })
    void testGenerateSelectMicroservice_RejectsSqlOtherThanASingleSelect(String sql) {
        assertThrows(IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, "Customer", databaseConnection));
        verifyNoInteractions(dataSource);
    }

    @Test
    void testGenerateSelectMicroservice_NullSql_ThrowsIllegalArgumentException() {
        // Given
        String sql = null;
        String businessDomainName = "Customer";
        
        // When & Then
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, businessDomainName, databaseConnection)
        );
        
        assertEquals("SQL statement cannot be null or empty", exception.getMessage());
    }
    
    @Test
    void testGenerateSelectMicroservice_EmptySql_ThrowsIllegalArgumentException() {
        // Given
        String sql = "   ";
        String businessDomainName = "Customer";
        
        // When & Then
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, businessDomainName, databaseConnection)
        );
        
        assertEquals("SQL statement cannot be null or empty", exception.getMessage());
    }
    
    @Test
    void testGenerateSelectMicroservice_NullBusinessDomainName_ThrowsIllegalArgumentException() {
        // Given
        String sql = "SELECT * FROM customers";
        String businessDomainName = null;
        
        // When & Then
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, businessDomainName, databaseConnection)
        );
        
        assertEquals("Business domain name cannot be null or empty", exception.getMessage());
    }
    
    @Test
    void testGenerateSelectMicroservice_EmptyBusinessDomainName_ThrowsIllegalArgumentException() {
        // Given
        String sql = "SELECT * FROM customers";
        String businessDomainName = "";
        
        // When & Then
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, businessDomainName, databaseConnection)
        );
        
        assertEquals("Business domain name cannot be null or empty", exception.getMessage());
    }
    
    @Test
    void testGenerateSelectMicroservice_NullDatabaseConnection_ThrowsIllegalArgumentException() {
        // Given
        String sql = "SELECT * FROM customers";
        String businessDomainName = "Customer";
        DatabaseConnection nullConnection = null;
        
        // When & Then
        IllegalArgumentException exception = assertThrows(
            IllegalArgumentException.class,
            () -> generator.generateSelectMicroservice(sql, businessDomainName, nullConnection)
        );
        
        assertEquals("Database connection cannot be null", exception.getMessage());
    }
    
    @Test
    void testGenerateSelectMicroservice_SqlException_PropagatesException() throws Exception {
        // Given
        String sql = "SELECT * FROM customers WHERE id = ?";
        String businessDomainName = "Customer";
        SQLException sqlException = new SQLException("Database connection failed");
        
        stubCustomerColumns(sql);
        try (var extractorMockedConstruction = mockConstruction(ParameterMetadataExtractor.class, (mock, context) -> {
                 when(mock.extractParameters(sql)).thenThrow(sqlException);
             })) {
            
            // When & Then
            SQLException exception = assertThrows(
                SQLException.class,
                () -> generator.generateSelectMicroservice(sql, businessDomainName, databaseConnection)
            );
            
            assertEquals("Database connection failed", exception.getMessage());
        }
    }
    
    @Test
    void testGenerateSelectMicroservice_MetadataExtractionFailure_PropagatesException() throws Exception {
        String sql = "SELECT * FROM customers";
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        SQLException metadataException = new SQLException("Metadata extraction failed");
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(sql)).thenReturn(statement);
        when(statement.getMetaData()).thenThrow(metadataException);

        assertSame(metadataException, assertThrows(SQLException.class,
            () -> generator.generateSelectMicroservice(sql, "Customer", databaseConnection)));
        verify(statement).close();
        verify(connection).close();
    }

    @Test
    void testGenerateSelectMicroservice_RejectsMissingResultMetadata() throws Exception {
        ResultSetMetaData columns = stubResultMetadata("SELECT * FROM customers");
        when(columns.getColumnCount()).thenReturn(0);
        IllegalStateException exception = assertThrows(IllegalStateException.class,
            () -> generator.generateSelectMicroservice("SELECT * FROM customers", "Customer", databaseConnection));
        assertEquals("The provided SQL query does not describe any result columns", exception.getMessage());
    }

    @Test
    void testGenerateSelectMicroservice_ComplexSqlWithMultipleParameters_HandlesCorrectly() throws Exception {
        // Given
        String complexSql = """
            SELECT c.customer_id, c.customer_name, c.email, o.order_date, p.product_name 
            FROM customers c 
            JOIN orders o ON c.customer_id = o.customer_id 
            JOIN products p ON o.product_id = p.product_id 
            WHERE c.customer_id = ? AND o.order_date >= ? AND p.category = ?
            """;
        String businessDomainName = "CustomerOrder";
        
        ResultSetMetaData columns = stubResultMetadata(complexSql);
        when(columns.getColumnCount()).thenReturn(5);
        stubColumn(columns, 1, "customer_id", "int", "java.lang.Integer");
        stubColumn(columns, 2, "customer_name", "varchar", "java.lang.String");
        stubColumn(columns, 3, "email", "varchar", "java.lang.String");
        stubColumn(columns, 4, "order_date", "datetime", "java.sql.Timestamp");
        stubColumn(columns, 5, "product_name", "varchar", "java.lang.String");

        ArrayList<DBColumn> complexParameters = new ArrayList<>();
        complexParameters.add(new DBColumn("table", "customerId", "java.lang.String", "int"));
        complexParameters.add(new DBColumn("table", "orderDate", "java.lang.String", "datetime"));
        complexParameters.add(new DBColumn("table", "category", "java.lang.String", "varchar"));
        
        try (var extractorMockedConstruction = mockConstruction(ParameterMetadataExtractor.class, (mock, context) -> {
                 when(mock.extractParameters(complexSql)).thenReturn(complexParameters);
             })) {
            
            // When
            GeneratedMicroservice result = generator.generateSelectMicroservice(complexSql, businessDomainName, databaseConnection);
            
            // Then
            assertNotNull(result);
            assertEquals(businessDomainName, result.businessDomainName());
            assertEquals(SqlStatementType.SELECT, result.statementType());
            
            // Verify interactions with constructed mocks
            var extractorConstructedMocks = extractorMockedConstruction.constructed();
            
            assertEquals(1, extractorConstructedMocks.size());
            
            verify(extractorConstructedMocks.get(0)).extractParameters(complexSql);
        }
    }
    
    @Test
    void testGenerateSelectMicroservice_NoParameters_HandlesCorrectly() throws Exception {
        // Given
        String sqlWithoutParams = "SELECT customer_id, customer_name, email FROM customers";
        String businessDomainName = "Customer";
        ArrayList<DBColumn> emptyParameters = new ArrayList<>();
        
        stubCustomerColumns(sqlWithoutParams);
        try (var extractorMockedConstruction = mockConstruction(ParameterMetadataExtractor.class, (mock, context) -> {
                 when(mock.extractParameters(sqlWithoutParams)).thenReturn(emptyParameters);
             })) {
            
            // When
            GeneratedMicroservice result = generator.generateSelectMicroservice(sqlWithoutParams, businessDomainName, databaseConnection);
            
            // Then
            assertNotNull(result);
            assertEquals(businessDomainName, result.businessDomainName());
            assertEquals(SqlStatementType.SELECT, result.statementType());
            assertTrue(result.daoFile().toString().contains("rs.getString(\"customer_name\")"));
            
            // Verify interactions with constructed mocks
            var extractorConstructedMocks = extractorMockedConstruction.constructed();
            assertEquals(1, extractorConstructedMocks.size());
            verify(extractorConstructedMocks.get(0)).extractParameters(sqlWithoutParams);
        }
    }
}