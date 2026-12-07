// Optional web dashboard. Needs a Spring MVC application.
dependencies {
    api(project(":taskdule-spring-boot-autoconfigure"))
    compileOnly("org.springframework:spring-webmvc")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testRuntimeOnly("com.h2database:h2")
}
