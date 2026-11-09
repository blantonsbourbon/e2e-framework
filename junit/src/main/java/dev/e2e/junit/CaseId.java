package dev.e2e.junit;
import java.lang.annotation.*;
/** Stable business identity, independent of display name and execution UUID. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface CaseId { String value(); }
