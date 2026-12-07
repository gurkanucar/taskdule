# Monitoring and the dashboard

🇬🇧 English | [🇹🇷 Türkçe](monitoring.tr.md)

## Dashboard

```kotlin
implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-dashboard:<version>")
```
```yaml
taskdule.dashboard:
  enabled: true          # off by default
  base-path: /taskdule
  read-only: false       # true: no retry, cancel, delete, pause, resume, run now
```

`http://localhost:8080/taskdule` shows counts per status, a filterable job list, job details with
payload, result, error and attempt history, recurring jobs, and the actions. It refreshes every
5 seconds and uses only same-origin requests (no CDN).

![Job list with counts per status and filters](../public/images/dashboard-jobs.png)

Clicking a job opens its details: payload, result, last error and every attempt with its worker
and error. The buttons depend on the status (retry, cancel, delete).

![A job that succeeded on its second attempt, with its result and attempt history](../public/images/dashboard-job-detail.png)

![A job that failed permanently, with its error and the Retry now button](../public/images/dashboard-failed-job.png)

The **Recurring** tab lists every recurring job with its schedule, next and last run, policies,
and the actions run now, pause and resume.

![Recurring jobs with schedules and actions](../public/images/dashboard-recurring.png)

**It has no authentication of its own.** Protect it, for example with Spring Security:

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/taskdule/**").hasRole("ADMIN")
                    .anyRequest().permitAll())
            .httpBasic(Customizer.withDefaults())
            .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
            .build();
}
```

The page sends the `X-XSRF-TOKEN` header from the `XSRF-TOKEN` cookie, so cookie-based CSRF
protection works as is.

## JSON API

Under `{base-path}/api`, used by the page and usable by scripts:

| Request | |
|---|---|
| `GET /stats` | Counts per status |
| `GET /jobs?status=FAILED,RETRYING&queue=&type=&correlationId=&cursor=&limit=50` | List (no payloads) |
| `GET /jobs/{id}` | One job with payload, result and error |
| `GET /jobs/{id}/attempts` | Attempt history |
| `POST /jobs/{id}/retry`, `POST /jobs/{id}/cancel`, `DELETE /jobs/{id}` | Actions (403 when read-only, 409 when not possible) |
| `GET /recurring` | Recurring definitions |
| `POST /recurring/{name}/pause`, `/resume`, `/trigger` | Actions |

## Logs

Logger `io.github.gurkanucar.taskdule`. Worth alerting on: `Recovered N job(s) whose worker
stopped responding`, `failed permanently`, `has no handler on this worker`, `Could not store the
outcome`.
