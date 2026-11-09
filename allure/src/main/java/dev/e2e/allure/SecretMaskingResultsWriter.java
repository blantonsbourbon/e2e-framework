package dev.e2e.allure;

import dev.e2e.core.secret.Secrets;
import io.qameta.allure.AllureResultsWriter;
import io.qameta.allure.model.Attachment;
import io.qameta.allure.model.FixtureResult;
import io.qameta.allure.model.Label;
import io.qameta.allure.model.Link;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.model.TestResultContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * {@link AllureResultsWriter} decorator that masks known secrets at the very
 * last point before serialization (A16: 敏感参数在序列化前排除或脱敏；报告
 * 显示层的隐藏不能代替原始数据处理).
 *
 * <p>Upstream reporters already mask what they control (step parameters,
 * evidence payloads, diagnostics); this writer is the defense-in-depth
 * boundary for everything else the official Allure adapter writes —
 * case-level {@code statusDetails} message/trace, fixture results,
 * container details, labels, links and attachment names. Text attachment
 * payloads ({@code *.txt}/{@code *.log}/{@code *.json}/… names) are masked
 * too; binary payloads pass through untouched because they cannot be masked
 * reliably — producers must mark those {@code Evidence.sensitive()} or drop
 * them via attachment policy instead.
 */
final class SecretMaskingResultsWriter implements AllureResultsWriter {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(SecretMaskingResultsWriter.class);

    private final AllureResultsWriter delegate;

    SecretMaskingResultsWriter(AllureResultsWriter delegate) {
        this.delegate = delegate;
    }

    @Override
    public void write(TestResult result) {
        maskTestResult(result);
        delegate.write(result);
    }

    @Override
    public void write(TestResultContainer container) {
        if (container != null) {
            container.setName(Secrets.mask(container.getName()));
            container.setDescription(Secrets.mask(container.getDescription()));
            container.setDescriptionHtml(
                    Secrets.mask(container.getDescriptionHtml()));
            maskFixtures(container.getBefores());
            maskFixtures(container.getAfters());
        }
        delegate.write(container);
    }

    @Override
    public void write(String name, InputStream in) {
        if (in == null || !isTextualAttachmentName(name)) {
            delegate.write(name, in);
            return;
        }
        try {
            byte[] masked = Secrets.mask(new String(in.readAllBytes(),
                    StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            delegate.write(name, new ByteArrayInputStream(masked));
        } catch (IOException e) {
            LOGGER.warn("Failed to mask attachment '{}'", name, e);
            delegate.write(name, in);
        }
    }

    // ---- model masking ----

    private static void maskTestResult(TestResult tr) {
        if (tr == null) {
            return;
        }
        tr.setName(Secrets.mask(tr.getName()));
        tr.setFullName(Secrets.mask(tr.getFullName()));
        tr.setTestCaseName(Secrets.mask(tr.getTestCaseName()));
        tr.setHistoryId(Secrets.mask(tr.getHistoryId()));
        tr.setDescription(Secrets.mask(tr.getDescription()));
        tr.setDescriptionHtml(Secrets.mask(tr.getDescriptionHtml()));
        maskStatusDetails(tr.getStatusDetails());
        maskParameters(tr.getParameters());
        maskSteps(tr.getSteps());
        maskAttachments(tr.getAttachments());
        maskLabels(tr.getLabels());
        maskLinks(tr.getLinks());
    }

    private static void maskFixtures(List<FixtureResult> fixtures) {
        if (fixtures == null) {
            return;
        }
        for (FixtureResult fixture : fixtures) {
            if (fixture == null) {
                continue;
            }
            fixture.setName(Secrets.mask(fixture.getName()));
            fixture.setDescription(Secrets.mask(fixture.getDescription()));
            fixture.setDescriptionHtml(Secrets.mask(fixture.getDescriptionHtml()));
            maskStatusDetails(fixture.getStatusDetails());
            maskParameters(fixture.getParameters());
            maskSteps(fixture.getSteps());
            maskAttachments(fixture.getAttachments());
        }
    }

    private static void maskSteps(List<StepResult> steps) {
        if (steps == null) {
            return;
        }
        for (StepResult step : steps) {
            if (step == null) {
                continue;
            }
            step.setName(Secrets.mask(step.getName()));
            step.setDescription(Secrets.mask(step.getDescription()));
            step.setDescriptionHtml(Secrets.mask(step.getDescriptionHtml()));
            maskStatusDetails(step.getStatusDetails());
            maskParameters(step.getParameters());
            maskSteps(step.getSteps());
            maskAttachments(step.getAttachments());
        }
    }

    private static void maskParameters(List<Parameter> parameters) {
        if (parameters == null) {
            return;
        }
        for (Parameter p : parameters) {
            if (p == null) {
                continue;
            }
            p.setName(Secrets.mask(p.getName()));
            // Credential-bearing parameter names collapse entirely; other
            // values are scanned for known secret occurrences.
            p.setValue(Secrets.isSensitiveName(p.getName())
                    ? "***"
                    : Secrets.mask(p.getValue()));
        }
    }

    private static void maskAttachments(List<Attachment> attachments) {
        if (attachments == null) {
            return;
        }
        for (Attachment a : attachments) {
            if (a != null) {
                a.setName(Secrets.mask(a.getName()));
            }
        }
    }

    private static void maskLabels(List<Label> labels) {
        if (labels == null) {
            return;
        }
        for (Label l : labels) {
            if (l != null) {
                l.setName(Secrets.mask(l.getName()));
                l.setValue(Secrets.mask(l.getValue()));
            }
        }
    }

    private static void maskLinks(List<Link> links) {
        if (links == null) {
            return;
        }
        for (Link l : links) {
            if (l != null) {
                l.setName(Secrets.mask(l.getName()));
                l.setUrl(Secrets.mask(l.getUrl()));
            }
        }
    }

    private static void maskStatusDetails(StatusDetails details) {
        if (details == null) {
            return;
        }
        details.setMessage(Secrets.mask(details.getMessage()));
        details.setTrace(Secrets.mask(details.getTrace()));
    }

    private static boolean isTextualAttachmentName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".txt") || lower.endsWith(".log")
                || lower.endsWith(".json") || lower.endsWith(".csv")
                || lower.endsWith(".md") || lower.endsWith(".yaml")
                || lower.endsWith(".yml") || lower.endsWith(".html")
                || lower.endsWith(".xml");
    }
}
