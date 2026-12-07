package io.github.gurkanucar.taskdule.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.job.JobId;
import io.github.gurkanucar.taskdule.core.job.JobStatus;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobDefinition;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

class TaskduleDashboardTest {

    @SpringBootApplication
    static class App {
    }

    @Nested
    @SpringBootTest(classes = App.class, properties = {
            "taskdule.dashboard.enabled=true",
            "taskdule.dashboard.base-path=/admin/jobs",
            "taskdule.worker.enabled=false",
            "spring.datasource.url=jdbc:h2:mem:dashboard;DB_CLOSE_DELAY=-1"})
    @AutoConfigureMockMvc
    class Enabled {

        @Autowired MockMvc mvc;
        @Autowired Jobs jobs;
        @Autowired RecurringJobs recurringJobs;

        @Test
        void servesThePageWithItsBasePath() throws Exception {
            mvc.perform(get("/admin/jobs")).andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"/admin/jobs\"")))
                    .andExpect(content().string(containsString("const READ_ONLY = false;")));
        }

        @Test
        void listsShowsAndChangesJobs() throws Exception {
            JobId id = jobs.enqueue("dashboard-test", "<script>hi</script>");

            mvc.perform(get("/admin/jobs/api/stats")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.counts.PENDING").isNumber());
            mvc.perform(get("/admin/jobs/api/jobs").param("type", "dashboard-test"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.jobs", hasSize(1)))
                    .andExpect(jsonPath("$.jobs[0].id").value(id.toString()))
                    .andExpect(jsonPath("$.jobs[0].payload").doesNotExist());
            mvc.perform(get("/admin/jobs/api/jobs/" + id)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.payload").value("\"<script>hi</script>\""));

            mvc.perform(post("/admin/jobs/api/jobs/" + id + "/cancel"))
                    .andExpect(status().isOk());
            assertThat(jobs.get(id).orElseThrow().status()).isEqualTo(JobStatus.CANCELLED);
            mvc.perform(post("/admin/jobs/api/jobs/" + id + "/cancel"))
                    .andExpect(status().isConflict());
            mvc.perform(get("/admin/jobs/api/jobs/" + id + "/attempts"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));

            mvc.perform(get("/admin/jobs/api/jobs/not-a-uuid"))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/admin/jobs/api/jobs/" + JobId.random()))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/admin/jobs/api/jobs").param("status", "nope"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void managesRecurringJobs() throws Exception {
            recurringJobs.register(RecurringJobDefinition.builder("nightly", "dashboard-test")
                    .every(Duration.ofHours(1)).build());

            mvc.perform(get("/admin/jobs/api/recurring")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("nightly"))
                    .andExpect(jsonPath("$[0].paused").value(false));
            mvc.perform(post("/admin/jobs/api/recurring/nightly/pause"))
                    .andExpect(status().isOk());
            assertThat(recurringJobs.find("nightly").orElseThrow().paused()).isTrue();
            mvc.perform(post("/admin/jobs/api/recurring/nightly/trigger"))
                    .andExpect(status().isOk());
            mvc.perform(post("/admin/jobs/api/recurring/missing/resume"))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    @SpringBootTest(classes = App.class, properties = {
            "taskdule.dashboard.enabled=true",
            "taskdule.dashboard.read-only=true",
            "taskdule.worker.enabled=false",
            "spring.datasource.url=jdbc:h2:mem:dashboard-ro;DB_CLOSE_DELAY=-1"})
    @AutoConfigureMockMvc
    class ReadOnly {

        @Autowired MockMvc mvc;
        @Autowired Jobs jobs;

        @Test
        void rejectsChanges() throws Exception {
            JobId id = jobs.enqueue("dashboard-test", null);
            mvc.perform(get("/taskdule/api/jobs/" + id)).andExpect(status().isOk());
            mvc.perform(post("/taskdule/api/jobs/" + id + "/cancel"))
                    .andExpect(status().isForbidden());
            assertThat(jobs.get(id).orElseThrow().status()).isEqualTo(JobStatus.PENDING);
        }
    }

    @Nested
    @SpringBootTest(classes = App.class, properties = {
            "taskdule.worker.enabled=false",
            "spring.datasource.url=jdbc:h2:mem:dashboard-off;DB_CLOSE_DELAY=-1"})
    @AutoConfigureMockMvc
    class DisabledByDefault {

        @Autowired MockMvc mvc;

        @Test
        void servesNothing() throws Exception {
            mvc.perform(get("/taskdule/api/stats")).andExpect(status().isNotFound());
        }
    }
}
