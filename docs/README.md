---
layout: home
hero:
  name: Taskdule
  text: Durable background jobs on the database you already have
  tagline: Retries, scheduling, recurring jobs and a dashboard for Java and Spring Boot. Any number of instances, no message broker. PostgreSQL, MySQL, MariaDB, Oracle and H2.
  actions:
    - theme: brand
      text: Get started
      link: /getting-started/
    - theme: alt
      text: Use cases
      link: /use-cases/
    - theme: alt
      text: Guide
      link: /guide/
    - theme: alt
      text: FAQ
      link: /faq/
    - theme: alt
      text: GitHub
      link: https://github.com/gurkanucar/taskdule
features:
  - title: Jobs that survive anything
    details: Every job is a row in your database. Restarts, crashes and deployments lose nothing; a job whose instance died is picked up by another one.
    link: /operations/multiple-instances
  - title: Many instances, one database
    details: Workers on every instance claim jobs atomically. No leader election, no broker. Tested with 4 instances and 200,000 jobs.
    link: /operations/load-test
  - title: Retries with exponential backoff
    details: Automatic retries with jitter, permanent failures, deferrals, and a history of every attempt with its error.
    link: /guide/failures-and-retries
  - title: Scheduled and recurring jobs
    details: Run later, or on a cron or interval schedule, exactly once per scheduled time across all instances.
    link: /guide/recurring-jobs
  - title: Type-safe API
    details: Create jobs from method references checked by the compiler. Jobs join your Spring transactions.
    link: /guide/creating-jobs
  - title: Dashboard and retention
    details: Optional web dashboard with actions, query API, and automatic cleanup of finished jobs.
    link: /operations/monitoring
---

<div class="home-showcase">

## See every job

A built-in dashboard shows what is waiting, running, failed or done, with every attempt and its
error. Retry, cancel, pause and run now with one click.

![A failed job with its error and attempt history](/images/dashboard-failed-job.png)

</div>
