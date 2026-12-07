# Job'ları okuma ve yönetme

[🇬🇧 English](managing-jobs.md) | 🇹🇷 Türkçe

```java
Optional<JobInfo> job = jobs.get(id);              // status, denemeler, hata, zamanlar, payload...
Optional<ReportFile> r = jobs.getResult(id, ReportFile.class);   // yalnızca SUCCEEDED olduğunda
List<JobAttempt> history = jobs.getAttempts(id);   // biten her deneme için bir kayıt

JobPage page = jobs.search(new JobFilter(Set.of(JobStatus.FAILED), "mail", null, null), null, 50);
JobPage next = jobs.search(filter, page.nextCursor(), 50);   // en yeniler önce, cursor ile sayfalama
Map<JobStatus, Long> counts = jobs.countByStatus();

jobs.retry(id);    // FAILED veya CANCELLED: deneme sayacı sıfırlanarak hemen tekrar çalıştırılır
jobs.cancel(id);   // bekleyen ya da çalışan
jobs.delete(id);   // RUNNING dışında her şey; deneme geçmişini de siler
```

`JobFilter(statuses, queue, jobType, correlationId)`; `null` ya da boş değer "hepsi" anlamına gelir.
`JobFilter.all()`, `JobFilter.withStatus(...)`.

Deneme sonuçları: `SUCCEEDED`, `RETRY_SCHEDULED`, `DEFERRED`, `FAILED`, `LEASE_EXPIRED` (instance
ölmüş; job'ı kurtaran instance tarafından kaydedilir), `ABANDONED` (job iptal edildikten ya da
başka bir instance devraldıktan sonra bitmiş; sonuç yok sayılır).

**Web kodunda job id'leri.** `JobId` kendi kendine dönüştürülür:

```java
@GetMapping("/jobs/{id}")
ResponseEntity<JobInfo> job(@PathVariable JobId id) {     // geçersiz id → 400
    return ResponseEntity.of(jobs.get(id));
}
// JSON: "jobId": "1f318d25-..." (düz string), her iki yönde de
```

Diğer yerlerde `JobId.parse(text)` kullanın. Job id alan method'lar hiçbir zaman `String` kabul
etmez; böylece job type, key ya da recurring job adı yanlışlıkla verilemez.
