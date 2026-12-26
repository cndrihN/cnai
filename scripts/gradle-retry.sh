#!/usr/bin/env bash
set -euo pipefail

if [[ "$#" -eq 0 ]]; then
  echo "Usage: bash scripts/gradle-retry.sh <gradle-command> [arguments...]" >&2
  exit 2
fi

MAX_ATTEMPTS="${CNAI_GRADLE_RETRY_ATTEMPTS:-4}"
BASE_DELAY_SECONDS="${CNAI_GRADLE_RETRY_BASE_DELAY_SECONDS:-15}"
if ! [[ "$MAX_ATTEMPTS" =~ ^[1-9][0-9]*$ && "$BASE_DELAY_SECONDS" =~ ^[0-9]+$ ]]; then
  echo "Invalid CNAI Gradle retry configuration." >&2
  exit 2
fi

LOG_DIR="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
mkdir -p "$LOG_DIR"
LOG_FILE="$LOG_DIR/cnai-gradle-retry-$$.log"
LAST_STATUS=1

for attempt in $(seq 1 "$MAX_ATTEMPTS"); do
  : > "$LOG_FILE"
  echo "Gradle attempt $attempt/$MAX_ATTEMPTS: $*"

  set +e
  "$@" 2>&1 | tee "$LOG_FILE"
  PIPE_STATUS=("${PIPESTATUS[@]}")
  set -e
  LAST_STATUS="${PIPE_STATUS[0]:-1}"

  if [[ "$LAST_STATUS" -eq 0 ]]; then
    rm -f "$LOG_FILE"
    exit 0
  fi

  # Retry only transient repository/network failures. Test, compiler and lint
  # failures keep their original exit code and are never masked by this wrapper.
  if ! grep -Eiq \
    'Too Many Requests|Received status code (429|5[0-9][0-9])|HTTP (429|5[0-9][0-9])|status code (429|5[0-9][0-9])|Connection reset by peer|Connection timed out|Read timed out|SocketTimeoutException|UnknownHostException|Temporary failure in name resolution|No route to host' \
    "$LOG_FILE"; then
    echo "Gradle failed for a non-transient reason; not retrying (exit=$LAST_STATUS)." >&2
    exit "$LAST_STATUS"
  fi

  if [[ "$attempt" -ge "$MAX_ATTEMPTS" ]]; then
    echo "Gradle still failed after $MAX_ATTEMPTS transient-network attempts." >&2
    exit "$LAST_STATUS"
  fi

  delay=$((BASE_DELAY_SECONDS * attempt))
  echo "::warning::Gradle dependency download hit a transient repository/network error; retrying in ${delay}s (attempt $attempt/$MAX_ATTEMPTS)."
  sleep "$delay"
done

exit "$LAST_STATUS"
