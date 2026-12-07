# Job'ları test etme

[🇬🇧 English](testing.md) | 🇹🇷 Türkçe

- **Unit test'ler:** job metodunu doğrudan çağırın; sıradan bir metottur.
- **Entegrasyon test'leri:** H2 kutudan çıktığı gibi çalışır. Kodun doğru job'ı oluşturduğunu job'ı
  çalıştırmadan kontrol etmek için worker'ı kapatıp job'a bakın:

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

- Test içinde job'ları çalıştırmak için worker'ı kısa bir poll aralığıyla açık bırakın
  (`taskdule.worker.poll-interval=100ms`) ve Awaitility ile
  `jobs.get(id).orElseThrow().status() == SUCCEEDED` olana kadar bekleyin.
