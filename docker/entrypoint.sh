#!/bin/sh
# Container start for the Relay image.
set -e

# Hosts like Render hand out one DATABASE_URL (postgresql://user:pass@host[:port]/db); JDBC wants
# the credentials separately (DB_USER/DB_PASSWORD or SPRING_DATASOURCE_*), so keep host and db.
if [ -n "$DATABASE_URL" ] && [ -z "$SPRING_DATASOURCE_URL" ]; then
  export SPRING_DATASOURCE_URL="jdbc:postgresql://${DATABASE_URL##*@}"
fi

# The demo image bundles the mock external world; run it beside the app (no supervisor: demo only).
if [ -f /app/mock_world_local.py ]; then
  python3 -u /app/mock_world_local.py &
fi

exec java org.springframework.boot.loader.launch.JarLauncher "$@"
