# Queue'lar, öncelik ve concurrency

[🇬🇧 English](queues-and-concurrency.md) | 🇹🇷 Türkçe

Her job bir **queue**'dadır (belirtilmezse `default`). Queue'lar farklı türdeki işleri birbirinden
ayırmanızı sağlar:

```yaml
taskdule:
  worker:
    concurrency: 16                 # bu instance'ta aynı anda çalışan job sayısı
    queues: []                      # boş: tüm queue'lar; ya da sadece onlar için [mail, reports]
    queue-concurrency:              # concurrency içinde daha düşük limitler
      reports: 2                    # yavaş raporlar 16 slot'un hiçbir zaman 2'sinden fazlasını almaz
      integrations: 4
```

- `queue-concurrency` **instance başınadır**: `reports: 2` ayarlı 3 instance aynı anda 6 rapora
  kadar çalıştırır. Listede olmayan queue'lar kalan slot'ları paylaşır.
- `priority`, bir worker'ın alabileceği job'lar arasındaki sırayı belirler: önce yüksek olan,
  sonra en eski.
- Job'lar virtual thread'lerde çalışır, bu yüzden blocking I/O ucuzdur; `concurrency` bir
  instance'ın ne kadar iş alacağını ve kaç veritabanı bağlantısına ihtiyaç duyabileceğini sınırlar
  (bkz. [Boyutlandırma](../operations/multiple-instances.tr.md#boyutlandırma)).

## Deployment şekilleri

```mermaid
flowchart LR
    subgraph api["API instance'ları<br/>worker.enabled=false"]
        a1["api-1"]
        a2["api-2"]
    end
    subgraph general["Worker instance'ları<br/>queues: [default, mail]"]
        g1["worker-1"]
        g2["worker-2"]
    end
    subgraph heavy["Rapor instance'ları<br/>queues: [reports]"]
        r1["reports-1"]
    end
    db[("Veritabanı")]
    a1 & a2 -->|job oluşturur| db
    db -->|default, mail| g1 & g2
    db -->|reports| r1
```

| Şekil | Ayarlar |
|---|---|
| Her instance her şeyi çalıştırır (varsayılan) | hiçbir şey |
| API instance'ları sadece job oluşturur, worker instance'ları çalıştırır | API: `taskdule.worker.enabled=false`; worker: varsayılan |
| Bir queue'ya özel instance'lar | rapor instance'ları: `worker.queues: [reports]`; diğerleri: `worker.queues: [default, mail]` |

Worker'ı kapalı bir instance yine de job oluşturur ve yönetir, dashboard'u sunar ve recurring
tanımları kaydeder; sadece hiçbir şey çalıştırmaz.
