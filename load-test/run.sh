#!/usr/bin/env bash
# Multi-instance load and chaos test: 4 workers + 1 driver in Docker against one database.
#   load-test/run.sh [postgres|mysql|mariadb|oracle] [scale]
# The report is printed at the end and saved with all logs under load-test/results/.
set -euo pipefail
cd "$(dirname "$0")"

DB=${1:-postgres}
export LT_SCALE=${2:-200000}
export LT_DB_USER=lt LT_DB_PASSWORD=lt
case "$DB" in
  postgres) export LT_DB_URL="jdbc:postgresql://db:5432/lt" ;;
  mysql)    export LT_DB_URL="jdbc:mysql://db:3306/lt" ;;
  mariadb)  export LT_DB_URL="jdbc:mariadb://db:3306/lt" ;;
  oracle)   export LT_DB_URL="jdbc:oracle:thin:@db:1521/FREEPDB1" LT_POOL=${LT_POOL:-12} ;;
  *) echo "unknown database: $DB" >&2; exit 2 ;;
esac

RESULTS="results/$DB-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RESULTS"
COMPOSE=(docker compose -p taskdule-lt -f docker/compose.yml -f "docker/db-$DB.yml")

../gradlew -q -p .. :load-test:bootJar
cp build/libs/load-test.jar docker/
docker build -q -t taskdule-load-test docker >/dev/null

"${COMPOSE[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
trap '"${COMPOSE[@]}" logs --no-color > "$RESULTS/all.log" 2>&1 || true; "${COMPOSE[@]}" down -v >/dev/null 2>&1 || true' EXIT

echo "Starting $DB, 4 workers and the driver (scale $LT_SCALE)..."
"${COMPOSE[@]}" up -d --wait db
"${COMPOSE[@]}" up -d worker-1 worker-2 worker-3 worker-4
"${COMPOSE[@]}" up -d driver

# Chaos: when the driver says so, SIGKILL one worker and SIGTERM another, then restart both.
(
  set +o pipefail # grep -q closes the pipe early on purpose
  until docker logs lt-driver 2>&1 | grep -q LT_CHAOS_READY; do
    [ "$(docker inspect -f '{{.State.Running}}' lt-driver 2>/dev/null)" = true ] || exit 0
    sleep 1
  done
  echo ">>> chaos: kill -9 lt-worker-3, graceful stop lt-worker-2"
  docker kill lt-worker-3 >/dev/null
  docker stop -t 40 lt-worker-2 >/dev/null
  sleep 15
  echo ">>> chaos: restarting lt-worker-2 and lt-worker-3"
  docker start lt-worker-2 lt-worker-3 >/dev/null
) &

docker logs -f lt-driver 2>&1 | tee "$RESULTS/driver.log" | grep --line-buffered -E "open |LT_RESULT|created|ERROR|Exception" || true
CODE=$(docker wait lt-driver)
sed -n '/===== TASKDULE LOAD TEST REPORT/,$p' "$RESULTS/driver.log" > "$RESULTS/report.txt"

# Every warning and error in any container's log that no planned scenario explains
# (allowlist in scan-logs.sh), so a new kind of error is not missed.
"${COMPOSE[@]}" logs --no-color > "$RESULTS/all.log" 2>&1 || true
SCAN=0
{ echo; "$(dirname "$0")/scan-logs.sh" "$RESULTS/all.log"; } > "$RESULTS/scan.txt" || SCAN=$?
cat "$RESULTS/scan.txt" >> "$RESULTS/report.txt"
if [ "$SCAN" != 0 ]; then
  echo "FAIL  logs contain unexpected warnings or errors" >> "$RESULTS/report.txt"
  [ "$CODE" = 0 ] && CODE=1
fi
echo; cat "$RESULTS/report.txt"
echo "Logs: load-test/$RESULTS (driver exit code $CODE)"
exit "$CODE"
