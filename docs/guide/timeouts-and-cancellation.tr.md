# Timeout ve iptal

[🇬🇧 English](timeouts-and-cancellation.md) | 🇹🇷 Türkçe

```yaml
taskdule.jobs.timeout: 10m        # tüm job'lar için varsayılan; tanımsız = limit yok
```
`@Job(timeout = "2m")` ve `JobRequest.timeout(...)` bu değeri ezer.

- Timeout olduğunda job'ın thread'i **interrupt** edilir ve o deneme başarısız sayılır; deneme
  hakkı kaldıysa job retry edilir.
- Çalışan bir job için `jobs.cancel(id)` çağrıldığında job hemen `CANCELLED` olarak işaretlenir;
  worker bunu bir sonraki heartbeat'te fark edip job'ı interrupt eder. Job'ın bundan sonra
  bildirdiği sonuç yok sayılır (`ABANDONED`).
- Interrupt kooperatif çalışır: `Thread.sleep`, blocking I/O ve çoğu JDBC driver'ı durur; ama
  meşgul bir döngü `context.isCancellationRequested()` veya `Thread.interrupted()` kontrolü yapmalıdır.
- Interrupt'ı görmezden gelen bir job'ın lease'i artık yenilenmez; lease süresi dolunca job başka
  bir denemeye bırakılır. Hiçbir job yerini sonsuza kadar tutamaz.
