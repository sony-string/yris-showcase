import { viewBodyOf } from './renderers/model'

/**
 * 카드 자리(`viewPath`)로 본문의 그 값을 읽는다.
 *
 * 경로는 화면이 만들지 않는다 — 상세가 준 값을 그대로 따라 들어가 현재 값을 꺼내고, 명령에도
 * 받은 값을 그대로 되돌려 싣는다. 계약 규약대로 점으로 끊고 숫자 마디는 배열 인덱스이며, 뿌리는
 * 게시본 봉투가 아니라 **캐논 본문**이다 — 빈 문자열은 본문 최상위다.
 */
export function readViewPath(body: unknown, viewPath: string): unknown {
  if (viewPath.length === 0) return body

  return viewPath.split('.').reduce<unknown>((cursor, segment) => {
    if (cursor === null || cursor === undefined) return undefined
    if (Array.isArray(cursor)) {
      const index = Number(segment)
      return Number.isInteger(index) ? cursor[index] : undefined
    }
    if (typeof cursor === 'object') {
      return (cursor as Record<string, unknown>)[segment]
    }
    return undefined
  }, body)
}

/** 봉투에서 본문을 꺼낸다 — 봉투가 객체가 아니면 본문도 없다(빈 폼으로 연다). */
export function bodyOf(payload: unknown): unknown {
  try {
    return viewBodyOf(payload)
  } catch {
    return undefined
  }
}

/**
 * 지목한 카드의 현재 값 — 폼이 빈칸이 아니라 지금 값에서 시작하게 하는 재료다.
 *
 * 값은 형태를 지켜 넘긴다. 문자열이 아닌 값(목록·객체)을 여기서 문자열로 뭉개면 폼이 그대로
 * 되돌려 보내 게시본의 목록이 한 줄 문자열로 덮인다 — 형태 판단은 폼이 한다.
 */
export function readCardFields(
  payload: unknown,
  viewPath: string,
  editableFields: string[],
): Record<string, unknown> {
  const card = readViewPath(bodyOf(payload), viewPath)
  const source =
    typeof card === 'object' && card !== null
      ? (card as Record<string, unknown>)
      : {}

  return Object.fromEntries(
    editableFields.map((field) => [field, source[field]]),
  )
}
