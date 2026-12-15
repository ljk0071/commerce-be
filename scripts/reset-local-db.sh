#!/usr/bin/env bash
# 로컬 DB와 세션을 비운다. 다음에 백엔드를 띄우면 Flyway가 스키마와 시드(db/seed)를 처음부터 다시 만든다.
# 이 프로젝트의 compose 컨테이너(commerce-be-postgres-1, commerce-be-redis-1)만 건드린다. 백엔드를 끈 뒤 실행한다.
#
#   scripts/reset-local-db.sh && ./gradlew bootRun
set -euo pipefail
cd "$(dirname "$0")/.."

docker compose up -d --wait postgres redis
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U myuser -d mydatabase \
  -c 'drop schema public cascade' -c 'create schema public'
docker compose exec -T redis redis-cli --raw eval \
  "local keys = redis.call('keys', ARGV[1]) for _, k in ipairs(keys) do redis.call('del', k) end return #keys" 0 'commerce:session:*' \
  | sed 's/^/지운 세션 키: /'
echo "로컬 DB를 비웠습니다. ./gradlew bootRun으로 띄우면 스키마와 시드를 다시 만듭니다."
