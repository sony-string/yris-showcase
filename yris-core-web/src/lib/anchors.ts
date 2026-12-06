/**
 * 인페이지 앵커 id의 단일 정의 (SPEC-FDH-26-shell §2 FR-5).
 *
 * 생산자(셸 `NavigationBar`의 `hash`)와 소비자(FDH-99 큐레이션 영역 루트의 DOM `id`)가
 * 리터럴을 두 벌 두지 않도록 한 곳에서만 export 한다. **id를 실제 DOM에 다는 것은 FDH-99**다
 * (SPEC-FDH-99 §7 태스크 11) — 셸은 이동 대상 문자열만 소유한다.
 */

export const ANIME_GUIDE_ANCHOR_ID = 'anime-guide'
