#!/bin/sh
# Run the app against the optional Compose DB; .env belongs to local Compose only.
set -eu
cd "$(dirname "$0")/.."
set -a
. ./.env
set +a
export QCS_DB_URL='jdbc:mysql://127.0.0.1:3307/qcs_oncall?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true&sslMode=DISABLED&allowPublicKeyRetrieval=true'
export QCS_DB_USERNAME=qcs_app
exec ./gradlew bootRun
