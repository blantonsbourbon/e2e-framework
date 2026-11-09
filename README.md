# Pure Java E2E Framework

Java 17 libraries for a JUnit 5 E2E framework. The modules are `core`,
`junit`, `web`, `desktop`, `allure`, and the `examples` test module.
Framework APIs live under `dev.e2e.<module>`.

Use a JDK 17 or newer. The build compiles with `--release 17`, including
when run on JDK 21. No globally installed Gradle is required:

```sh
./gradlew build
```

Windows uses `gradlew.bat`. The first build requires access to the Gradle
distribution service and Maven Central. Gradle and dependency versions
are pinned in the wrapper and `gradle/libs.versions.toml`.

Build artifacts are plain Java jars with sources and Javadocs. To publish
all modules to a local, reviewable Maven repository:

```sh
./gradlew publish
```

The repository is `build/repository`. Coordinates are
`dev.e2e:e2e-core:0.1.0-SNAPSHOT` (and correspondingly `e2e-junit`, `e2e-web`,
`e2e-desktop`, `e2e-allure`, `e2e-examples`). It contains POMs for Maven
consumers and Gradle module metadata. No remote release is configured.
`./gradlew publishToMavenLocal` is also available.

Core has no production dependencies. Adapters depend on Core; consumers
choose the adapters they need. The [Web → JUnit → Allure example](examples/README.md) runs a real Chromium checkout and validates failure evidence and HTML reports. Browser and
Windows Desktop runtime installation belongs to their respective adapters.

Build configuration follows the official [Gradle Java library](https://docs.gradle.org/8.14.3/userguide/java_library_plugin.html)
and [Maven publishing](https://docs.gradle.org/8.14.3/userguide/publishing_maven.html) guidance.
