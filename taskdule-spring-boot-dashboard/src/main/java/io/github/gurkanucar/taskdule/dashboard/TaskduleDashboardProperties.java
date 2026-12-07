package io.github.gurkanucar.taskdule.dashboard;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code taskdule.dashboard.*}.
 *
 * <p>The dashboard has no authentication of its own. Protect {@code basePath} with Spring
 * Security (or your gateway) before enabling it anywhere but locally.
 *
 * @param enabled serve the dashboard; off by default
 * @param basePath URL path of the dashboard
 * @param readOnly hide and reject retry, cancel, delete, pause, resume and trigger
 */
@ConfigurationProperties("taskdule.dashboard")
public record TaskduleDashboardProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("/taskdule") String basePath,
        @DefaultValue("false") boolean readOnly) {

    public TaskduleDashboardProperties {
        if (!basePath.startsWith("/") || basePath.endsWith("/") && basePath.length() > 1) {
            throw new IllegalArgumentException(
                    "taskdule.dashboard.base-path must start with / and not end with /");
        }
    }
}
