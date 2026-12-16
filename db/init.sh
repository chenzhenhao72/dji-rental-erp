#!/bin/bash
set -euo pipefail
[[ "$INITIAL_PASSWORD" =~ ^[a-f0-9]{64}$ ]] || exit 1
{ printf "SET @initial_password = '%s';\n" "$INITIAL_PASSWORD"; cat /schema.sql; } |
  MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --default-character-set=utf8mb4 rental
