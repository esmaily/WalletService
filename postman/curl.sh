#!/usr/bin/env bash
# One command per exposed application endpoint. No command runs implicitly.
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080/wallet}"
BASE_URL="${BASE_URL%/}"
action="${1:-help}"

usage() {
  cat <<'EOF'
Usage: bash postman/curl.sh <create|credit|debit|balance|transactions|openapi|swagger>

Defaults:
  BASE_URL=http://localhost:8080/wallet  (includes servlet context)
  ACCOUNT_TYPE=CHECKING                 (other valid value: SAVING)
  AMOUNT=100

Required variables:
  credit:       ACCOUNT_NUMBER=<UUID returned by create>
  debit:        ACCOUNT_ID=<actual numeric database account id>
  balance:      CUSTOMER_ID=<actual numeric database customer id>
  transactions: CUSTOMER_ID=<actual numeric database customer id>

Optional create data: NATIONAL_CODE, FIRST_NAME, LAST_NAME, MOBILE, ACCOUNT_TYPE
Optional credit/debit id: REQUEST_ID (a fresh UUID is generated when omitted)

Requirements: bash, curl with --fail-with-body support, python3
HTTP failures print their body and return a nonzero exit status.
EOF
}

json_body() {
  python3 - "$1" <<'PY'
import json
import math
import os
import sys
import uuid

action = sys.argv[1]
if action == "create":
    body = {
        "nationalCode": os.environ.get("NATIONAL_CODE", "0012345678"),
        "firstName": os.environ.get("FIRST_NAME", "Test"),
        "lastName": os.environ.get("LAST_NAME", "Wallet"),
        "mobile": os.environ.get("MOBILE", "09120000000"),
        "type": os.environ.get("ACCOUNT_TYPE", "CHECKING"),
    }
else:
    try:
        amount = float(os.environ.get("AMOUNT", "100"))
    except ValueError:
        sys.exit("AMOUNT must be a JSON number")
    if not math.isfinite(amount):
        sys.exit("AMOUNT must be finite")
    body = {"amount": amount, "requestId": os.environ.get("REQUEST_ID") or str(uuid.uuid4())}
    if action == "credit":
        body["accountNumber"] = os.environ["ACCOUNT_NUMBER"]
    else:
        account_id = os.environ["ACCOUNT_ID"]
        if not account_id.isascii() or not account_id.isdigit() or int(account_id) <= 0:
            sys.exit("ACCOUNT_ID must be an actual positive numeric database account id")
        body["accountNumber"] = int(account_id)
print(json.dumps(body, ensure_ascii=False, allow_nan=False))
PY
}

post_json() {
  json_body "$1" | curl --silent --show-error --fail-with-body --include \
    --request POST "${BASE_URL}/wallet/$1" \
    --header 'Content-Type: application/json' --data-binary @-
}

case "$action" in
  create)
    post_json create
    ;;
  credit)
    : "${ACCOUNT_NUMBER:?Set ACCOUNT_NUMBER to a real account UUID returned by create}"
    export ACCOUNT_NUMBER
    post_json credit
    ;;
  debit)
    : "${ACCOUNT_ID:?Set ACCOUNT_ID to the real numeric database account id; do not use the UUID}"
    export ACCOUNT_ID
    post_json debit
    ;;
  balance|transactions)
    : "${CUSTOMER_ID:?Set CUSTOMER_ID to the real numeric database customer id}"
    if [[ ! "$CUSTOMER_ID" =~ ^[0-9]+$ ]]; then
      echo 'CUSTOMER_ID must contain only ASCII digits' >&2
      exit 2
    fi
    curl --silent --show-error --fail-with-body --include \
      --request POST "${BASE_URL}/wallet/${action}?customerId=${CUSTOMER_ID}"
    ;;
  openapi)
    curl --silent --show-error --fail-with-body --include "${BASE_URL}/v3/api-docs"
    ;;
  swagger)
    curl --silent --show-error --fail-with-body --include "${BASE_URL}/swagger-ui/index.html"
    ;;
  help|-h|--help)
    usage
    ;;
  *)
    usage >&2
    exit 2
    ;;
esac
