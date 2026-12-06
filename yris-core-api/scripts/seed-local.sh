#!/usr/bin/env bash
#
# 로컬 실행 중인 core-api의 DB에 큐레이션 시드를 넣는다.
#
#   ./gradlew bootTestRun   # 먼저 서버가 떠 있어야 한다
#   scripts/seed-local.sh
#
# DB는 Testcontainers가 띄운 컨테이너 안에 있고 호스트 포트가 매번 바뀐다 — 그래서 포트를 묻지 않고
# 컨테이너를 찾아 `docker exec`로 바로 넣는다.
set -euo pipefail

readonly IMAGE='postgres:17-alpine'
readonly SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

containers="$(docker ps --filter "ancestor=${IMAGE}" --format '{{.ID}}')"
count="$(printf '%s' "$containers" | grep -c . || true)"

if [ "$count" -eq 0 ]; then
  echo "실행 중인 ${IMAGE} 컨테이너가 없다. './gradlew bootTestRun' 으로 서버를 먼저 띄워라." >&2
  exit 1
fi

if [ "$count" -gt 1 ]; then
  # 여러 개면 어느 쪽이 지금 띄운 서버의 DB인지 알 수 없다 — 엉뚱한 DB를 지우느니 멈춘다.
  echo "${IMAGE} 컨테이너가 ${count}개다. 어느 것이 이 서버의 DB인지 알 수 없어 멈춘다:" >&2
  docker ps --filter "ancestor=${IMAGE}" --format '  {{.ID}}  {{.Ports}}' >&2
  exit 1
fi

# ON_ERROR_STOP 없이는 중간 실패가 종료코드에 안 잡혀 "성공했는데 데이터가 없는" 상태가 된다.
docker exec -i "$containers" \
  psql -v ON_ERROR_STOP=1 -U yris -d yris_core < "${SCRIPT_DIR}/seed-local.sql"
