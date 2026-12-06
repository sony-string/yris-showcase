/** 티어표 제목 길이 상한(R-1). 앞뒤 공백을 걷고 코드 포인트로 잰다. */
export const TITLE_MAX_LENGTH = 40

/** 제목 검사 — 문제가 없으면 null. */
export function titleProblem(value: string): 'empty' | 'tooLong' | null {
  const length = [...value.trim()].length
  if (length === 0) return 'empty'
  return length > TITLE_MAX_LENGTH ? 'tooLong' : null
}
