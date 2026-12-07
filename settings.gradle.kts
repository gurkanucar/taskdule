plugins {
    // Downloads the JDK toolchain automatically when it's missing (local machines, JitPack, CI)
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "taskdule"

include(
    "taskdule-core",
    "taskdule-jdbc",
    "taskdule-jackson",
    "taskdule-spring-boot-autoconfigure",
    "taskdule-spring-boot-starter",
    "taskdule-spring-boot-dashboard",
    "examples:basic-example",
    "load-test",
)

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
