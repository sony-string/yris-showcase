import type { CardTarget } from '@/schemas/review'

/** 사실 목록 주소의 대상 상한 — 서버가 한 번에 받는 수와 같다. */
const MAX_SUBJECTS = 50

/**
 * 카드가 가리키는 사실 목록의 대상 — 카드 출처의 접기 키 전부(중복 제거), 출처가 비면 카드의
 * 접기 키, 그것도 없으면 빈 목록(지목할 수 없는 카드).
 *
 * 사실 목록은 저장 키로도 대표 키로도 대상을 고르므로 출처마다 다른 저장 키여도 한 대상으로 모인다.
 */
export function factSubjectsOf(target: CardTarget): string[] {
  const keys =
    target.sources && target.sources.length > 0
      ? target.sources.map((source) => source.foldKey)
      : target.foldKey !== null
        ? [target.foldKey]
        : []
  return [...new Set(keys)].slice(0, MAX_SUBJECTS)
}

/**
 * 뷰 키(`{작품}:{경계}:{언어}:{블록}`)를 블록 뷰 검색 파라미터로 푼다. 블록 뷰 검색 스키마는
 * 틀린 값을 버리지 않으므로 경계가 양의 정수가 아니거나 칸이 비면 null이다(링크 없이 글자만).
 */
export function viewSearchOfKey(viewKey: string) {
  const parts = viewKey.split(':')
  if (parts.length !== 4) return null
  const [, rawBoundary, lang, block] = parts
  const boundary = Number(rawBoundary)
  if (!/^\d+$/.test(rawBoundary) || boundary < 1 || !lang || !block) {
    return null
  }
  return { boundary, lang, block }
}
