import { z } from 'zod'

/**
 * 가이드 진입 경로 — 사용자가 가이드 화면에 어떻게 들어왔는가를 라우터 이동 상태(`guideEntry`)로
 * 넘겨, 그 이동이 일으킨 가이드 요청의 헤더로만 보낸다. 서버 이용 기록에만 쓰고 화면·캐시 키에는
 * 쓰지 않는다.
 *
 * 주소에 넣지 않는 이유: 공유·새로고침 때 값이 따라가면 실제로 고른 방법이 아닌 진입까지 같은 값으로
 * 남는다. 이동 상태도 같은 탭의 기록 항목에는 남으므로, 가이드·오류 화면이 그려지면 지운다
 * (`useConsumedGuideEntry`).
 */

export const GUIDE_ENTRIES = [
  'picker_list',
  'picker_finder',
  'pager_prev',
  'pager_next',
  'resume_redirect',
  'login_return',
] as const

export type GuideEntry = (typeof GUIDE_ENTRIES)[number]

/** 가이드 요청과 작품 목록 요청(랜딩 포스터·문의 양식 작품 검색)이 같은 이름의 헤더를 쓴다. */
export const GUIDE_ENTRY_HEADER = 'X-Yris-Entry'

const guideEntrySchema = z.enum(GUIDE_ENTRIES)

/** 기록 상태에서 진입 경로를 읽는다 — 없거나 목록 밖 값이면 undefined(헤더를 빼면 서버가 「값 없음」으로 적는다). */
export function readGuideEntry(state: unknown): GuideEntry | undefined {
  try {
    if (typeof state !== 'object' || state === null) return undefined
    const parsed = guideEntrySchema.safeParse(
      (state as { guideEntry?: unknown }).guideEntry,
    )
    return parsed.success ? parsed.data : undefined
  } catch {
    return undefined
  }
}

/** 이미 값을 내준 기록 항목 키 — 같은 항목으로 loader가 다시 돌면(「다시 시도」 등) 싣지 않는다. */
const takenKeys = new Set<string>()

/**
 * loader용 — 이 기록 항목에서 처음 읽을 때만 진입 경로를 준다. 같은 항목으로 loader가 다시 돌면
 * (`router.invalidate()`·같은 탭의 뒤로/앞으로) undefined다. 자동 재시도는 같은 `queryFn`이라 값을
 * 그대로 싣는다.
 */
export function takeGuideEntry(location: {
  state: unknown
}): GuideEntry | undefined {
  const entry = readGuideEntry(location.state)
  if (entry === undefined) return undefined
  const key = (location.state as { __TSR_key?: unknown }).__TSR_key
  if (typeof key !== 'string') return entry
  if (takenKeys.has(key)) return undefined
  takenKeys.add(key)
  return entry
}

/** 진입 경로를 지운 교체 이동의 기록 항목 키 — 그 이동이 다시 돌린 loader를 한 번만 알아본다. */
const clearedKeys = new Set<string>()

/**
 * 진입 경로를 지운 교체 이동(`useConsumedGuideEntry`)이 다시 돌린 loader인가 — 그 기록 항목에서 처음
 * 한 번만 참이다. 지운 자리는 값이 `undefined`인 `guideEntry` 키로 남는다.
 *
 * 오류 화면에서 지우면 라우터가 같은 주소의 loader를 다시 돌린다. 그때 다시 물으면 오류 화면이 요청을
 * 한 번 더 내므로, loader가 이 판정으로 받아 둔 오류를 그대로 다시 낸다. 「다시 시도」는 같은 항목의 두
 * 번째 loader라 정상으로 묻는다.
 */
export function isGuideEntryClearLoad(location: { state: unknown }): boolean {
  const state = location.state
  if (typeof state !== 'object' || state === null) return false
  if (!Object.hasOwn(state, 'guideEntry')) return false
  if ((state as { guideEntry?: unknown }).guideEntry !== undefined) return false
  const key = (state as { __TSR_key?: unknown }).__TSR_key
  if (typeof key !== 'string' || clearedKeys.has(key)) return false
  clearedKeys.add(key)
  return true
}

/** 회차 선택 모달에서 고른 방법 → 진입 경로. */
export function pickerEntry(method: 'list' | 'finder'): GuideEntry {
  return method === 'list' ? 'picker_list' : 'picker_finder'
}

/** 진입 경로를 실을 헤더 조각 — 값이 없으면 빈 객체다. */
export function guideEntryHeaders(
  entry: string | undefined,
): Record<string, string> {
  return entry === undefined ? {} : { [GUIDE_ENTRY_HEADER]: entry }
}
