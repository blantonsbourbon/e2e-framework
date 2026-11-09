package dev.e2e.desktop.fixtures;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Loopback web fixture for the cross-end (Web → Desktop) cases of ticket
 * #12 (acceptance A8). Real HTTP origin via the JDK
 * {@code com.sun.net.httpserver} — deterministic markup, no external
 * network.
 *
 * <p>The {@code /records} page models a tiny business-data generator: a
 * "New record" button assigns the next deterministic record ID
 * ({@code REC-<n>}) and displays it in {@code #record-id}. Web cases click
 * the button and read the generated ID back from the DOM; the desktop half
 * of the same case then consumes that value.
 */
final class CrossEndFixtureServer implements AutoCloseable {

    private static final String RECORDS = """
            <!doctype html>
            <html><head><title>cross-end fixture</title></head><body>
            <h1 id="title">cross-end fixture</h1>
            <button id="new-record">New record</button>
            <div id="record-id">none</div>
            <div id="record-count">0</div>
            <script>
              let count = 0;
              document.getElementById('new-record')
                .addEventListener('click', () => {
                  count += 1;
                  const id = 'REC-' + count;
                  document.getElementById('record-id').textContent = id;
                  document.getElementById('record-count').textContent =
                    String(count);
                });
            </script>
            </body></html>
            """;

    private final HttpServer server;

    private CrossEndFixtureServer(HttpServer server) {
        this.server = server;
    }

    static CrossEndFixtureServer start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = RECORDS.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type",
                    "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        return new CrossEndFixtureServer(server);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
