package dev.e2e.examples.slice;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Deterministic loopback web fixture for the Web end-to-end slice (ticket
 * #6): a real origin served by the JDK's {@code com.sun.net.httpserver} —
 * no external network, no randomness, stable markup.
 *
 * <p>Pages:
 * <ul>
 *   <li>{@code /} — index with a heading, a text form (input + save button
 *       that writes the value into {@code #out}, localStorage and a
 *       cookie) and a link to {@code /about}. Emits one deterministic
 *       {@code console.log} on load so failure evidence has console
 *       content.</li>
 *   <li>{@code /about} — a second page with deterministic content, reached
 *       by following the index link.</li>
 * </ul>
 */
final class FixtureServer implements AutoCloseable {

    private static final String INDEX = """
            <!doctype html>
            <html><head><title>e2e slice fixture</title></head><body>
            <h1 id="title">fixture</h1>
            <input id="name" type="text" />
            <button id="save">Save</button>
            <div id="out"></div>
            <a id="about-link" href="/about">About</a>
            <script>
              console.log('fixture index ready');
              document.getElementById('save').addEventListener('click', () => {
                const v = document.getElementById('name').value;
                localStorage.setItem('marker', v);
                document.cookie = 'marker=' + v + ';path=/';
                document.getElementById('out').textContent = 'saved:' + v;
              });
            </script>
            </body></html>
            """;

    private static final String ABOUT = """
            <!doctype html>
            <html><head><title>about</title></head><body>
            <h1 id="about-title">about the fixture</h1>
            <p id="about-body">deterministic about content</p>
            </body></html>
            """;

    private final HttpServer server;

    private FixtureServer(HttpServer server) {
        this.server = server;
    }

    static FixtureServer start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String page = "/about".equals(path) ? ABOUT : INDEX;
            byte[] body = page.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        return new FixtureServer(server);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
