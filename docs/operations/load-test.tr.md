# Load test

[🇬🇧 English](load-test.md) | 🇹🇷 Türkçe

`load-test/`, Docker'da gerçek bir veritabanına karşı 4 worker container'ı ve 1 driver çalıştırır;
her garantiyi, bağımsız tutulan bir çalışma loguna karşı SQL ile doğrular:

```bash
load-test/run.sh postgres 200000    # veya mysql, mariadb, oracle; sade job sayısı
```

Bu sırada recurring job'lar 1 ve 2 saniyede bir tetiklenmeye devam ederken yaptıkları:

| Aşama | Kontroller |
|---|---|
| Throughput | N adet sade job: hiçbiri kaybolmaz, hiçbiri iki kez çalışmaz, 4 worker'a dağılır |
| Karışık yük | Toparlanan retry'lar, kalıcı hatalar, denemesi tükenen job'lar, timeout'lar, 90 sn'ye kadar ileriye planlanmış job'lar (hiçbiri erken başlamaz), instance başına 2 ile sınırlı bir queue (sınır asla aşılmaz), aynı 2.500 key'li job'u oluşturmaya çalışan 40 job (tam olarak 2.500 tane oluşur) |
| İptal | Job'ların dörtte biri rastgele anlarda iptal edilir: kabul edilmiş bir iptal asla ezilmez, çalışmakta olanların sonucu atılır |
| Kaos | Bir worker `kill -9` ile öldürülür, biri düzgünce durdurulur, ikisi de yeniden başlatılır: hiçbir şey kaybolmaz, yeniden çalışma yalnızca öldürülen worker'ın job'larında olur, düzgün durdurulanda hiç olmaz |
| Recurring | Her planlanan zaman için tek job, duplicate yok |
| Sorgular | Dolu tablo üzerinde dashboard sorguları |
| Retention | Biten her şeyin silinmesi, sahipsiz geçmiş kaydı kalmaması |

Sonuçlar `load-test/results/<database>-<time>/report.txt` dosyasına yazılır.
