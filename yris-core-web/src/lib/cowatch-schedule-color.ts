/**
 * 편성 색 — 작품마다 하나다(Figma 「337/편성 색」 · FDH-337). 같은 작품은 어느 요일·어느 주든 같은 색이라
 * 편성표 블록·편성하기 미리보기·로비 방송 띠가 모두 이 한 곳에서 고른다.
 *
 * Tailwind는 소스에 글자 그대로 있는 클래스만 만들므로 클래스 이름을 조합하지 않고 목록으로 둔다.
 */
const SCHEDULE_BG = [
  'bg-schedule-1',
  'bg-schedule-2',
  'bg-schedule-3',
  'bg-schedule-4',
  'bg-schedule-5',
  'bg-schedule-6',
  'bg-schedule-7',
  'bg-schedule-8',
] as const

/**
 * 그림 위 작품 색 그라데이션의 색 단계 — 글자 쪽은 단색이고 반대쪽으로 갈수록 옅어져(45%) 그림이 비친다.
 * 방향(`bg-linear-to-*`)과 단계 위치(`from-30% via-60%`)는 부르는 쪽이 붙인다. 로비 방송 띠가 쓴다.
 */
const SCHEDULE_FADE = [
  'from-schedule-1 via-schedule-1/85 to-schedule-1/45',
  'from-schedule-2 via-schedule-2/85 to-schedule-2/45',
  'from-schedule-3 via-schedule-3/85 to-schedule-3/45',
  'from-schedule-4 via-schedule-4/85 to-schedule-4/45',
  'from-schedule-5 via-schedule-5/85 to-schedule-5/45',
  'from-schedule-6 via-schedule-6/85 to-schedule-6/45',
  'from-schedule-7 via-schedule-7/85 to-schedule-7/45',
  'from-schedule-8 via-schedule-8/85 to-schedule-8/45',
] as const

/** cowatchTitleId를 8로 나눈 나머지 r — r+1번 색이다. */
function colorIndex(cowatchTitleId: number): number {
  return (
    ((cowatchTitleId % SCHEDULE_BG.length) + SCHEDULE_BG.length) %
    SCHEDULE_BG.length
  )
}

/** 작품 → 바탕 클래스. */
export function scheduleColorClass(cowatchTitleId: number): string {
  return SCHEDULE_BG[colorIndex(cowatchTitleId)] ?? SCHEDULE_BG[0]
}

/** 작품 → 그림 위 그라데이션 색 단계 클래스. */
export function scheduleFadeClass(cowatchTitleId: number): string {
  return SCHEDULE_FADE[colorIndex(cowatchTitleId)] ?? SCHEDULE_FADE[0]
}
