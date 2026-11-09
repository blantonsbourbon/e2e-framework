package dev.e2e.junit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a JUnit test method (or test class) as an E2E case managed by
 * {@link E2eExtension}.
 *
 * <ul>
 *   <li>{@link #id()} — explicit, stable case ID. When blank, the method name
 *       is used. Give parameterized or renamed methods an explicit ID so
 *       results stay attributable across runs.</li>
 *   <li>{@link #requires()} — capabilities the case needs. {@link
 *       CaseRequirement#DESKTOP} triggers an environment support check during
 *       init: on an unsupported OS/environment the case <em>fails</em> (it is
 *       never silently skipped green). Cases that do not require Desktop never
 *       trigger desktop dependency checks.</li>
 *   <li>{@link #config()} — per-case configuration overrides as
 *       {@code "key=value"} pairs using canonical {@code ConfigKeys} names
 *       (e.g. {@code "base.url=https://example.com"}). These are the
 *       highest-precedence config layer, resolved and frozen into the
 *       {@code E2eConfig} snapshot before any driver init. Malformed entries
 *       or invalid values fail the case during init as a {@code CONFIG} error.</li>
 * </ul>
 *
 * <p>A method-level annotation takes precedence over a class-level one; when
 * only the class is annotated, all its test methods share that case
 * configuration (each still gets its own case ID derived from the method name
 * unless {@link #id()} is set — prefer method-level IDs for multi-method
 * classes).
 *
 * <p>Desktop selection may also be expressed with the conventional
 * {@code @Tag("desktop")}; both forms trigger the same support check.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
public @interface E2eCase {

    /** Explicit stable case ID; blank means "derive from the method name". */
    String id() default "";

    /** Capabilities this case requires; empty means no extra checks. */
    CaseRequirement[] requires() default {};

    /** Per-case config overrides as {@code key=value} pairs. */
    String[] config() default {};
}
