package io.github.gurkanucar.taskdule.dashboard;

import io.github.gurkanucar.taskdule.autoconfigure.TaskduleAutoConfiguration;
import io.github.gurkanucar.taskdule.core.client.Jobs;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Serves the Taskdule dashboard and its JSON API when {@code taskdule.dashboard.enabled=true}.
 */
@AutoConfiguration(after = TaskduleAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(RouterFunction.class)
@ConditionalOnBooleanProperty("taskdule.dashboard.enabled")
@ConditionalOnBean({Jobs.class, RecurringJobs.class})
@EnableConfigurationProperties(TaskduleDashboardProperties.class)
public class TaskduleDashboardAutoConfiguration {

    @Bean
    RouterFunction<ServerResponse> taskduleDashboardRoutes(Jobs jobs,
            RecurringJobs recurringJobs,
            TaskduleDashboardProperties properties) {
        return new DashboardRoutes(jobs, recurringJobs, properties).routes();
    }
}
