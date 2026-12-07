# Monitoring ve dashboard

[🇬🇧 English](monitoring.md) | 🇹🇷 Türkçe

## Dashboard

```kotlin
implementation("com.github.gurkanucar.taskdule:taskdule-spring-boot-dashboard:<version>")
```
```yaml
taskdule.dashboard:
  enabled: true          # varsayılan olarak kapalı
  base-path: /taskdule
  read-only: false       # true: retry, cancel, delete, pause, resume ve run now yok
```

`http://localhost:8080/taskdule` adresinde status başına sayılar, filtrelenebilir bir job listesi,
payload, sonuç, hata ve deneme geçmişiyle birlikte job detayları, recurring job'lar ve aksiyonlar
yer alır. Sayfa her 5 saniyede bir yenilenir ve yalnızca same-origin istekler yapar (CDN yok).

![Status başına sayılar ve filtrelerle job listesi](../public/images/dashboard-jobs.png)

Bir job'a tıklayınca detayları açılır: payload, sonuç, son hata ve her denemenin hangi worker'da
çalıştığı ve hatası. Butonlar status'a göre değişir (retry, cancel, delete).

![İkinci denemede başarılı olan bir job: sonucu ve deneme geçmişi](../public/images/dashboard-job-detail.png)

![Kalıcı olarak başarısız olan bir job: hatası ve Retry now butonu](../public/images/dashboard-failed-job.png)

**Recurring** sekmesinde her recurring job schedule'ı, bir sonraki ve son çalışması, policy'leri
ve run now, pause, resume aksiyonlarıyla listelenir.

![Schedule'ları ve aksiyonlarıyla recurring job'lar](../public/images/dashboard-recurring.png)

**Kendine ait bir authentication'ı yoktur.** Korumak size kalıyor, örneğin Spring Security ile:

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

Sayfa, `XSRF-TOKEN` cookie'sindeki değeri `X-XSRF-TOKEN` header'ında gönderir; yani cookie tabanlı
CSRF koruması olduğu gibi çalışır.

## JSON API

`{base-path}/api` altında yer alır; sayfa da bunu kullanır, script'lerden de çağırabilirsiniz:

| İstek | |
|---|---|
| `GET /stats` | Status başına sayılar |
| `GET /jobs?status=FAILED,RETRYING&queue=&type=&correlationId=&cursor=&limit=50` | Liste (payload'lar olmadan) |
| `GET /jobs/{id}` | Payload, sonuç ve hatasıyla tek bir job |
| `GET /jobs/{id}/attempts` | Deneme geçmişi |
| `POST /jobs/{id}/retry`, `POST /jobs/{id}/cancel`, `DELETE /jobs/{id}` | Aksiyonlar (read-only ise 403, mümkün değilse 409) |
| `GET /recurring` | Recurring tanımları |
| `POST /recurring/{name}/pause`, `/resume`, `/trigger` | Aksiyonlar |

## Loglar

Logger: `io.github.gurkanucar.taskdule`. Alarm kurmaya değecek mesajlar: `Recovered N job(s) whose worker
stopped responding`, `failed permanently`, `has no handler on this worker`, `Could not store the
outcome`.
