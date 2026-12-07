# Testing your jobs

🇬🇧 English | [🇹🇷 Türkçe](testing.tr.md)

- **Unit tests:** call the job method directly; it is a plain method.
- **Integration tests:** H2 works out of the box. To check that code creates the right job
  without running it, disable the worker and inspect it:

```java
@SpringBootTest(properties = "taskdule.worker.enabled=false")
class SignupTest {
    @Autowired Jobs jobs;

    @Test
    void createsWelcomeMail() {
        signup.register(new User("ada@example.com"));
        assertThat(jobs.search(new JobFilter(Set.of(), null, "send-welcome-email", null), null, 10)
                .jobs()).hasSize(1);
    }
}
```

- To run jobs in a test, keep the worker on with a short poll interval
  (`taskdule.worker.poll-interval=100ms`) and wait with Awaitility until
  `jobs.get(id).orElseThrow().status() == SUCCEEDED`.
