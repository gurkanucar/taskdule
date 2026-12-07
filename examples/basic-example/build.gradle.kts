plugins {
    java
    id("org.springframework.boot") version "4.2.0" // keep in sync with gradle.properties
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation(project(":taskdule-spring-boot-starter"))
    implementation(project(":taskdule-spring-boot-dashboard"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    runtimeOnly("com.h2database:h2")
}
