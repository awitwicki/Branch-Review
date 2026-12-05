import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.branchreview"
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // -PlocalIdePath=/Applications/Rider.app builds against an installed IDE instead of downloading one.
        val localIdePath = providers.gradleProperty("localIdePath").orNull
        if (localIdePath != null) {
            local(localIdePath)
        } else {
            rider(providers.gradleProperty("platformVersion").get())
        }
        bundledPlugin("Git4Idea")
        pluginVerifier()
        testFramework(TestFrameworkType.Platform)
    }

    testImplementation(platform("org.junit:junit-bom:5.14.5"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("junit:junit:4.13.2")
}

intellijPlatform {
    buildSearchableOptions = false

    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = "263"
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides {
            // Verify against the same IDE the plugin is built against.
            val localIdePath = providers.gradleProperty("localIdePath").orNull
            if (localIdePath != null) {
                local(localIdePath)
            } else {
                create(IntelliJPlatformType.Rider, providers.gradleProperty("platformVersion").get()) {
                    useInstaller = false
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        // Do not generate bridge methods for Java interface defaults: they would count as
        // overrides of platform methods the plugin does not actually implement.
        freeCompilerArgs.add("-jvm-default=no-compatibility")
    }
}

tasks {
    test {
        // Tests are plain JUnit 5; the IDE's bundled JUnit Vintage engine fails to initialize here.
        useJUnitPlatform { excludeEngines("junit-vintage") }
    }
}
