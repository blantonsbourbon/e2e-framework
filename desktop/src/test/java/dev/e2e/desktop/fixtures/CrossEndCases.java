package dev.e2e.desktop.fixtures;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import dev.e2e.core.scope.StepHandle;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.desktop.DesktopApp;
import dev.e2e.desktop.DesktopSession;
import dev.e2e.desktop.DesktopWindow;
import dev.e2e.desktop.LaunchSpec;
import dev.e2e.junit.CaseContext;
import dev.e2e.junit.CaseRequirement;
import dev.e2e.junit.E2eCase;
import dev.e2e.web.WebSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;


/**
 * Cross-end (Web → Desktop) consumer cases for ticket #12, acceptance A8:
 * a single {@code @E2eCase} that requires BOTH ends runs a Web step that
 * generates business data on the loopback {@link CrossEndFixtureServer},
 * then Desktop steps where the fixture app consumes and displays that
 * value — all reported as ONE logical Allure case with ordered steps.
 *
 * <p>Executed through the real JUnit Platform by
 * {@code CrossEndVerificationTest} — never directly by Gradle
 * ({@code excludeTestsMatching dev.e2e.desktop.fixtures.*}).
 *
 * <p>On Linux the Web half runs real Chromium (Playwright) and the Desktop
 * half runs against {@code FakeDesktopEnvironment}'s fake agent-desktop,
 * which models the same UIA tree as the real Windows fixture app
 * ({@code fixtures/e2e-desktop-fixture}). On a Windows node the same case
 * code drives the real app through the real CLI — real-desktop verification
 * remains deferred (see ticket #11).
 *
 * <p>Every method declares {@code requires = {WEB, DESKTOP}}: the desktop
 * requirement triggers {@code DesktopSupport} preflight AND the cross-process
 * desktop session mutex for the whole mixed case, while the web session is
 * created lazily inside the same case scope.
 */
@E2eCase
public class CrossEndCases {

    private static final String MAIN_TITLE = "E2E Fixture";
    private static final String APP = "E2eDesktopFixture.exe";

    private static CrossEndFixtureServer server;

    @BeforeAll
    static void startServer() throws IOException {
        server = CrossEndFixtureServer.start();
    }

    @AfterAll
    static void stopServer() {
        server.close();
    }

    // ================================================================ A8 happy path

    /**
     * A8: Web generates a business record ID; the desktop fixture app
     * consumes it (typed into {@code NameField}, saved) and displays the
     * result ({@code ResultLabel = "saved:<id>"}). One Allure case, ordered
     * web-then-desktop steps.
     */
    @E2eCase(id = "crossend.web-to-desktop", requires = {
            CaseRequirement.WEB, CaseRequirement.DESKTOP})
    @Test
    void webGeneratesDataDesktopConsumesAndDisplays(CaseContext context)
            throws Exception {
        String[] recordId = new String[1];
        runStep(context, "web-create-business-record", (ctx, step) -> {
            recordId[0] = webCreateRecord(ctx);
            return null;
        });

        DesktopWindow[] window = new DesktopWindow[1];
        runStep(context, "desktop-launch-fixture-app", (ctx, step) -> {
            DesktopSession desktop = desktop(ctx);
            DesktopApp app = desktop.launchApp(LaunchSpec.of(APP));
            window[0] = app.windowByTitle(MAIN_TITLE);
            return null;
        });

        runStep(context, "desktop-consume-web-data", (ctx, step) -> {
            window[0].byAutomationId("NameField")
                    .setText(recordId[0], ctx.actionBudget());
            window[0].byAutomationId("SaveButton").click(ctx.actionBudget());
            return null;
        });

        runStep(context, "desktop-verify-displayed-value", (ctx, step) -> {
            window[0].byAutomationId("ResultLabel").expect()
                    .hasValue("saved:" + recordId[0], ctx.assertionBudget());
            return null;
        });

        // The data-flow contract is proven by the desktop-verify step above:
        // ResultLabel only shows "saved:<id>" when the web-generated id was
        // really typed into NameField and saved.
    }

    // ================================================================ A8 failure variants

