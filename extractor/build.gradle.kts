/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

val ciSigningKey: String? = System.getenv("PGP_PRIVATE_SIGNING_KEY")
val ciSigningPassword: String? = System.getenv("PGP_PRIVATE_SIGNING_KEY_PASSWORD")
val shouldSignCIRelease: Boolean
    get() = !ciSigningKey.isNullOrEmpty() && !ciSigningPassword.isNullOrEmpty()

val lastCommitHash: String = providers.exec {
    workingDir = rootDir
    commandLine("git", "rev-parse", "--short", "HEAD")
}.standardOutput.asText.map { it.trim() }.get()

plugins {
    alias(libs.plugins.google.protobuf)
    checkstyle
    `maven-publish`
    signing
}

java {
    withSourcesJar()
    withJavadocJar()
}

sourceSets {
    main {
        java.srcDir("../timeago-parser/src/main/java")
    }
}

// Protobuf files would uselessly end up in the JAR otherwise, see
// https://github.com/google/protobuf-gradle-plugin/issues/390
tasks.jar {
    exclude("**/*.proto")
    includeEmptyDirs = false
}

tasks.test {
    // Test logging setup
    testLogging {
        events = setOf(TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
    }

    // Pass on downloader type to tests for different CI jobs. See DownloaderFactory.java and ci.yml
    if (System.getProperties().containsKey("downloader")) {
        systemProperty("downloader", System.getProperty("downloader"))
    }
    // The live benchmark and its settings, see YoutubeStreamBenchmarkTest
    listOf(
        "benchmark", "benchmark.videos", "benchmark.rounds", "benchmark.warmup",
        "benchmark.parsing", "benchmark.iterations"
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
    useJUnitPlatform {
        // The smoke tests need the network and only run when asked for, see YoutubeSmokeTest. The
        // benchmark is switched on by its own property, see YoutubeStreamBenchmarkTest
        val tags = System.getProperty("junit.tags")
        if (tags != null) {
            includeTags(tags)
        } else {
            excludeTags("smoke")
        }
    }
    dependsOn(tasks.checkstyleMain) // run checkstyle when testing
}

// https://checkstyle.org/#JRE_and_JDK
tasks.withType<Checkstyle>().configureEach {
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

checkstyle {
    configDirectory = rootProject.file("checkstyle")
    isIgnoreFailures = false
    isShowViolations = true
    toolVersion = libs.versions.checkstyle.get()
}

// Exclude Protobuf generated files from Checkstyle
tasks.checkstyleMain {
    exclude(
        "org/cleanpipe/extractor/services/youtube/protos",
        "org/cleanpipe/extractor/timeago"
    )
}

tasks.checkstyleTest {
    isEnabled = false // do not checkstyle test files
}

dependencies {
    implementation(libs.newpipe.nanojson)
    implementation(libs.jsoup)
    implementation(libs.google.jsr305)
    implementation(libs.google.protobuf)

    checkstyle(libs.puppycrawl.checkstyle)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testImplementation(libs.junit.jupiter.params)

    testImplementation(libs.squareup.okhttp)
    testImplementation(libs.google.gson)
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.lib.get()}"
    }

    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                named("java") {
                    option("lite")
                }
            }
        }
    }
}

// Run "./gradlew publishReleasePublicationToLocalRepository" to generate release JARs locally
publishing {
    publications {
        val mavenGroupId = "org.cleanpipe"
        val mavenArtifactId = "extractor"
        fun MavenPublication.setupPOM() = pom {
            name = "CleanPipe Extractor"
            description = "A library for extracting data from YouTube, used in CleanPipe"
            url = "https://github.com/Cellulose-Type-C/CleanPipeExtractor"

            licenses {
                license {
                    name = "GNU General Public License v3.0 or later"
                    url = "https://www.gnu.org/licenses/gpl-3.0.txt"
                }
            }

            scm {
                url = "https://github.com/Cellulose-Type-C/CleanPipeExtractor"
                connection = "scm:git:git@github.com:Cellulose-Type-C/CleanPipeExtractor.git"
                developerConnection = "scm:git:git@github.com:Cellulose-Type-C/CleanPipeExtractor.git"
            }

            developers {
                developer {
                    id = "cellulose-type-c"
                    name = "Cellulose-Type-C"
                    url = "https://github.com/Cellulose-Type-C"
                }
            }
        }

        create<MavenPublication>("release") {
            groupId = mavenGroupId
            artifactId = mavenArtifactId
            version = rootProject.version.toString()

            afterEvaluate {
                from(components["java"])
            }

            setupPOM()
        }
        create<MavenPublication>("snapshot") {
            groupId = mavenGroupId
            artifactId = mavenArtifactId
            version = "$lastCommitHash-SNAPSHOT"

            afterEvaluate {
                from(components["java"])
            }

            setupPOM()
        }
        repositories {
            maven {
                name = "sonatype"
                url = uri("https://central.sonatype.com/repository/maven-snapshots/")
                credentials {
                    username = System.getenv("SONATYPE_MAVEN_CENTRAL_USERNAME")
                    password = System.getenv("SONATYPE_MAVEN_CENTRAL_PASSWORD")
                }
            }
            maven {
                name = "local"
                url = uri(layout.buildDirectory.dir("maven"))
            }
        }
    }
}

signing {
    setRequired(shouldSignCIRelease)
    useInMemoryPgpKeys(ciSigningKey, ciSigningPassword)
    // Both publications are signed when a key is configured; a manual publish without
    // one stays unsigned (and CI only ever publishes the snapshot, with a key).
    sign(publishing.publications["snapshot"], publishing.publications["release"])
}
