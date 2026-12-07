// Shared settings for the published library modules.
// The examples are not published, so they get their own setup in examples/*/build.gradle.kts.
val libraryModules = setOf(
    "taskdule-core",
    "taskdule-jdbc",
    "taskdule-jackson",
    "taskdule-spring-boot-autoconfigure",
    "taskdule-spring-boot-starter",
    "taskdule-spring-boot-dashboard",
)

val springBootVersion = providers.gradleProperty("springBootVersion").get()

subprojects {
    if (name !in libraryModules) return@subprojects

    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    configure<JavaPluginExtension> {
        // Build with JDK 25...
        toolchain { languageVersion = JavaLanguageVersion.of(25) }
        withSourcesJar()
        withJavadocJar()
    }

    tasks.withType<JavaCompile>().configureEach {
        // ...but emit Java 21 bytecode so apps on Java 21+ can use the library
        options.release = 21
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial"))
    }

    tasks.withType<Javadoc>().configureEach {
        (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:none", true)
    }

    dependencies {
        // Use the Spring Boot BOM for versions; don't apply the Boot plugin to libraries
        "api"(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))
        "annotationProcessor"(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))

        "testImplementation"("org.springframework.boot:spring-boot-starter-test")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    val allDatabases = project.hasProperty("allDatabases")
    tasks.withType<Test>().configureEach {
        // Tests against real databases (Docker) run with: ./gradlew test -PallDatabases
        useJUnitPlatform { if (!allDatabases) excludeTags("database") }
    }

    configure<PublishingExtension> {
        publications {
            create<MavenPublication>("maven") {
                from(components["java"])
                pom {
                    name = project.name
                    description = "Taskdule: durable background jobs for Java and Spring Boot, " +
                        "stored in the database you already have"
                    url = "https://github.com/gurkanucar/taskdule"
                    licenses {
                        license {
                            name = "Apache License 2.0"
                            url = "https://www.apache.org/licenses/LICENSE-2.0"
                        }
                    }
                }
            }
        }
    }
}
