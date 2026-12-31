package com.jfeatures.msg.e2e;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Builds and runs a generated Spring Boot service for HTTP assertions. */
final class ApiEndpointTester implements AutoCloseable {

    private static final Pattern TOMCAT_PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(45);
    private final Process process;
    private final RestTemplate client;
    private final String baseUrl;
    private final Path serviceLog;
    private final String password;

    private ApiEndpointTester(Process process, RestTemplate client, String baseUrl, Path serviceLog,
                              String password) {
        this.process = process;
        this.client = client;
        this.baseUrl = baseUrl;
        this.serviceLog = serviceLog;
        this.password = password;
    }

    static ApiEndpointTester start(Path project, Map<String, String> databaseEnvironment)
            throws IOException, InterruptedException {
        Path buildLog = project.resolve("maven-build.log");
        Process build = new ProcessBuilder("mvn", "-B", "-ntp", "package")
                .directory(project.toFile())
                .redirectErrorStream(true)
                .redirectOutput(buildLog.toFile())
                .start();
        try {
            if (!build.waitFor(120, TimeUnit.SECONDS) || build.exitValue() != 0) {
                throw new AssertionError("Generated project build failed for " + project.getFileName()
                        + System.lineSeparator() + Files.readString(buildLog));
            }
        } finally {
            stop(build);
        }

        Path jar;
        try (var artifacts = Files.list(project.resolve("target"))) {
            List<Path> jars = artifacts.filter(path -> path.toString().endsWith(".jar")).toList();
            assertThat(jars).as("Executable jar for " + project.getFileName()).hasSize(1);
            jar = jars.getFirst();
        }

        Path serviceLog = project.resolve("service.log");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder launch = new ProcessBuilder(java, "-jar", jar.toString(),
                "--server.address=127.0.0.1", "--server.port=0")
                .directory(project.toFile())
                .redirectErrorStream(true)
                .redirectOutput(serviceLog.toFile());
        launch.environment().putAll(databaseEnvironment);
        String password = databaseEnvironment.get("SPRING_DATASOURCE_PASSWORD");
        Process process = launch.start();

        var timeout = new SimpleClientHttpRequestFactory();
        timeout.setConnectTimeout(Duration.ofSeconds(1));
        timeout.setReadTimeout(Duration.ofSeconds(2));
        RestTemplate client = new RestTemplate(timeout);
        boolean ready = false;
        try {
            long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
            while (process.isAlive() && System.nanoTime() < deadline) {
                var port = TOMCAT_PORT.matcher(Files.readString(serviceLog));
                if (port.find()) {
                    String baseUrl = "http://127.0.0.1:" + port.group(1);
                    try {
                        if (client.getForEntity(baseUrl + "/actuator/health", String.class)
                                .getStatusCode() == HttpStatus.OK) {
                            ready = true;
                            return new ApiEndpointTester(process, client, baseUrl, serviceLog, password);
                        }
                    } catch (RestClientException unavailable) {
                        // The application or its database connection is still starting.
                    }
                }
                TimeUnit.MILLISECONDS.sleep(250);
            }
            String diagnostics = Files.readString(serviceLog)
                    .replace(password, "[redacted]");
            throw new AssertionError("Generated service did not become healthy for " + project.getFileName()
                    + System.lineSeparator() + diagnostics);
        } finally {
            if (!ready) {
                stop(process);
            }
        }
    }

    <T> ResponseEntity<T> request(HttpMethod method, String path, Map<String, Object> payload,
                                  Class<T> responseType) throws IOException {
        HttpHeaders headers = new HttpHeaders();
        if (payload != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        try {
            return client.exchange(baseUrl + path, method, new HttpEntity<>(payload, headers), responseType);
        } catch (RestClientException failure) {
            String diagnostics = Files.readString(serviceLog).replace(password, "[redacted]");
            throw new AssertionError(method + " " + path + " failed" + System.lineSeparator() + diagnostics,
                    failure);
        }
    }

    @Override
    public void close() {
        stop(process);
    }

    private static void stop(Process process) {
        List<ProcessHandle> descendants = process.descendants().toList();
        descendants.forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            descendants.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
