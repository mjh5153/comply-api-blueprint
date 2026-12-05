#!/bin/sh
# implements: RGW-WEB-03
# Runs before the image's envsubst step. The three settings are substituted into the CSP header and /config.json, so
# each must match its pattern exactly (one line, no quotes or spaces) or the container refuses to start. Values are
# never printed.
set -eu

fail() {
    echo "comply-web: $1 is missing or malformed" >&2
    exit 1
}

check() {
    name=$1
    value=$2
    pattern=$3
    [ -n "$value" ] || fail "$name"
    [ "$(printf '%s' "$value" | wc -l)" -eq 0 ] || fail "$name"
    printf '%s' "$value" | grep -Eq "$pattern" || fail "$name"
}

check COMPLY_API_ORIGIN "${COMPLY_API_ORIGIN:-}" '^(https://[a-z0-9.-]+|http://localhost)(:[0-9]{1,5})?$'
check COMPLY_FIREBASE_API_KEY "${COMPLY_FIREBASE_API_KEY:-}" '^[A-Za-z0-9_-]{1,128}$'
check COMPLY_OPERATOR_TENANT_ID "${COMPLY_OPERATOR_TENANT_ID:-}" '^[A-Za-z0-9_-]{1,128}$'
