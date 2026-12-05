#!/usr/bin/env bash
# Smoke test against a running app (make serve). Exits non-zero on the first unexpected status.
set -euo pipefail
BASE=${BASE_URL:-http://localhost:8080}
BOND='{"bondId":"SMOKE-1","type":"FIXED","couponRate":0.0725,"frequency":2,"issueDate":"2024-01-15","maturityDate":"2034-01-15","dayCount":"THIRTY_360_US","businessDayConvention":"MODIFIED_FOLLOWING","calendar":"NSE"}'

expect() { # expect <status> <method> <path> [body]
  local want=$1 method=$2 path=$3 body=${4:-}
  local out code
  out=$(mktemp)
  if [ -n "$body" ]; then
    code=$(curl -s -o "$out" -w '%{http_code}' -X "$method" -H 'Content-Type: application/json' -d "$body" "$BASE$path")
  else
    code=$(curl -s -o "$out" -w '%{http_code}' -X "$method" "$BASE$path")
  fi
  if [ "$code" != "$want" ]; then echo "FAIL $method $path: $code (want $want)"; cat "$out"; exit 1; fi
  echo "ok   $method $path -> $code"
  LAST=$(cat "$out"); rm -f "$out"
}

expect 200 GET /actuator/health
expect 200 GET /v1/dashboard/scenarios?asOf=2026-12-05
expect 200 POST /v1/bonds/cashflows "{\"terms\":$BOND}"
expect 200 POST /v1/bonds/price "{\"terms\":$BOND,\"settlementDate\":\"2026-12-07\",\"yield\":0.071}"
ID=$(printf '%s' "$LAST" | sed -n 's/.*"valuationId":"\([^"]*\)".*/\1/p')
expect 200 POST /v1/bonds/yield "{\"terms\":$BOND,\"settlementDate\":\"2026-12-07\",\"cleanPrice\":100.5}"
expect 200 POST /v1/bonds/risk "{\"terms\":$BOND,\"settlementDate\":\"2026-12-07\",\"yield\":0.071}"
expect 200 GET "/v1/valuations/$ID"
expect 200 POST "/v1/valuations/$ID/replay"
expect 422 POST /v1/bonds/price "{\"terms\":${BOND/\"frequency\":2/\"frequency\":3},\"settlementDate\":\"2026-12-07\",\"yield\":0.07}"
expect 400 POST /v1/bonds/price "{\"terms\":$BOND}"
expect 404 GET "/v1/valuations/00000000-0000-0000-0000-000000000000"
echo "SMOKE PASS"
