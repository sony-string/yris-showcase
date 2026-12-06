/**
 * 가이드 블록 10종의 표시 순서와 이름.
 *
 * 순서·이름은 도메인 문서의 블록 카탈로그가 정본이라 여기 고정 배열로 박는다 — 응답 객체의
 * 키 순서로 탭을 그리면 서버가 순서를 바꾸는 날 화면 순서가 함께 흔들린다. 계약이 종류를
 * 늘리면 모르는 슬러그가 오는데, 그 행은 목록 뒤에 슬러그 그대로 붙어 살아남는다.
 */
export const BLOCK_TYPES = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
] as const

const BLOCK_LABELS: Record<string, string> = {
  'episode-summary': '회차별 요약',
  'character-graph': '인물 관계도',
  'season-summary': '시즌별 요약',
  'clue-board': '단서 정리',
  timeline: '최근 타임라인',
  'music-releases': '삽입곡 정리',
  'world-memo': '세계관 메모',
  'battle-record': '전투 기록',
  'deduction-board': '증거/추론 보드',
  'ability-table': '능력 정리',
}

export function describeBlockType(blockType: string) {
  return BLOCK_LABELS[blockType] ?? blockType
}

function isKnownBlockType(blockType: string) {
  return BLOCK_TYPES.includes(blockType as (typeof BLOCK_TYPES)[number])
}

/**
 * 표시 순서로 정렬한 블록 종류 목록 — 아는 10종이 문서 순서대로 먼저, 계약이 늘린 종류가
 * 받은 순서 그대로 뒤에 붙는다.
 */
export function orderBlockTypes(blockTypes: string[]): string[] {
  const known = BLOCK_TYPES.filter((blockType) =>
    blockTypes.includes(blockType),
  )
  return [...known, ...blockTypes.filter((type) => !isKnownBlockType(type))]
}

/** 탭 스트립의 뼈대 — 아는 10종은 뷰가 없어도 자리를 지키고, 모르는 종류만 뒤에 붙는다. */
export function blockTabOrder(blockTypes: string[]): string[] {
  return [
    ...BLOCK_TYPES,
    ...blockTypes.filter((type) => !isKnownBlockType(type)),
  ]
}
