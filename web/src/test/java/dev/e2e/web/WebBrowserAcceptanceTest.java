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
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/** Real browsers only: no assumptions, simulation or substitute driver. */
@Tag("web-browser")
class WebBrowserAcceptanceTest {
    @RegisterExtension static E2eExtension e2e = E2eExtension.builder().overrides(acceptanceOverrides()).build();

    static Map<String,Object> acceptanceOverrides() {
        var overrides = new HashMap<String,Object>();
        String executable = System.getProperty("e2e.acceptance.browserExecutable");
        if (executable != null) overrides.put("web.options", Map.of("launch", Map.of("executablePath", Path.of(executable))));
        return overrides;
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
        context.scope().registerLifecycle(new CaseLifecycle() {
            @Override public void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink sink) {
                assertSame(page, web.existingPage().orElseThrow());
                assertFalse(page.isClosed());
            }
            @Override public void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink sink) {
                assertTrue(page.isClosed());
                assertFalse(browser.isConnected());
            }
        });
    }

    @Test void parallelCasesHaveIndependentCookiesStorageAndOwnerThreadCleanup() {
        ParallelCases.ready = new CyclicBarrier(2);
        var summary = new SummaryGeneratingListener();
        var request = LauncherDiscoveryRequestBuilder.request().selectors(selectClass(ParallelCases.class))
            .configurationParameter("junit.jupiter.execution.parallel.enabled", "true")
            .configurationParameter("junit.jupiter.execution.parallel.config.strategy", "fixed")
            .configurationParameter("junit.jupiter.execution.parallel.config.fixed.parallelism", "2").build();
        LauncherFactory.create().execute(request, summary);
        assertEquals(2, summary.getSummary().getTestsSucceededCount(), summary.getSummary().getFailures().toString());
    }
    @Tag("web-browser")
    @Execution(ExecutionMode.CONCURRENT)
    public static class ParallelCases {
        static CyclicBarrier ready;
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
            page.evaluate("identity => localStorage.setItem('identity', identity)", identity);
            ready.await(20, TimeUnit.SECONDS);
            assertEquals(identity, page.evaluate("localStorage.getItem('identity')"));
            assertEquals(identity, nativeContext.cookies().stream().filter(cookie -> cookie.name.equals("identity")).findFirst().orElseThrow().value);
            var browser = web.browser();
            context.scope().registerLifecycle(new CaseLifecycle() {
                @Override public void afterCleanup(CaseScope owner, TimeoutBudget budget, EvidenceSink evidence) {
                    assertTrue(page.isClosed());
                    assertFalse(browser.isConnected());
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
