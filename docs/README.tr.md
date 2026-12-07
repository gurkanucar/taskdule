---
layout: home
hero:
  name: Taskdule
  text: Zaten kullandığınız veritabanı üzerinde kalıcı arka plan job'ları
  tagline: Java ve Spring Boot için retry, zamanlama, tekrarlayan job'lar ve dashboard. İstediğiniz kadar instance, message broker yok. PostgreSQL, MySQL, MariaDB, Oracle ve H2.
  actions:
    - theme: brand
      text: Başlarken
      link: /tr/getting-started/
    - theme: alt
      text: Kullanım senaryoları
      link: /tr/use-cases/
    - theme: alt
      text: Rehber
      link: /tr/guide/
    - theme: alt
      text: SSS
      link: /tr/faq/
    - theme: alt
      text: GitHub
      link: https://github.com/gurkanucar/taskdule
features:
  - title: Her şeye dayanıklı job'lar
    details: Her job veritabanınızda bir satırdır. Restart, crash ya da deployment sırasında hiçbir şey kaybolmaz; instance'ı ölen bir job'ı başka bir instance devralır.
    link: /tr/operations/multiple-instances
  - title: Çok sayıda instance, tek veritabanı
    details: Her instance'taki worker'lar job'ları atomik olarak claim eder. Leader election yok, broker yok. 4 instance ve 200.000 job ile test edildi.
    link: /tr/operations/load-test
  - title: Exponential backoff ile retry
    details: Jitter'lı otomatik retry, kalıcı hatalar, erteleme ve her denemenin hatasıyla birlikte tutulduğu bir geçmiş.
    link: /tr/guide/failures-and-retries
  - title: Zamanlanmış ve tekrarlayan job'lar
    details: Daha sonra ya da bir cron veya interval takvimine göre çalıştırın; her planlanan zaman için tüm instance'lar genelinde tam olarak bir kez.
    link: /tr/guide/recurring-jobs
  - title: Type-safe API
    details: Job'ları compiler'ın kontrol ettiği method reference'larla oluşturun. Job'lar Spring transaction'larınıza dahil olur.
    link: /tr/guide/creating-jobs
  - title: Dashboard ve retention
    details: Aksiyonlar içeren opsiyonel web dashboard'u, sorgu API'si ve biten job'ların otomatik temizliği.
    link: /tr/operations/monitoring
---

<div class="home-showcase">

## Her job'ı görün

Hazır gelen dashboard'da bekleyen, çalışan, başarısız olan ve biten job'lar, her denemesi ve
hatasıyla birlikte görünür. Retry, cancel, pause ve run now tek tıkla.

![Hatası ve deneme geçmişiyle başarısız bir job](/images/dashboard-failed-job.png)

</div>
