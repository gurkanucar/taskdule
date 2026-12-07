// Multi-instance load and chaos test; see load-test/README.md. Not published.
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
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("com.mysql:mysql-connector-j")
    runtimeOnly("org.mariadb.jdbc:mariadb-java-client")
    runtimeOnly("com.oracle.database.jdbc:ojdbc11")
    runtimeOnly("com.h2database:h2")
}

tasks.bootJar { archiveFileName = "load-test.jar" }
