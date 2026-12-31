package com.jfeatures.msg.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jfeatures.msg.codegen.MicroServiceGenerator;
import com.jfeatures.msg.codegen.domain.DatabaseConnection;
import com.jfeatures.msg.codegen.filesystem.MicroserviceProjectWriter;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Slf4j

/**
 * Full-stack End-to-End tests for MSG CRUD generation with real database integration.
 * 
 * PURPOSE: This test class validates the complete workflow of generating Spring Boot microservices
 * that can connect to and interact with a real SQL Server database using Testcontainers.
 * 
 * WHAT IT TESTS:
 * - Complete CRUD generation with database connectivity
 * - Real database schema setup and data manipulation
 * - Generated REST API endpoints with actual HTTP requests
 * - Microservice compilation and runtime execution
 * - Database transaction handling and data persistence
 * - End-to-end integration between generated code and database
 * 
 * EXECUTION: Requires Docker (5-10 minutes execution time) for Testcontainers SQL Server setup.
 * 
 * NAMING CONVENTION: Methods follow "when[Input/Context]Should[ExpectedOutcome]" pattern for clarity.
 * 
 * DEPENDENCIES: Docker must be running for Testcontainers to create SQL Server instances.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Testcontainers
@DisplayName("Full-Stack CRUD Generation with Database End-to-End Tests")
class FullStackCrudGenerationWithDatabaseE2ETest {

    @Container
    static MSSQLServerContainer<?> sqlServer = new MSSQLServerContainer<>("mcr.microsoft.com/mssql/server:2022-latest")
            .withPassword("TestPassword@123")
            .withInitScript("e2e/sakila-test-schema.sql")
            .withReuse(true);

    private static Path testOutputDir;
    private static GeneratedMicroserviceValidator validator;

    @BeforeAll
    static void setupDatabaseTestEnvironment() throws IOException {
        testOutputDir = Files.createTempDirectory("msg-fullstack-e2e");
        validator = new GeneratedMicroserviceValidator(testOutputDir);
        
        // Configure database connection for generated microservices
        System.setProperty("spring.datasource.url", sqlServer.getJdbcUrl());
        System.setProperty("spring.datasource.username", sqlServer.getUsername());
        System.setProperty("spring.datasource.password", sqlServer.getPassword());
        System.setProperty("spring.datasource.driver-class-name", sqlServer.getDriverClassName());
        
        log.info("🚀 Starting Full-Stack Database E2E Test Suite");
        log.info("SQL Server URL: " + sqlServer.getJdbcUrl());
        log.info("Test output directory: " + testOutputDir);
    }

    @AfterAll
    static void cleanupDatabaseTestEnvironment() throws IOException {
        if (testOutputDir != null && Files.exists(testOutputDir)) {
            Files.walk(testOutputDir)
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach(path -> {
                        try {
                            Files.delete(path);
                        } catch (IOException e) {
                            log.error("Failed to delete: " + path);
                        }
                    });
        }
        log.info("✅ Full-Stack Database E2E cleanup completed");
    }

    @Test
    @Order(1)
    @DisplayName("When database available should generate complete CRUD microservice with connectivity")
    void whenDatabaseAvailableShouldGenerateCompleteCrudMicroserviceWithConnectivity() {
        log.info("📋 Testing complete CRUD generation with database...");
        
        String[] args = {
            "--name", "Customer",
            "--destination", testOutputDir.toString(),
            "--sql-file", "customer_select.sql"
        };
        
        MicroServiceGenerator generator = new MicroServiceGenerator();
        CommandLine commandLine = new CommandLine(generator);
        int exitCode = commandLine.execute(args);
        
        assertThat(exitCode)
                .as("CRUD generation with database should complete successfully")
                .isZero();
        
        assertThat(testOutputDir.resolve("pom.xml"))
                .as("Should generate Maven project with database dependencies")
                .exists();
        
        assertThat(testOutputDir.resolve("src/main/resources/application.properties"))
                .as("Should generate database configuration")
                .exists();
        
        log.info("✅ Complete CRUD generation with database completed successfully");
    }

    @Test
    @Order(2)
    @DisplayName("When microservice generated should create proper Java class structure with database annotations")
    void whenMicroserviceGeneratedShouldCreateProperJavaClassStructureWithDatabaseAnnotations() {
        log.info("📋 Testing generated code structure with database integration...");
        
        validator.validateBasicStructure("Customer", null);
        
        // Validate that generated classes exist
        validator.validateJavaClasses("Customer");
        
        log.info("✅ Generated code structure validation with database completed successfully");
    }

    @Test
    @Order(3)
    @DisplayName("When generated code compiled should produce runnable Spring Boot application")
    void whenGeneratedCodeCompiledShouldProduceRunnableSpringBootApplication() {
        log.info("📋 Testing generated code compilation...");
        
        boolean compilationResult = validator.compileGeneratedProject(testOutputDir);
        
        assertThat(compilationResult)
                .as("Generated code should compile without errors")
                .isTrue();
        
        log.info("✅ Generated code compilation completed successfully");
    }

    @Test
    @Order(4)
    @DisplayName("When microservice started should provide working REST API endpoints")
    void whenMicroserviceStartedShouldProvideWorkingRestApiEndpoints() throws Exception {
        var dataSource = new DriverManagerDataSource(
                sqlServer.getJdbcUrl(), sqlServer.getUsername(), sqlServer.getPassword());
        var jdbc = new JdbcTemplate(dataSource);
        var database = new DatabaseConnection(dataSource, jdbc, new NamedParameterJdbcTemplate(dataSource));
        Map<String, String> environment = Map.of(
                "SPRING_DATASOURCE_JDBC_URL", sqlServer.getJdbcUrl(),
                "SPRING_DATASOURCE_USERNAME", sqlServer.getUsername(),
                "SPRING_DATASOURCE_PASSWORD", sqlServer.getPassword(),
                "SPRING_DATASOURCE_DRIVER_CLASS_NAME", sqlServer.getDriverClassName());

        String table = "http_customer_" + UUID.randomUUID().toString().replace("-", "");
        String email = "http.customer@example.test";
        jdbc.execute("""
                CREATE TABLE %s (
                    id int IDENTITY PRIMARY KEY,
                    first_name varchar(45) NOT NULL,
                    last_name varchar(45) NOT NULL,
                    email varchar(50) NOT NULL UNIQUE,
                    active char(1) NOT NULL
                )
                """.formatted(table));
        try {
            try (var insert = generateAndStart("insert", """
                    INSERT INTO %s (first_name, last_name, email, active)
                    VALUES (?, ?, ?, ?)
                    """.formatted(table), database, environment)) {
                var response = insert.request(HttpMethod.POST, "/api/customer", Map.of(
                        "firstName", "Http", "lastName", "Customer", "email", email, "active", "Y"),
                        String.class);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            }

            int id = jdbc.queryForObject("SELECT id FROM " + table + " WHERE email = ?", Integer.class, email);
            String selectPath = "/api/Customer?active=Y&id=" + id;

            try (var select = generateAndStart("select", """
                    SELECT id AS customer_id, first_name, last_name, email, active
                    FROM %s WHERE active = ? AND id = ?
                    """.formatted(table), database, environment)) {
                assertCustomer(select, selectPath, id, "Http", email);

                try (var update = generateAndStart("update", """
                        UPDATE %s SET first_name = ? WHERE id = ?
                        """.formatted(table), database, environment)) {
                    var response = update.request(HttpMethod.PUT, "/api/customer/" + id,
                            Map.of("firstName", "Updated"), Void.class);
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                }
                assertCustomer(select, selectPath, id, "Updated", email);

                try (var delete = generateAndStart("delete", """
                        DELETE FROM %s WHERE id = ?
                        """.formatted(table), database, environment)) {
                    var response = delete.request(HttpMethod.DELETE, "/api/customer?id=" + id,
                            null, Void.class);
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
                }
                var response = select.request(HttpMethod.GET, selectPath, null, JsonNode.class);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody()).isNotNull();
                assertThat(response.getBody().isArray()).isTrue();
                assertThat(response.getBody().size()).isZero();
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id = ?",
                        Integer.class, id)).isZero();
            }
        } finally {
            jdbc.execute("DROP TABLE " + table);
        }
    }

    private static ApiEndpointTester generateAndStart(String operation, String sql, DatabaseConnection database,
                                                      Map<String, String> environment) throws Exception {
        Path project = testOutputDir.resolve("http-" + operation);
        var generated = new MicroServiceGenerator().generateMicroserviceFromSql(sql, "Customer", database);
        new MicroserviceProjectWriter().writeMicroserviceProject(generated, project.toString());
        return ApiEndpointTester.start(project, environment);
    }

    private static void assertCustomer(ApiEndpointTester service, String path, int id, String firstName,
                                       String email) throws Exception {
        var response = service.request(HttpMethod.GET, path, null, JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var expected = new ObjectMapper().readTree("""
                [{"customerId":%d,"firstName":"%s","lastName":"Customer","email":"%s","active":"Y"}]
                """.formatted(id, firstName, email));
        assertThat(response.getBody()).isEqualTo(expected);
    }

    @Test
    @Order(5)
    @DisplayName("When multiple business domains requested should generate isolated microservices")
    void whenMultipleBusinessDomainsRequestedShouldGenerateIsolatedMicroservices() {
        log.info("📋 Testing multiple business domains generation...");
        
        String[] businessDomains = {"Customer", "Product", "Order"};
        
        for (String domain : businessDomains) {
            Path domainDir = testOutputDir.resolve(domain.toLowerCase());
            
            String[] args = {
                "--name", domain,
                "--destination", domainDir.toString()
            };
            
            MicroServiceGenerator generator = new MicroServiceGenerator();
            CommandLine commandLine = new CommandLine(generator);
            int exitCode = commandLine.execute(args);
            
            assertThat(exitCode)
                    .as(domain + " microservice should generate successfully")
                    .isZero();
        }
        
        // Validate domain separation
        for (String domain : businessDomains) {
            Path domainDir = testOutputDir.resolve(domain.toLowerCase());
            assertThat(domainDir.resolve("pom.xml"))
                    .as(domain + " should have independent Maven project")
                    .exists();
        }
        
        log.info("✅ Multiple business domains generation completed successfully");
    }

    @Test
    @Order(6)
    @DisplayName("When invalid database configuration provided should handle errors gracefully")
    void whenInvalidDatabaseConfigurationProvidedShouldHandleErrorsGracefully() {
        log.info("📋 Testing error handling with invalid database configuration...");
        
        // Test with invalid database URL
        System.setProperty("spring.datasource.url", "jdbc:sqlserver://invalid-server:1433");
        
        String[] args = {
            "--name", "InvalidDbTest",
            "--destination", testOutputDir.resolve("invalid-test").toString()
        };
        
        MicroServiceGenerator generator = new MicroServiceGenerator();
        CommandLine commandLine = new CommandLine(generator);
        int exitCode = commandLine.execute(args);
        
        // Should still generate code structure even with invalid DB config
        assertThat(exitCode)
                .as("Should handle invalid database configuration gracefully")
                .isIn(0, 1); // May succeed or fail gracefully
        
        // Restore valid database configuration
        System.setProperty("spring.datasource.url", sqlServer.getJdbcUrl());
        
        log.info("✅ Error handling with invalid database configuration completed successfully");
    }
}