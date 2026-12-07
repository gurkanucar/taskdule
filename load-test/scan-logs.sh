#!/usr/bin/env bash
# Lists every warning, error and exception in a load test's logs that no planned scenario
# explains. Exit code 1 when there is any.
#
#   load-test/scan-logs.sh load-test/results/<run>/all.log
#
# Allowlist, not blocklist: a new kind of error is reported even if nobody thought of it.
set -uo pipefail
LOG=${1:?usage: scan-logs.sh <all.log>}

# Lines the scenarios cause on purpose (see LoadJobs and Driver).
EXPECTED=(
  'planned permanent failure'                       # scenario "permanent"
  'planned failure [0-9]+'                          # scenarios "recover" and "exhaust"
  'Maximum attempts \([0-9]+\) reached'             # scenario "exhaust"
  'exceeded its timeout'                            # scenario "timeout-fail"
  'JobTimeoutException'
  'Caused by: java.lang.InterruptedException'       # interrupted sleep of timed-out jobs
  'was cancelled or taken over; interrupting it'    # scenario "cancel"
  'finished but was cancelled or taken over'        # scenario "cancel"
  'failed after it was cancelled or taken over'     # scenario "cancel": job threw on interrupt
  'Recovered [0-9]+ job\(s\) whose worker stopped responding'   # chaos: killed worker
  'duplicate key value violates unique constraint "taskdule_jobs_idem_uk"'  # idempotency races
  'Duplicate entry .* for key .*idem_uk'
  'ORA-00001: unique constraint .*IDEM_UK'
  'relation "lt_exec" already exists'               # workers creating the test table at once
  'relation "taskdule_[a-z_]+" does not exist'      # schema check before the first startup
  'relation "taskdule_[a-z_]+" already exists'      # instances creating the schema at once
  'Table .*lt_exec.* already exists'
  'pg_type_typname_nsp_index'                       # PostgreSQL's form of the same CREATE TABLE race
  'Key \(typname, typnamespace\)'
  'duplicate key value violates unique constraint "taskdule_rec_pk"'  # recurring job registered by
  'Duplicate entry .* for key .*(PRIMARY|rec_pk)'   #   two instances at once; caught by isDuplicate
  'ORA-00001: unique constraint .*REC_PK'
  'ORA-00955'                                       # Oracle: name already used (same races)
  'ExitOnOutOfMemoryError'                          # the JVM flag printed at startup
)

pattern=$(IFS='|'; echo "${EXPECTED[*]}")

# Problem lines: log levels WARN/ERROR/FATAL, Java exceptions, database errors.
problems=$(sed -E 's/^([a-z0-9_-]+) +\| /\1 | /' "$LOG" \
  | grep -E '(^| )(WARN|ERROR|FATAL|PANIC) |Exception|^[^|]+\| Caused by|ERROR: |FATAL: |deadlock|ORA-[0-9]+' \
  | grep -vE '^\S+ +\|\s+at ' \
  | grep -vE '^lt-driver +\| ((PASS|FAIL|WARN|INFO) |.*LT_RESULT )' \
  | grep -vE "$pattern")

if [ -z "$problems" ]; then
  echo "Log scan: no unexpected warnings or errors"
  exit 0
fi

echo "Log scan: unexpected warnings or errors (grouped, ids and numbers masked):"
echo "$problems" \
  | sed -E 's/[0-9]{4}-[0-9]{2}-[0-9]{2}[T ][0-9:.]+(Z|[+-][0-9:]+| UTC)?//; s/\[[^]]*\]//g;
            s/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/<id>/g; s/[0-9]+/N/g;
            s/ +/ /g' \
  | cut -c1-220 | sort | uniq -c | sort -rn | head -40
exit 1
