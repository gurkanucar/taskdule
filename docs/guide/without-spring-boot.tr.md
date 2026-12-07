# Spring Boot olmadan

[🇬🇧 English](without-spring-boot.md) | 🇹🇷 Türkçe

```java
DataSource dataSource = ...;
ConnectionProvider connections = new DataSourceConnectionProvider(dataSource);
JdbcSchema.initialize(connections, "taskdule_");

JobStore store = new JdbcJobStore(connections, "taskdule_");
RecurringJobStore recurringStore = new JdbcRecurringJobStore(connections, "taskdule_");
JobSerializer serializer = new JacksonJobSerializer();
JobHandlerRegistry registry = new JobHandlerRegistry();
Clock clock = Clock.systemUTC();

Jobs jobs = new DefaultJobs(store, serializer, clock, JobDefaults.defaults(), registry);
RecurringJobs recurring = new DefaultRecurringJobs(recurringStore, jobs, serializer, clock, registry);

registry.registerAnnotatedMethods(new MailJobs());          // bir nesnenin @Job metotları
registry.register(new SendWelcomeEmailJob());               // JobHandler sınıfları

JobWorker worker = new JobWorker(store, registry, serializer,
        ExponentialBackoffRetryPolicy.defaults(), clock, WorkerSettings.defaults(),
        List.of(new RecurringJobProcessor(recurringStore, jobs, Duration.ofSeconds(5), registry),
                new RetentionTask(store, Map.of(JobStatus.SUCCEEDED, Duration.ofDays(7)),
                        Duration.ofHours(1))));
worker.start();
// ...
worker.stop();
```

`@RecurringJob` annotation'larını yalnızca Spring entegrasyonu okur; Spring olmadan
`recurring.register(...)` kullanın.
