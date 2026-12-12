#!/usr/bin/env bash
# Samples the server while a load test runs: CPU and memory of each container, database connections and database size.
# Run it on the server, from the folder with docker-compose.yml:
#   perf/watch.sh perf/resources.csv &      ...run the test...      kill %1
# Then: python3 perf/watch-summary.py perf/resources.csv
set -u
out=${1:-perf/resources.csv}
every=${WATCH_SECONDS:-15}
echo "time,service,cpu_pct,mem_mb,db_active,db_connections,db_size_mb" > "$out"
while true; do
  t=$(date -u +%FT%TZ)
  db=$(docker compose exec -T db psql -U carepath -d carepath_hospital -tA -F, -c \
    "select count(*) filter (where state = 'active'), count(*), pg_database_size(current_database()) / 1048576
     from pg_stat_activity where datname = current_database()" 2>/dev/null | tr -d '\r')
  [ -n "$db" ] || db=",,"
  docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' 2>/dev/null | while IFS=, read -r name cpu mem; do
    service=$(echo "$name" | sed -E 's/^.*[-_]([a-z]+)[-_][0-9]+$/\1/')
    mb=$(echo "${mem%% /*}" | awk '{v=$1; f=1;
      if (v ~ /GiB$/) {sub(/GiB$/,"",v); f=1024} else if (v ~ /MiB$/) {sub(/MiB$/,"",v)} else if (v ~ /KiB$/) {sub(/KiB$/,"",v); f=1/1024}
      else {sub(/B$/,"",v); f=1/1048576}; printf "%.0f", v*f}')
    echo "$t,$service,${cpu%\%},$mb,$db" >> "$out"
  done
  sleep "$every"
done
