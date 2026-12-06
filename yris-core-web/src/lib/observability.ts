/**
 * 블록 이상 관측의 단일 지점 (SPEC-FDH-7-block-registry §3 · ARCH §6 LD-4 — 무음 아님).
 *
 * 현재 구현은 구조화 console.error뿐이다 — Datadog 배선(FDH-10)이 오면 **이 함수 내부만**
 * 바뀐다(호출부 불변). "조용히 빠진 블록"이 지표 없이 방치되지 않게 하는 장치라, 호출을
 * 지우는 쪽으로의 리팩토링은 LD-4 위반이다.
 */
export type BlockAnomalyReason =
  'unknown-type' | 'schema-mismatch' | 'duplicate-type'

export function reportBlockAnomaly(
  type: string,
  reason: BlockAnomalyReason,
): void {
  console.error('[yris:block-anomaly]', { type, reason })
}

/**
 * 진행도 선언 422 `episode-not-found` (FDH-120 · ARCH-FDH-28 §6 D-5) — 화면은 일반 오류와
 * 동일 취급하지만, 발생 자체가 서버 회차 축 드리프트의 조기 신호라 이벤트만 따로 남긴다.
 */
export function reportProgressAxisDrift(
  animeId: number,
  season: number,
  episode: number,
): void {
  console.error('[yris:progress-axis-drift]', { animeId, season, episode })
}

/**
 * 로비 서버가 직전 요청과 같은 커서를 돌려줬다 — 무한 스크롤이 그 자리에서 멈추는 서버 결함의 신호라
 * 이벤트만 따로 남긴다. 검색어·필터 값은 싣지 않는다(검색·필터 사용 기록 반출 금지).
 */
export function reportRepeatedLobbyCursor(): void {
  console.error('[yris:cowatch-lobby-cursor-repeat]')
}

/**
 * 메인 공지 배너의 같이보기 인기순 방 조회 실패 — 방 장은 조용히 빠지지만 cowatch 장애가 관측되게 상태만 남긴다.
 *
 * @param status HTTP 상태, 응답이 없으면 0, 응답 모양이 계약과 다르면 `'schema'`
 */
export function reportCowatchSpotlightFailure(status: number | 'schema'): void {
  console.error('[yris:cowatch-spotlight-failure]', { status })
}

/**
 * 메인 공지 배너 조회 실패 (SPEC-FDH-391 §6) — 맨 위가 빠진 채 나머지 섹션은 그대로 그린다.
 *
 * @param status HTTP 상태, 응답이 없으면 0, 응답 모양이 계약과 다르면 `'schema'`
 */
export function reportMainBannerFailure(status: number | 'schema'): void {
  console.error('[yris:main-banner-failure]', { status })
}

/**
 * 가이드 챗봇 스트림의 버린 줄 (SPEC-FDH-12-fe-panel §8) — JSON이 아니거나 아는 이벤트인데 모양이
 * 다른 줄이다. 그 줄만 버리고 답변은 계속 받지만, 서버와 계약이 어긋났다는 신호라 이벤트를 남긴다.
 * 줄의 내용(답변 문장)은 싣지 않는다.
 */
export function reportChatStreamAnomaly(
  reason: 'invalid-json' | 'schema-mismatch',
): void {
  console.error('[yris:chat-stream-anomaly]', { reason })
}
