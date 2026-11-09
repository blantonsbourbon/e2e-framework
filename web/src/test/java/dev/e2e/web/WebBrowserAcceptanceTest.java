package dev.e2e.web;

import dev.e2e.core.*;
import dev.e2e.junit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.Page;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipFile;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/** Real browsers only: no assumptions, simulation or substitute driver. */
@Tag("web-browser")
class WebBrowserAcceptanceTest {
    @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(acceptanceOverrides()).build();

    static Map<String,Object> acceptanceOverrides() {
        var overrides = new HashMap<String,Object>();
        overrides.put("evidence.policy", "always");
        String executable = System.getProperty("e2e.acceptance.browserExecutable");
        if (executable != null) overrides.put("web.options", Map.of("launch", Map.of("executablePath", Path.of(executable))));
        return overrides;
    }

    @Test void iframePopupUploadDownloadAndConditionalWaitUseNativeApis(CaseContext context, @TempDir Path files) throws Exception {
        // WebKit does not consistently turn route.fulfill attachments into download events.
        // Serve actual bytes while the page/frame/popup routes still exercise owner-thread callbacks.
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/download", exchange -> {
            byte[] body = "Receipt for Ada\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=receipt.txt");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        context.scope().registerResource(new ResourceRegistration("fixture.http", Ownership.FRAMEWORK_OWNED,
            budget -> server.stop(0)));
        var web = context.session(WebSession.class);
        var page = web.page();
        Thread owner = Thread.currentThread();
        web.browserContext().route("**/*", route -> {
            assertSame(owner, Thread.currentThread(), "Fixture routing stays on the case owner");
            String url = route.request().url();
            if (url.endsWith("/frame")) {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<label>Frame name<input aria-label='Frame name'></label>"));
            } else if (url.endsWith("/popup")) {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("""
                    <h1>Popup receipt</h1><script>
                    console.log('popup first script'); setTimeout(() => { throw new Error('popup first error'); }, 0);
                    </script>
                    """));
            } else if (url.endsWith("/download")) {
                route.resume();
            } else {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("""
                    <!doctype html><title>Native interactions</title>
                    <iframe title="Details" src="/frame"></iframe>
                    <button onclick="window.open('/popup')">Open receipt</button>
                    <label>Upload note<input aria-label="Upload note" type="file"
                      onchange="this.files[0].text().then(text => document.querySelector('output').textContent=text)"></label>
                    <output></output><a href="/download">Download receipt</a>
                    <button onclick="Promise.resolve().then(() => document.querySelector('#status').textContent='Ready')">Process</button>
                    <p id="status">Pending</p><script>console.log('primary page ready')</script>
                    """));
            }
        });
        page.navigate("http://127.0.0.1:" + server.getAddress().getPort() + "/interactions");
        var frameName = page.frameLocator("iframe").getByLabel("Frame name");
        frameName.fill("Ada");
        assertThat(frameName).hasValue("Ada");
        Page popup = page.waitForPopup(() -> page.getByText("Open receipt").click());
        assertThat(popup.locator("h1")).hasText("Popup receipt");
        web.browserContext().waitForCondition(() -> web.consoleMessages().stream().anyMatch(text -> text.contains("popup first script"))
            && web.pageErrors().stream().anyMatch(text -> text.contains("popup first error")),
            new com.microsoft.playwright.BrowserContext.WaitForConditionOptions().setTimeout(web.assertionTimeoutMillis()));
        Path upload = Files.writeString(files.resolve("note.txt"), "Uploaded note for Ada");
        page.getByLabel("Upload note").setInputFiles(upload);
        assertThat(page.locator("output")).hasText("Uploaded note for Ada");
        var download = page.waitForDownload(() -> page.getByText("Download receipt").click());
        assertEquals("receipt.txt", download.suggestedFilename());
        Path receipt = files.resolve(download.suggestedFilename());
        download.saveAs(receipt);
        assertEquals("Receipt for Ada\n", Files.readString(receipt));
        page.getByText("Process", new Page.GetByTextOptions().setExact(true)).click();
        page.waitForFunction("document.querySelector('#status').textContent === 'Ready'", null,
            new Page.WaitForFunctionOptions().setTimeout(web.assertionTimeoutMillis()));
        assertThat(page.locator("#status")).hasText("Ready");
        context.scope().registerLifecycle(new CaseLifecycle() {
            @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink evidence) throws Exception {
                assertSame(owner, Thread.currentThread());
                assertTrue(page.isClosed());
                assertTrue(popup.isClosed());
                if (context.config().get(ConfigKeys.WEB_TRACE) && context.config().get(ConfigKeys.EVIDENCE_LOGS)) {
                    try (var trace = new ZipFile(web.tracePath().orElseThrow().toFile())) {
                        var entry = trace.stream().filter(item -> item.getName().endsWith(".trace")).findFirst().orElseThrow();
                        assertTrue(trace.getInputStream(entry).readAllBytes().length > 0);
                    }
                }
            }
        });
    }

    @Test void nativePageAndLocatorOperateOnTheOwnerAndResourcesClose(CaseContext context) throws Exception {
        var web = context.session(WebSession.class);
        assertSame(web, context.session(WebSession.class));
        assertEquals(context.config().get(ConfigKeys.WEB_BROWSER).name().toLowerCase(Locale.ROOT), web.browser().browserType().name());
        var page = web.page();
        page.setContent("<label>Name <input aria-label='Name'></label><button onclick=\"document.querySelector('output').textContent=document.querySelector('input').value\">Save</button><output></output>");
        page.getByLabel("Name").fill("Ada");
        page.getByText("Save").click();
        assertThat(page.locator("output")).hasText("Ada");
        var foreignFailure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var thread = new Thread(() -> {
            try { web.page(); } catch (Throwable failure) { foreignFailure.set(failure); }
        });
        thread.start();
        thread.join();
        assertInstanceOf(DriverOperationException.class, foreignFailure.get());
        var browser = web.browser();
        String measuredVersion = browser.version();
        assertFalse(measuredVersion.isBlank());
        assertEquals(measuredVersion, context.scope().runtimeFacts().get("browser.version"));
        assertEquals("1.61.0", context.scope().runtimeFacts().get("playwright.version"));
        context.scope().registerLifecycle(new CaseLifecycle() {
            @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                assertSame(page, web.existingPage().orElseThrow());
                assertFalse(page.isClosed());
            }
            @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) {
                assertTrue(page.isClosed());
                assertFalse(browser.isConnected());
                assertEquals(measuredVersion, scope.runtimeFacts().get("browser.version"), "Measured identity survives native cleanup");
            }
        });
    }

    @Test void parallelCasesHaveIndependentCookiesStorageAndOwnerThreadCleanup() {
        ParallelCases.ready = new CyclicBarrier(2);
        ParallelCases.artifacts.clear();
        var summary = new SummaryGeneratingListener();
        var request = LauncherDiscoveryRequestBuilder.request().selectors(selectClass(ParallelCases.class))
            .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
            .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
            .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2").build();
        LauncherFactory.create().execute(request, summary);
        assertEquals(2, summary.getSummary().getTestsSucceededCount(), summary.getSummary().getFailures().toString());
        assertEquals(2, new HashSet<>(ParallelCases.artifacts.values()).size(), "Parallel cases own separate evidence directories");
    }
    @Tag("web-browser")
    @Execution(ExecutionMode.CONCURRENT)
    public static class ParallelCases {
        static CyclicBarrier ready;
        static final Map<String,Path> artifacts = new ConcurrentHashMap<>();
        @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(acceptanceOverrides()).build();
        @Test void alice(CaseContext context) throws Exception { isolated(context, "alice"); }
        @Test void bob(CaseContext context) throws Exception { isolated(context, "bob"); }
        private void isolated(CaseContext context, String identity) throws Exception {
            var web = context.session(WebSession.class);
            var nativeContext = web.browserContext();
            var page = web.page();
            page.route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<h1>Isolated</h1>")));
            nativeContext.addCookies(List.of(new Cookie("identity", identity).setDomain("fixture.e2e.test").setPath("/")));
            page.navigate("https://fixture.e2e.test/");
            page.evaluate("identity => { localStorage.setItem('identity', identity); document.querySelector('h1').textContent='Isolated '+identity; }", identity);
            page.evaluate("identity => console.log('owner '+identity)", identity);
            ready.await(20, TimeUnit.SECONDS);
            assertThat(page.locator("h1")).hasText("Isolated " + identity);
            assertEquals(identity, page.evaluate("localStorage.getItem('identity')"));
            assertEquals(identity, nativeContext.cookies().stream().filter(cookie -> cookie.name.equals("identity")).findFirst().orElseThrow().value);
            var browser = web.browser();
            Thread worker = Thread.currentThread();
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void afterCleanup(CaseScope owner, TimeoutBudget budget, EvidenceSink evidence) throws Exception {
                    assertSame(worker, Thread.currentThread());
                    assertTrue(page.isClosed());
                    assertFalse(browser.isConnected());
                    Path directory = web.artifactDirectory().orElseThrow();
                    artifacts.put(identity, directory);
                    if (context.config().get(ConfigKeys.EVIDENCE_LOGS)) {
                        String log = Files.readString(directory.resolve("console.txt"));
                        assertTrue(log.contains("owner " + identity));
                        assertFalse(log.contains("owner " + (identity.equals("alice") ? "bob" : "alice")));
                    }
                }
            });
        }
    }

    @Test void explicitLoginStateIsReadOnlyAndNeverCarriesMutationIntoNextCase(@TempDir Path directory) throws Exception {
        Path state = directory.resolve("login.json");
        String original = "{\"cookies\":[{\"name\":\"identity\",\"value\":\"seed\",\"domain\":\"fixture.e2e.test\",\"path\":\"/\",\"expires\":-1,\"httpOnly\":false,\"secure\":false,\"sameSite\":\"Lax\"}],\"origins\":[{\"origin\":\"https://fixture.e2e.test\",\"localStorage\":[{\"name\":\"identity\",\"value\":\"seed\"}]}]}";
        Files.writeString(state, original);
        StorageCases.state = state;
        var summary = WebSessionTest.run(StorageCases.class);
        assertEquals(2, summary.getSummary().getTestsSucceededCount(), summary.getSummary().getFailures().toString());
        assertEquals(original, Files.readString(state));
    }
    @Tag("web-browser")
    @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
    public static class StorageCases {
        static Path state;
        @RegisterExtension E2eExtension e2e = E2eExtension.builder().overrides(withState()).build();
        static Map<String,Object> withState() {
            var values = acceptanceOverrides(); values.put("web.storage.state", state); return values;
        }
        @Test @Order(1) void changesAreCaseLocal(CaseContext context) {
            var web = seeded(context);
            web.page().evaluate("localStorage.setItem('identity', 'changed')");
            web.browserContext().addCookies(List.of(new Cookie("identity", "changed").setDomain("fixture.e2e.test").setPath("/")));
        }
        @Test @Order(2) void nextCaseStillLoadsOriginal(CaseContext context) { seeded(context); }
        private WebSession seeded(CaseContext context) {
            var web = context.session(WebSession.class);
            var page = web.page();
            page.route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<h1>Read only state</h1>")));
            page.navigate("https://fixture.e2e.test/");
            assertEquals("seed", page.evaluate("localStorage.getItem('identity')"));
            assertEquals("seed", web.browserContext().cookies().stream().filter(cookie -> cookie.name.equals("identity")).findFirst().orElseThrow().value);
            return web;
        }
    }
}
