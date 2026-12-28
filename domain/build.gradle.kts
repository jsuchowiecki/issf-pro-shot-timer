// Pure JVM module: the timing engine, models, analysis, detection DSP and statistics.
// No Android imports allowed here — everything is unit-testable without an emulator.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlinx.kover")
}

// ./gradlew :domain:koverHtmlReport for the report, :domain:koverVerify for the gate.
kover {
    reports {
        verify {
            rule("Line coverage of the rules, timing and detection logic") { minBound(90) }
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // Forward the golden-file record flag into the forked test JVM:
    //   ./gradlew :domain:test -Dgolden.record=true
    System.getProperty("golden.record")?.let { systemProperty("golden.record", it) }
    // Same for the detection benchmark baseline: -Dbenchmark.record=true
    System.getProperty("benchmark.record")?.let { systemProperty("benchmark.record", it) }
    // Folder with real gunshot recordings, see RealRecordingsTest
    System.getProperty("benchmark.recordings")?.let { systemProperty("benchmark.recordings", it) }
    testLogging {
        events("failed", "skipped")
        showStandardStreams = false
    }
}
