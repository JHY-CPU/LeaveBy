import org.gradle.api.tasks.Sync

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.aidaily.server.ApplicationKt")
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.logback.classic)

    // Real-model provider: Ktor HTTP client (OkHttp engine).
    implementation(libs.ktor.client.okhttp)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.client.okhttp)
    // MockEngine lets tests exercise the OpenAI-compatible provider without network.
    testImplementation("io.ktor:ktor-client-mock-jvm:3.1.3")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

// --- Windows non-ASCII checkout workaround (test task only) -------------------------------------
// On Windows the JDK launcher reads Gradle's test-worker @argfile using the native code page,
// while Gradle writes it as UTF-8. When this checkout path contains Chinese characters the test
// worker then fails with ClassNotFoundException for every test class. To keep
// `.\gradlew.bat :server:test` working from the real workspace path, mirror the server output
// directories to an ASCII temp directory and use those copies on the test classpath only.
// This does not affect main sources, packaging, or ASCII-path checkouts (where it is skipped).
val needsAsciiTestClasspath = System.getProperty("os.name").lowercase().contains("win") &&
    rootDir.absolutePath.any { it.code > 127 }
val asciiTestRoot = File(
    System.getProperty("java.io.tmpdir"),
    "aidaily-server-test-classpath-" + Integer.toHexString(rootDir.absolutePath.hashCode()),
)
val buildDirectory = layout.buildDirectory
val prepareAsciiTestClasspath = tasks.register<Sync>("prepareAsciiTestClasspath") {
    dependsOn("testClasses", "processTestResources", "processResources")
    from(buildDirectory.dir("classes/kotlin/test")) { into("test-classes") }
    from(buildDirectory.dir("classes/kotlin/main")) { into("main-classes") }
    from(buildDirectory.dir("resources/test")) { into("test-resources") }
    from(buildDirectory.dir("resources/main")) { into("main-resources") }
    into(asciiTestRoot)
}

tasks.test {
    useJUnit()
    // Tests never call a real model endpoint. Make sure no ambient secrets leak into tests.
    environment.remove("LLM_API_KEY")
    environment.remove("LLM_BASE_URL")
    environment.remove("LLM_MODEL")
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    if (needsAsciiTestClasspath) {
        dependsOn(prepareAsciiTestClasspath)
        classpath = project.files(
            File(asciiTestRoot, "test-classes"),
            File(asciiTestRoot, "main-classes"),
            File(asciiTestRoot, "test-resources"),
            File(asciiTestRoot, "main-resources"),
        ) + configurations.testRuntimeClasspath.get()
    }
}
