package io.github.gurkanucar.taskdule.loadtest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Runs as a worker ({@code lt.role=worker}) or as the test driver ({@code lt.role=driver}). */
@SpringBootApplication
public class LoadTestApplication {

    public static void main(String[] args) {
        SpringApplication.run(LoadTestApplication.class, args);
    }
}
