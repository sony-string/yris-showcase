/**
 * 플레이어 어댑터 상수(SPEC-FDH-234-ext-player §3.4).
 *
 * [비공개] 넷플릭스 `data-uia` 이름표(잠금 통과·회차 막기·카운트다운·건너뛰기·광고 표지)와 잠금 통과 키는
 * 플랫폼 내부 구현이라 공개 저장소에서 제외했습니다. 공통부(`video-watcher.ts`·`input-guard.ts`)가 쓰는
 * 상수만 남깁니다.
 */

/** `player/state` 주기(SD-24). */
export const STATE_INTERVAL_MS = 250

/**
 * 재생 화면 주소인데 `<video>`를 못 찾을 때 못 찾음으로 바꾸기까지 기다리는 시간(LD-10).
 * `[미정 — 실측: 진입부터 메타데이터까지 10회 최댓값의 2배를 초로 올림]` — 임시 10초.
 */
export const LOST_GRACE_MS = 10_000

/** 막기 대상 이벤트(LD-9). `window` 캡처 단계에 한 번씩 건다. */
export const GUARDED_EVENTS = [
  'pointerdown',
  'pointerup',
  'mousedown',
  'mouseup',
  'click',
  'dblclick',
  'auxclick',
  'keydown',
  'keyup',
  'keypress',
] as const
