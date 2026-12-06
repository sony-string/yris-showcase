/**
 * 턴 하나의 Datadog 로그 검색 주소 (ARCH-FDH-356 §6 D-5).
 *
 * Datadog 로그 화면은 기본으로 최근 15분만 보여, 범위를 넣지 않으면 지난 턴의 로그가 비어 보인다.
 * 접수 5분 전부터 접수 + 답 시간 + 10분까지를 유닉스 밀리초로 싣는다.
 */

/** 사이트 — Datadog 로그 검색 화면. [비공개] 운영 사이트 주소는 공개 저장소에서 일반 주소로 바꿨습니다. */
const DATADOG_LOGS_URL = 'https://app.datadoghq.com/logs'

const MINUTE_MS = 60_000

export function datadogLogsUrl({
  traceId,
  createdAt,
  durationMs,
}: {
  traceId: string
  createdAt: string
  durationMs: number | null
}) {
  const at = Date.parse(createdAt)
  const query = encodeURIComponent(`@traceId:${traceId}`)
  const fromTs = at - 5 * MINUTE_MS
  const toTs = at + (durationMs ?? 0) + 10 * MINUTE_MS
  return `${DATADOG_LOGS_URL}?query=${query}&from_ts=${fromTs}&to_ts=${toTs}&live=false`
}
