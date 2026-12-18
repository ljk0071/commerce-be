#!/bin/sh
# Starts the app. On the server the secrets arrive as a file in RAM (/run/secrets/env, written from Vault by
# up.sh), so they never sit in the container's config on disk.
set -e
if [ -r /run/secrets/env ]; then
  set -a
  . /run/secrets/env
  set +a
fi
# JAVA_OPTS is split on spaces on purpose: each option is one word.
# shellcheck disable=SC2086
exec java $JAVA_OPTS -jar /app/app.jar "$@"
