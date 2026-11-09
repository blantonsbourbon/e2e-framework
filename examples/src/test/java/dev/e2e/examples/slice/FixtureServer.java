package dev.e2e.examples.slice;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Deterministic loopback web fixture for the Web end-to-end slice
 * (tickets #6/#7): a real origin served by the JDK's
 * {@code com.sun.net.httpserver} — no external network, no randomness,
 * stable markup.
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
 *   <li>{@code /iframe} + {@code /frame-content} — iframe host and the
 *       framed document carrying {@code #frame-marker}.</li>
 *   <li>{@code /popup} + {@code /popup-target} — button that
 *       {@code window.open}s a new page carrying {@code #popup-marker}.</li>
 *   <li>{@code /upload} — file input; JS writes
 *       {@code name|size|content} into {@code #upload-result}.</li>
 *   <li>{@code /download} + {@code /files/payload.txt} — link that
 *       downloads a deterministic payload served as an attachment.</li>
 *   <li>{@code /delayed} — {@code #late} element inserted by a page timer
 *       ~500ms after load; assertions use Playwright conditional waits.</li>
 *   <li>{@code /errors} — emits {@code console.error} and an uncaught
 *       exception so failure evidence captures console <em>and</em>
 *       page-error entries.</li>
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

    private static final String IFRAME = """
            <!doctype html>
            <html><head><title>iframe host</title></head><body>
            <h1 id="title">iframe host</h1>
            <iframe id="frame" src="/frame-content"></iframe>
            </body></html>
            """;

    private static final String FRAME_CONTENT = """
            <!doctype html>
            <html><head><title>frame</title></head><body>
            <p id="frame-marker">inside the iframe</p>
            </body></html>
            """;

    private static final String POPUP = """
            <!doctype html>
            <html><head><title>popup host</title></head><body>
            <h1 id="title">popup host</h1>
            <button id="open-popup"
                onclick="window.open('/popup-target', 'e2e-popup')">Open</button>
            </body></html>
            """;

    private static final String POPUP_TARGET = """
            <!doctype html>
            <html><head><title>popup target</title></head><body>
            <h1 id="popup-title">popup target</h1>
            <p id="popup-marker">opened in a new page</p>
            </body></html>
            """;

    private static final String UPLOAD = """
            <!doctype html>
            <html><head><title>upload</title></head><body>
            <h1 id="title">upload</h1>
            <input id="file" type="file" />
            <div id="upload-result"></div>
            <script>
              document.getElementById('file').addEventListener('change', (e) => {
                const f = e.target.files[0];
                const reader = new FileReader();
                reader.onload = () => {
                  document.getElementById('upload-result').textContent =
                    f.name + '|' + f.size + '|' + reader.result;
                };
                reader.readAsText(f);
              });
            </script>
            </body></html>
            """;

    private static final String DOWNLOAD = """
            <!doctype html>
            <html><head><title>download</title></head><body>
            <h1 id="title">download</h1>
            <a id="dl" href="/files/payload.txt" download="payload.txt">Get file</a>
            </body></html>
            """;

    private static final String PAYLOAD = "e2e-download-payload\n";

    private static final String DELAYED = """
            <!doctype html>
            <html><head><title>delayed</title></head><body>
            <h1 id="title">delayed</h1>
            <div id="status">waiting</div>
            <script>
              // Deterministic delayed appearance: the element is inserted by a
              // page timer ~500ms after load; assertions use Playwright's
              // conditional waits — the test itself never sleeps.
              setTimeout(() => {
                const el = document.createElement('p');
                el.id = 'late';
                el.textContent = 'late content';
                document.body.appendChild(el);
                document.getElementById('status').textContent = 'ready';
              }, 500);
            </script>
            </body></html>
            """;

    private static final String ERRORS = """
            <!doctype html>
            <html><head><title>errors</title></head><body>
            <h1 id="title">errors</h1>
            <div id="out"></div>
            <script>
              console.error('fixture page error');
              setTimeout(() => { throw new Error('fixture boom'); }, 50);
            </script>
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
            switch (path) {
                case "/about" -> respond(exchange, ABOUT);
                case "/iframe" -> respond(exchange, IFRAME);
                case "/frame-content" -> respond(exchange, FRAME_CONTENT);
                case "/popup" -> respond(exchange, POPUP);
                case "/popup-target" -> respond(exchange, POPUP_TARGET);
                case "/upload" -> respond(exchange, UPLOAD);
                case "/download" -> respond(exchange, DOWNLOAD);
                case "/delayed" -> respond(exchange, DELAYED);
                case "/errors" -> respond(exchange, ERRORS);
                case "/files/payload.txt" -> {
                    byte[] body = PAYLOAD.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type",
                            "text/plain; charset=utf-8");
                    exchange.getResponseHeaders().set("Content-Disposition",
                            "attachment; filename=\"payload.txt\"");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(body);
                    }
                }
                default -> respond(exchange, INDEX);
            }
        });
        server.start();
        return new FixtureServer(server);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange,
                                String page) throws IOException {
        byte[] body = page.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
