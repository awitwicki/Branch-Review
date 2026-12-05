plugins {
    // Lets Gradle download the JDK required by the target platform when it is not installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "branch-review"
