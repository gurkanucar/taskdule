# Konfigürasyon referansı

[🇬🇧 English](configuration.md) | 🇹🇷 Türkçe

Tüm ayarlar ve varsayılan değerleri:

```yaml
taskdule:
  enabled: true                       # false: hiçbir Taskdule bean'i oluşturulmaz
  jdbc:
    table-prefix: taskdule_           # en fazla 12 karakter
    initialize-schema: true           # false: sadece doğrulama yapılır (bkz. 11.3)
  jobs:                               # bu değerleri kendisi belirtmeyen job'lar için varsayılanlar
    default-queue: default
    max-attempts: 5                   # ilk çalışma dahil
    timeout:                          # örn. 10m; boş = limit yok
  worker:
    enabled: true                     # false: sadece job oluşturulur
    worker-id:                        # boş: host:pid:random
    queues: []                        # boş: tüm queue'lar
    concurrency: 8
    queue-concurrency: {}             # örn. { reports: 2 }
    poll-interval: 2s                 # boştayken; backlog varsa boşalan slot'lar hemen doldurulur
    shutdown-timeout: 30s
  lease:
    duration: 60s
    heartbeat-interval: 15s
    recovery-interval: 30s
  retry:
    initial-delay: 30s
    max-delay: 1h
    multiplier: 2.0
    jitter: true
  recurring:
    enabled: true                     # recurring tanımlarını bu (worker) instance'ta işle
    poll-interval: 5s
  retention:
    succeeded: 7d                     # 0 sonsuza kadar saklar
    failed: 30d
    cancelled: 7d
    cleanup-interval: 1h
  dashboard:                          # taskdule-spring-boot-dashboard
    enabled: false
    base-path: /taskdule
    read-only: false
```

Süreler `500ms`, `30s`, `5m`, `2h`, `7d` ya da ISO-8601 formatında yazılabilir.

Sık kullanılan kombinasyonlar:

```yaml
# API instance'ı: job oluşturur, hiçbirini çalıştırmaz, dashboard'u gösterir
taskdule:
  worker.enabled: false
  dashboard.enabled: true

# Sadece yavaş ve ağır job'lar için worker instance'ı
taskdule.worker:
  queues: [reports, exports]
  concurrency: 4
  shutdown-timeout: 5m

# Schema Flyway ile yönetiliyor, audit için her şey saklanıyor
taskdule:
  jdbc.initialize-schema: false
  retention: { succeeded: 0, failed: 0, cancelled: 0 }

# Development'ta hızlı geri bildirim
taskdule:
  worker.poll-interval: 200ms
  retry: { initial-delay: 1s, max-delay: 10s }
```
