# Birden fazla instance çalıştırma

[🇬🇧 English](multiple-instances.md) | 🇹🇷 Türkçe

İstediğiniz sayıda instance tek bir veritabanını paylaşabilir; başka hiçbir şeye gerek yok (broker
yok, leader election yok).

```mermaid
sequenceDiagram
    participant A as Instance A
    participant DB as Database
    participant B as Instance B
    A->>DB: job 42'yi claim et (RUNNING, lease t+60s'ye kadar)
    loop her heartbeat-interval'da
        A->>DB: lease'i yenile
    end
    Note over A: çökme (kill -9, OOM, elektrik kesintisi)
    Note over DB: lease süresi dolar
    B->>DB: süresi dolan lease'leri kurtar
    DB-->>B: job 42 tekrar RETRYING,<br/>LEASE_EXPIRED denemesi kaydedildi
    B->>DB: job 42'yi tekrar claim et
    B->>DB: SUCCEEDED
```

## Bir instance şu durumdayken ne olur...

| Olay | Sonuç |
|---|---|
| normal şekilde kapanırsa (SIGTERM) | Yeni job almayı bırakır, çalışanlar için `worker.shutdown-timeout` kadar bekler, sonra kalanları interrupt eder; bunlar lease süreleri dolduktan sonra kurtarılır. |
| çöker / öldürülürse (SIGKILL, OOM, elektrik kesintisi) | Çalışan job'ları `lease.duration` geçene kadar lease'lerini korur, sonra başka bir instance onları yeniden çalıştırır (geçmişte `LEASE_EXPIRED`). |
| bir süre veritabanına erişemezse | Polling başarısız olur ve tekrar denenir; yenilenemeyen lease'lerin süresi dolar ve job'lar başka yerde yeniden çalıştırılır. |
| farklı bir sürüm çalıştırıyorsa (rolling deployment) | Tanımadığı tipteki job'lar diğer instance'lar için ertelenir; yeni job type'ları, producer'lar kullanmaya başlamadan önce worker'lara deploy edilmelidir. |

## Lease'ler

```yaml
taskdule.lease:
  duration: 60s             # heartbeat olmadan bir job'ın ne kadar rezerve kalacağı
  heartbeat-interval: 15s   # yenileme; duration bunun en az 2 katı olmalı
  recovery-interval: 30s    # süresi dolan lease'lerin ne sıklıkla aranacağı
```

Daha kısa bir `duration`, ölen bir instance'ın job'larını daha çabuk yeniden çalıştırır; ama bu
durumda uzun bir GC duraklaması ya da yavaş bir veritabanı sağlıklı bir instance'ın job'ını
kaybetmesine yol açabilir (job interrupt edilir ve sonucu yok sayılır). Varsayılanlar çoğu
uygulama için uygundur.

## Boyutlandırma

Her instance'ta worker; polling, heartbeat ve sonuçları kaydetmek için veritabanı bağlantısı
kullanır, job'larınız da kendi bağlantılarını kullanır. Güvenli bir pool boyutu
`concurrency + 4` artı job'larınızın ihtiyacı kadardır. Throughput'u çoğunlukla veritabanı
sınırlar: her job yaklaşık beş kısa statement demektir (claim, sonuç, deneme geçmişi ve sizin
kendi işiniz). Rakamlar için [Load test](load-test.tr.md) sayfasına bakın.
