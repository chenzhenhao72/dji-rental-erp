#!/bin/sh
set -euC
umask 077
while IFS='=' read -r key value; do
    printf '%s=%s\n' "$key" "$(openssl rand -hex 32)"
done < .env.example > .env
test -e integrations.env || touch integrations.env
