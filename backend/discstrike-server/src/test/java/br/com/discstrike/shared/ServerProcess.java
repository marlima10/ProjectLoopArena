package br.com.discstrike.shared;

import br.com.discstrike.auth.infrastructure.TestLoginServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Server running in another Java process, with the production settings, reached only through HTTP. */
public final class ServerProcess implements AutoCloseable {

    private static final Pattern PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final Duration START_LIMIT = Duration.ofSeconds(90);
    private static final JsonMapper JSON = new JsonMapper();

    private final HttpClient http = HttpClient.newHttpClient();
    private final Process process;
    private final Path log;
    private final URI address;

    public record Answer(int status, String contentType, JsonNode body) {

        public String text(String field) {
            return body.get(field).asString();
        }
    }

    /** Session of a player in this process, as a browser keeps it. */
    public record Session(String cookie, String csrfHeader, String csrfToken) {}

    private ServerProcess(Process process, Path log) throws IOException, InterruptedException {
        this.process = process;
        this.log = log;
        try {
            this.address = waitUntilStarted();
        } catch (IOException | InterruptedException | RuntimeException exception) {
            kill();
            throw exception;
        }
    }

    /** @param name of the log file, in target */
    public static ServerProcess start(String name, PostgreSQLContainer database)
            throws IOException, InterruptedException {
        Path log = Path.of("target", name + ".log");
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Dstdout.encoding=UTF-8",
                TestLoginServer.class.getName());
        // In the environment, because the class path is too long for a Windows command line.
        builder.environment().putAll(Map.of(
                "CLASSPATH", System.getProperty("java.class.path"),
                "DB_URL", database.getJdbcUrl(),
                "DB_USER", database.getUsername(),
                "DB_PASSWORD", database.getPassword(),
                "OIDC_CLIENT_SECRET", "test-only",
                "SERVER_PORT", "0"));
        return new ServerProcess(
                builder.redirectErrorStream(true).redirectOutput(log.toFile()).start(), log);
    }

    public Session login(UUID player) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(
                request("/api/v1/auth/csrf").header(TestLoginServer.LOGIN_HEADER, player.toString()).build(),
                BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("The login failed: " + response + " " + response.body());
        }
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        JsonNode csrf = JSON.readTree(response.body());
        return new Session(cookie, csrf.get("headerName").asString(), csrf.get("token").asString());
    }

    public Answer get(Session session, String path) throws IOException, InterruptedException {
        return send(request(path).header("Cookie", session.cookie()));
    }

    /** @param body empty for a request without body */
    public Answer send(Session session, String method, String path, String body)
            throws IOException, InterruptedException {
        return send(request(path).header("Cookie", session.cookie())
                .header(session.csrfHeader(), session.csrfToken())
                .header("Content-Type", "application/json")
                .method(method, body.isEmpty() ? BodyPublishers.noBody() : BodyPublishers.ofString(body)));
    }

    /** Stops the process at once, as a crash does: no shutdown hook runs. */
    public void kill() {
        process.destroyForcibly();
        try {
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The server process did not stop");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while the server process stopped", exception);
        }
    }

    public boolean isRunning() {
        return process.isAlive();
    }

    @Override
    public void close() {
        http.close();
        kill();
    }

    private Answer send(HttpRequest.Builder request) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(request.build(), BodyHandlers.ofString());
        return new Answer(response.statusCode(), response.headers().firstValue("Content-Type").orElse(""),
                JSON.readTree(response.body()));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(address.resolve(path)).timeout(Duration.ofSeconds(30));
    }

    /** The port is logged only when the server starts to answer. */
    private URI waitUntilStarted() throws IOException, InterruptedException {
        long limit = System.nanoTime() + START_LIMIT.toNanos();
        while (process.isAlive() && System.nanoTime() < limit) {
            Matcher port = PORT.matcher(output());
            if (port.find()) {
                return URI.create("http://127.0.0.1:" + port.group(1));
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("The server did not start:\n" + output());
    }

    /** Lenient about the encoding of the operating system. */
    private String output() {
        try {
            return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
