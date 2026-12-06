import type { GlossaryEntry } from '@/schemas/glossary'

/**
 * 잔량 계수와 목록 좁히기가 **함께 쓰는** 판정 규칙 한 벌 (SPEC §3 판정 표).
 *
 * 두 벌이면 칩에 적힌 숫자와 그 칩을 눌렀을 때 나오는 행 수가 어긋난다. 어드민은 그 어긋남을
 * 「데이터가 이상하다」로 읽지 화면 버그로 읽지 않는다.
 *
 * 판정식의 정본은 계약 뷰다 — 뷰의 `needs_review` 정의가 바뀌면 이 파일과 화면 문면이 함께
 * 바뀌어야 한다.
 */

/** 상태 축 — 잔량 칩 셋과 철회분이 같은 축의 값이다. */
export const GLOSSARY_STATUSES = [
  'all',
  'review',
  'missing',
  'pending',
  'withdrawn',
] as const

/** 인물 여부 축. */
export const GLOSSARY_PERSONS = ['all', 'person', 'term'] as const

export type GlossaryStatus = (typeof GLOSSARY_STATUSES)[number]
export type GlossaryPerson = (typeof GLOSSARY_PERSONS)[number]

/** 한 쪽에 그리는 행 수. 서버 응답 크기는 이 값이 바꾸지 못하고 첫 렌더 비용만 묶는다. */
export const GLOSSARY_PAGE_SIZE = 50

/** 자동 산출 표기 사유 — 교정이 소화되면 유래가 바뀌어 자연 해소된다. */
export const PROVENANCE_LLM_GENERATED = 'llm-generated'

export interface GlossaryFilterState {
  status: GlossaryStatus
  person: GlossaryPerson
  q: string
}

/** 표기 미확보 — 값이 없거나 공백뿐이면 확보하지 못한 것이다. */
function isDisplayBlank(entry: GlossaryEntry) {
  return (entry.displayKo ?? '').trim() === ''
}

/**
 * 검수 필요 — **철회분을 뺀다**.
 *
 * 물린 등재의 표기는 고칠 일이 아니다. 세면 이미 처리한 행이 잔량에 영구히 남아 「0건까지
 * 해소」가 성립하지 않는다(SD-4).
 */
export function isReviewRequired(entry: GlossaryEntry) {
  return entry.needsReview && !entry.isWithdrawn
}

/** 표기 미확보 — 같은 이유로 철회분을 뺀다. */
export function isDisplayMissing(entry: GlossaryEntry) {
  return isDisplayBlank(entry) && !entry.isWithdrawn
}

/**
 * 소화 대기 — **철회 여부를 보지 않는다**.
 *
 * 물린 등재에 걸린 교정 명령은 그 등재를 되살리는 명령이라 여전히 처리 대상이다.
 */
export function isCorrectionPending(entry: GlossaryEntry) {
  return entry.correctionPending
}

/** 검수 필요의 한 사유 — 자동 산출 표기. */
export function hasAutoProvenanceReason(entry: GlossaryEntry) {
  return entry.provenance === PROVENANCE_LLM_GENERATED
}

/** 검수 필요의 다른 사유 — 정본 모순. 한 행이 두 사유를 동시에 가질 수 있다. */
export function hasCanonConflictReason(entry: GlossaryEntry) {
  return (entry.canonConflict ?? '').trim() !== ''
}

/** 잔량 3축 — 칩에 적히는 숫자이자 그 칩이 거는 필터의 모수다. */
export function countPending(entries: GlossaryEntry[]) {
  return {
    review: entries.filter(isReviewRequired).length,
    missing: entries.filter(isDisplayMissing).length,
    pending: entries.filter(isCorrectionPending).length,
  }
}

function matchesStatus(entry: GlossaryEntry, status: GlossaryStatus) {
  switch (status) {
    case 'review':
      return isReviewRequired(entry)
    case 'missing':
      return isDisplayMissing(entry)
    case 'pending':
      return isCorrectionPending(entry)
    case 'withdrawn':
      return entry.isWithdrawn
    default:
      return true
  }
}

function matchesPerson(entry: GlossaryEntry, person: GlossaryPerson) {
  if (person === 'person') return entry.isPerson
  if (person === 'term') return !entry.isPerson
  return true
}

/** 표기 검색 — 영어·한국어 양쪽에서 대소문자를 무시하고 부분 일치로 찾는다. */
function matchesQuery(entry: GlossaryEntry, q: string) {
  const needle = q.trim().toLowerCase()
  if (needle === '') return true
  return (
    entry.surfaceEn.toLowerCase().includes(needle) ||
    (entry.displayKo ?? '').toLowerCase().includes(needle)
  )
}

/** 세 축이 **함께** 걸린다 — 서버가 준 순서는 그대로 둔다(화면이 다시 정렬하지 않는다). */
export function narrowEntries(
  entries: GlossaryEntry[],
  { status, person, q }: GlossaryFilterState,
) {
  return entries.filter(
    (entry) =>
      matchesStatus(entry, status) &&
      matchesPerson(entry, person) &&
      matchesQuery(entry, q),
  )
}

/** 범위를 벗어난 쪽 번호를 마지막 쪽으로 접는다 — 손으로 고친 주소가 빈 화면을 만들지 않게. */
export function clampPage(page: number, rowCount: number) {
  const lastPage = Math.max(1, Math.ceil(rowCount / GLOSSARY_PAGE_SIZE))
  return Math.min(Math.max(1, page), lastPage)
}

export function pageSlice(entries: GlossaryEntry[], page: number) {
  const start = (clampPage(page, entries.length) - 1) * GLOSSARY_PAGE_SIZE
  return entries.slice(start, start + GLOSSARY_PAGE_SIZE)
}
