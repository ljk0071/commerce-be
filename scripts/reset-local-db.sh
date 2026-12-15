#!/usr/bin/env bash
# 로컬 DB와 세션을 비운다. 다음에 백엔드를 띄우면 Flyway가 스키마와 시드(db/seed)를 처음부터 다시 만든다.
# 이 프로젝트의 compose 컨테이너({프로젝트 이름}-postgres-1, {프로젝트 이름}-redis-1)만 건드린다. 백엔드를 끈 뒤 실행한다.
#
#   scripts/reset-local-db.sh && ./gradlew bootRun
#
# compose 프로젝트 이름은 COMPOSE_PROJECT_NAME이 없으면 폴더 이름(commerce-be)이다. git worktree도 폴더 이름이 같아서
# 기본 폴더의 컨테이너를 같이 쓰게 된다. worktree에서는 이름을 따로 주고, bootRun에도 같은 이름을 준다.
#
#   export COMPOSE_PROJECT_NAME=commerce-be-<작업 이름>
#   scripts/reset-local-db.sh && ./gradlew bootRun
set -euo pipefail
cd "$(dirname "$0")/.."

project=$(docker compose config | sed -n 's/^name: //p')
if [[ "$(git rev-parse --git-dir)" != "$(git rev-parse --git-common-dir)" && "$project" == "commerce-be" ]]; then
  echo "git worktree에서는 COMPOSE_PROJECT_NAME을 주고 실행합니다. 지금은 기본 폴더의 compose 프로젝트($project)를 비우게 됩니다." >&2
  exit 1
fi
echo "compose 프로젝트 $project를 비웁니다."

docker compose up -d --wait postgres redis
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U myuser -d mydatabase \
  -c 'drop schema public cascade' -c 'create schema public'
docker compose exec -T redis redis-cli --raw eval \
  "local keys = redis.call('keys', ARGV[1]) for _, k in ipairs(keys) do redis.call('del', k) end return #keys" 0 'commerce:session:*' \
  | sed 's/^/지운 세션 키: /'
echo "로컬 DB를 비웠습니다. ./gradlew bootRun으로 띄우면 스키마와 시드를 다시 만듭니다."