    /**
     * A8 failure in the WEB half: the web step fails its assertion; evidence
     * attached while the step is open lands on THAT step in Allure, and the
     * desktop half never runs (no desktop session is even created).
     */
    @E2eCase(id = "crossend.web-half-failure", requires = {
            CaseRequirement.WEB, CaseRequirement.DESKTOP},
            config = {"timeouts.assertion=PT5S"})
    @Test
    void webHalfFailureAttachesEvidenceToWebStep(CaseContext context)
            throws Exception {
        runStep(context, "web-create-business-record",
                (ctx, step) -> webCreateRecord(ctx));

        runStep(context, "web-verify-record-page", (ctx, step) -> {
            WebSession session = (WebSession) ctx.webSession();
            Page page = session.page();
            try {
                // Deliberate mismatch: proves failure evidence lands on the
                // correct (web) step of the mixed case.
                PlaywrightAssertions.assertThat(page.locator("#title"))
                        .hasText("not-the-fixture-title");
                return null;
            } catch (Throwable t) {
                step.attach(Evidence.of("web-step-evidence.txt", "text/plain",
                        ("page-url=" + page.url() + "\ntitle="
                                + page.locator("#title").textContent() + "\n")
                                .getBytes(StandardCharsets.UTF_8)));
                throw t;
            }
        });

        // Unreachable on the failure path; present so a regression that
        // "fixes" the web half still exercises the desktop half.
        runStep(context, "desktop-verify-displayed-value", (ctx, step) -> null);
    }

    /**
     * A8 failure in the DESKTOP half: the web half succeeds and produces the
     * business value; the desktop verification step fails its assertion and
     * carries its own evidence; the desktop failure hook additionally
     * attaches session diagnostics at case level.
     */
    @E2eCase(id = "crossend.desktop-half-failure", requires = {
            CaseRequirement.WEB, CaseRequirement.DESKTOP},
            config = {"timeouts.assertion=PT5S"})
    @Test
    void desktopHalfFailureAttachesEvidenceToDesktopStep(CaseContext context)
            throws Exception {
        String[] recordId = new String[1];
        runStep(context, "web-create-business-record", (ctx, step) -> {
            recordId[0] = webCreateRecord(ctx);
            return null;
        });

        DesktopWindow[] window = new DesktopWindow[1];
        runStep(context, "desktop-launch-fixture-app", (ctx, step) -> {
            DesktopSession desktop = desktop(ctx);
            DesktopApp app = desktop.launchApp(LaunchSpec.of(APP));
            window[0] = app.windowByTitle(MAIN_TITLE);
            return null;
        });

        runStep(context, "desktop-consume-web-data", (ctx, step) -> {
            window[0].byAutomationId("NameField")
                    .setText(recordId[0], ctx.actionBudget());
            window[0].byAutomationId("SaveButton").click(ctx.actionBudget());
            return null;
        });

        runStep(context, "desktop-verify-displayed-value", (ctx, step) -> {
            try {
                // Deliberate mismatch against the value the web half made.
                // A JUnit assertion (AssertionError) keeps the case-level
                // Allure status 'failed' rather than 'broken'.
                String actual = window[0].byAutomationId("ResultLabel")
                        .value(ctx.assertionBudget());
                org.junit.jupiter.api.Assertions.assertEquals(
                        "saved:WRONG-" + recordId[0], actual,
                        "deliberate cross-end desktop-half failure");
                return null;
            } catch (Throwable t) {
                String snapshot = window[0].snapshot().root().describe();
                step.attach(Evidence.of("desktop-step-evidence.txt",
                        "text/plain",
                        ("expected=saved:WRONG-" + recordId[0]
                                + "\nactual-tree:\n" + snapshot + "\n")
                                .getBytes(StandardCharsets.UTF_8)));
                throw t;
            }
        });
    }

    // ================================================================ helpers

    /**
     * Runs {@code body} as a named business step. Any throwable marks the
     * step FAILED (never silently PASSED) before it propagates, so Allure
     * step status matches the real outcome. The {@link StepHandle} is
     * handed to the body so step-scoped evidence can be attached while the
     * step is open.
     */
    private static <T> T runStep(CaseContext context, String name,
                                 StepWork<T> body) throws Exception {
        StepHandle step = context.beginStep(Step.of(name));
        try {
            T result = body.run(context, step);
            step.succeed();
            return result;
        } catch (Throwable t) {
            step.fail(t);
            throw t;
        } finally {
            step.close();
        }
    }

    /**
     * Web half: open the loopback fixture, generate one business record and
     * return its ID ({@code REC-<n>}) read back from the DOM.
     */
    private static String webCreateRecord(CaseContext context)
            throws Exception {
        WebSession session = (WebSession) context.webSession();
        Page page = session.page();
        page.navigate(server.baseUrl() + "/");
        PlaywrightAssertions.assertThat(page.locator("#title"))
                .hasText("cross-end fixture");
        page.locator("#new-record").click();
        // The fixture counter is shared across the class's cases, so the ID
        // is REC-<n> for whatever n this click produced — assert the shape,
        // not a literal.
        String id = page.locator("#record-id").textContent();
        assertTrue(id != null && id.matches("REC-\\d+"),
                "generated record id must look like REC-<n>, got '" + id + "'");
        return id;
    }

    private static DesktopSession desktop(CaseContext context)
            throws Exception {
        return (DesktopSession) context.desktopSession();
    }

    @FunctionalInterface
    private interface StepWork<T> {
        T run(CaseContext context, StepHandle step) throws Exception;
    }
}
