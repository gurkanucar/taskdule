# Veritabanı

[🇬🇧 English](database.md) | 🇹🇷 Türkçe

## Desteklenen veritabanları

| Veritabanı | Test edilen | Script |
|---|---|---|
| PostgreSQL | 17 | `postgresql.sql` |
| MySQL | 8.4 | `mysql.sql` |
| MariaDB | 11.4 | `mysql.sql` |
| Oracle | 23 Free | `oracle.sql` |
| H2 | 2.x (test'ler, demolar) | `h2.sql` |

Yalnızca taşınabilir SQL kullanılır (`SKIP LOCKED`, `LIMIT`, `RETURNING`, upsert veya fonksiyon
yok); schema yalnızca büyük metin ve timestamp tiplerinde farklılaşır. SQL Server henüz
desteklenmiyor.

## Tablolar

| Tablo | Satırlar |
|---|---|
| `taskdule_jobs` | Her job için bir satır |
| `taskdule_job_attempts` | Biten her deneme için bir satır; job ile birlikte silinir |
| `taskdule_recurring_jobs` | Her recurring tanım için bir satır |

```mermaid
erDiagram
    taskdule_jobs ||--o{ taskdule_job_attempts : "denemeler (job_id)"
    taskdule_recurring_jobs ||--o{ taskdule_jobs : "oluşturur (idempotency_key)"
    taskdule_jobs {
        varchar id PK
        varchar job_type
        text payload
        text result
        varchar status
        varchar queue_name
        int priority
        int attempt_count
        int max_attempts
        varchar idempotency_key UK
        timestamp available_at
        varchar lease_owner
        timestamp lease_until
        text last_error
    }
    taskdule_job_attempts {
        varchar id PK
        varchar job_id
        int attempt
        varchar worker_id
        varchar outcome
        text error
    }
    taskdule_recurring_jobs {
        varchar id PK
        varchar job_type
        varchar schedule_expression
        varchar zone_id
        timestamp next_run_at
    }
```

Prefix'i `taskdule.jdbc.table-prefix` ile değiştirebilirsiniz (harf, rakam, `_`; en fazla 12
karakter, böylece her isim Oracle'ın 30 karakter sınırına sığar).

## Tabloları kim oluşturur

**Taskdule (varsayılan).** `taskdule.jdbc.initialize-schema=true` eksik tabloları ve index'leri
açılışta oluşturur. Birden fazla instance aynı anda ayağa kalksa bile güvenlidir.

**Siz** (DBA, Flyway, Liquibase, uygulamanın DDL yetkisi yoksa):

```yaml
taskdule.jdbc.initialize-schema: false
```

Veritabanınıza ait script'i çalıştırın; script'ler `taskdule-jdbc` jar'ında
`META-INF/taskdule/schema/` altında ve repository'de
[`taskdule-jdbc/src/main/resources/META-INF/taskdule/schema/`](https://github.com/gurkanucar/taskdule/tree/master/taskdule-jdbc/src/main/resources/META-INF/taskdule/schema)
dizininde bulunur. Farklı bir prefix kullanıyorsanız içindeki `taskdule_` ifadesini değiştirin.
Flyway migration'ı olarak kullanmak için `db/migration/V1__taskdule.sql` olarak kopyalayın.
Script'i kodda da üretebilirsiniz:
`JdbcSchema.script("taskdule_", JdbcSchema.Database.POSTGRESQL)`.

`initialize-schema: false` iken Taskdule açılışta her tablo ve kolonun var olduğunu kontrol eder;
yoksa eksik olanı ve çalıştırılması gereken script'i belirterek **başlamayı reddeder**.

## Index'ler

| Index | Kullanan |
|---|---|
| `jobs (status, priority DESC, available_at, id, queue_name)` | Claim: sıradaki PENDING job'lar, backlog'u sıralamadan |
| `jobs (status, queue_name, priority DESC, available_at, id)` | Kendi limiti olan bir queue için claim |
| `jobs (status, available_at)` | Zamanı gelen SCHEDULED / RETRYING job'ları PENDING'e taşıma, status başına sayımlar |
| `jobs (status, lease_until)` | Süresi dolan lease'leri bulma |
| `jobs (status, completed_at)` | Retention |
| `jobs (idempotency_key)` unique | Idempotency, recurring çalıştırmalar |
| `jobs (correlation_id)` | Correlation id ile arama |
| `jobs (created_at)` | En yeniden eskiye listeleme (dashboard, `search`) |
| `job_attempts (job_id)` | Deneme geçmişi, job ile birlikte silme |
| `recurring_jobs (paused, next_run_at)` | Zamanı gelen recurring job'ları bulma |

## Retention

Biten job'lar bir süre sonra geçmişleriyle birlikte, 500'lük batch'ler halinde silinir:

```yaml
taskdule.retention:
  succeeded: 7d
  failed: 30d
  cancelled: 7d
  cleanup-interval: 1h       # bir status için 0 verilirse o job'lar sonsuza kadar tutulur
```

Worker instance'larında çalışır; birden fazla instance'ın aynı anda silmesi güvenlidir.
