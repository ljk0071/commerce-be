#!/usr/bin/env bash
set -euo pipefail

# 1. 사전 확인
[ "$(git branch --show-current)" = "main" ] || { echo "main 브랜치에서만 실행하세요"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "커밋하지 않은 변경이 있습니다"; exit 1; }
git pull --ff-only
git fetch --tags

# 2. 현재 커밋의 버전 계산 (Gradle과 같은 규칙)
DESC=$(git describe --tags --long --match 'v[0-9]*')
[[ $DESC =~ ^v([0-9]+)\.([0-9]+)\.([0-9]+)-([0-9]+)-g ]] || { echo "태그 형식 오류: $DESC"; exit 1; }
HEIGHT=${BASH_REMATCH[4]}
[ "$HEIGHT" -gt 0 ] || { echo "이미 릴리스된 커밋입니다"; exit 0; }
CURRENT="v${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.$((BASH_REMATCH[3] + HEIGHT))"
NEXT=${1:-$CURRENT}

# 3. 릴리스 노트를 담은 태그 생성, push
NOTES=$(git cliff --unreleased --tag "$NEXT" --strip all)
git tag -a "$NEXT" -m "$NEXT" -m "$NOTES"
git push origin "$NEXT"