dependencies {
    api(project(":taskdule-core"))
    api(project(":taskdule-jdbc"))
    api(project(":taskdule-jackson"))
    api("org.springframework.boot:spring-boot-autoconfigure")
    implementation("org.springframework.boot:spring-boot-jdbc")

    // Generates metadata so IDEs autocomplete taskdule.* in application.yml
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("org.awaitility:awaitility")
    testRuntimeOnly("com.h2database:h2")
}
