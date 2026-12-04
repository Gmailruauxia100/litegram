#!/usr/bin/env bash
# Записывает TELEGRAM_APP_ID / TELEGRAM_APP_HASH в local.properties,
# не трогая остальные строки (пароли keystore и т.д.).
set -euo pipefail

cd "$(dirname "$0")/.."
f=local.properties

if [ ! -f "$f" ]; then
  echo "Нет файла $f" >&2
  exit 1
fi

printf 'api_id (только цифры): '
read -r ID
printf 'api_hash (ввод скрыт): '
read -rs HASH
printf '\n'

if ! printf '%s' "$ID" | grep -qE '^[0-9]+$'; then
  echo "api_id должен быть числом" >&2
  exit 1
fi
if [ -z "$HASH" ]; then
  echo "api_hash пустой" >&2
  exit 1
fi

awk -v id="$ID" -v hash="$HASH" '
  BEGIN { seen_id = 0; seen_hash = 0 }
  /^TELEGRAM_APP_ID=/   { print "TELEGRAM_APP_ID=" id;   seen_id = 1; next }
  /^TELEGRAM_APP_HASH=/ { print "TELEGRAM_APP_HASH=" hash; seen_hash = 1; next }
  { print }
  END {
    if (!seen_id)   print "TELEGRAM_APP_ID=" id
    if (!seen_hash) print "TELEGRAM_APP_HASH=" hash
  }
' "$f" > "$f.tmp"

mv "$f.tmp" "$f"
chmod 600 "$f"

echo "Готово. Содержимое (значения скрыты):"
sed 's/=.*/=<set>/' "$f"
