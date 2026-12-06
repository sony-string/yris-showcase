import { ApiError } from '@/lib/fetch-client'
import { formatTimestamp } from '@/lib/format-timestamp'

/**
 * 활동 기록 탭의 화면 문구 — 스펙의 표(유형 이름·상태 배지·오류 슬러그)가 원천이고 코드에서는 이
 * 파일이 그 표다(SPEC-FDH-144-commands §3). 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난
 * 사본이 남는다.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버가 내리는 `detail`은 진단용이라
 * 그리지 않는다.
 */

/** 명령 유형의 한국어 이름 — `context/glossary.md` 「검수 명령」 어휘. 모르는 유형은 슬러그 그대로다. */
const COMMAND_TYPE_NAMES: Record<string, string> = {
  block_regen: '블록 재생성',
  delta_correct: '델타 교정',
  retranslate: '재번역',
  soft_hide: '내림',
  soft_hide_release: '내림 해제',
  glossary_correct: '표기 교정',
  enrich_promote: '보강 채택',
  enrich_reject: '보강 기각',
  mapping_correct: '회차 매핑 교정',
  song_link_confirm: '곡 링크 승인',
  song_link_reject: '곡 링크 반려',
  source_mapping_correct: '소스 매핑 확정',
  subtitle_absence_confirm: '자막 부재 확정',
  entity_merge: '인물 묶기',
  entity_unmerge: '인물 묶음 풀기',
  cast_designate: '출연 목록 지정',
  cast_designate_clear: '출연 목록 지정 해제',
  portrait_reveal: '초상 공개 회차',
  portrait_reveal_clear: '초상 공개 회차 해제',
  entity_split: '회차 기준 나누기',
  entity_split_clear: '나누기 해제',
}

export function describeCommandType(commandType: string) {
  return COMMAND_TYPE_NAMES[commandType] ?? commandType
}

/**
 * 명령 갈래 칩 — 「전체」 + 8갈래. 슬러그의 정의는 서버 `CommandGroup`이 소유하고 여기는 그
 * 어휘의 화면 이름만 든다(ARCH §6 LD-3). 「등장인물」은 정체 결정 6종에 나누기 2종을 더한 8종이다(SPEC-FDH-355-identity-api §2 · split §3.3).
 */
export const COMMAND_GROUP_CHIPS = [
  { value: 'all', label: '전체' },
  { value: 'block-feedback', label: '블록 뷰 피드백' },
  { value: 'exposure', label: '노출 제어' },
  { value: 'glossary', label: '글로서리' },
  { value: 'subtitle', label: '자막' },
  { value: 'song-link', label: '삽입곡 링크' },
  { value: 'source-mapping', label: '소스 매핑' },
  { value: 'enrichment', label: '보강 후보' },
  { value: 'character', label: '등장인물' },
] as const

/**
 * 전이 갈래 칩 — 「전체」 + 4갈래(ARCH §4 표). 「게시」와 「롤백만」은 원인 코드, 나머지 둘은 행위자
 * 열로 가르는 질문이라 서로 겹칠 수 있다.
 */
export const TRANSITION_GROUP_CHIPS = [
  { value: 'all', label: '전체' },
  { value: 'human', label: '사람 판정만' },
  { value: 'publish', label: '게시' },
  { value: 'rollback', label: '롤백만' },
  { value: 'pipeline', label: '파이프라인 자동' },
] as const

/** 전이 원인의 한국어 이름 — 계약 §2.3의 뜻(SPEC-FDH-144-transitions §3 표). 모르는 값은 슬러그 그대로다. */
const CAUSE_NAMES: Record<string, string> = {
  materialize: '첫 물질화',
  rematerialize: '재물질화',
  validate: '게이트 통과',
  succession: '승계 적용',
  quarantine_release: '검역 해제',
  approve: '승인',
  publish: '게시 마킹',
  hide: '내림',
  demote: '반려 강등',
  rollback: '게시 롤백',
  select: '판 선택',
  unattributed: '원인 미신고',
}

export function describeCause(cause: string) {
  return CAUSE_NAMES[cause] ?? cause
}

/** 파이프라인 자동 전이의 행위자 값 — 계약이 사람 이름과 이 값 하나로 주체를 가른다. */
export const PIPELINE_ACTOR = 'pipeline'

/** 주체 한 줄 — 「자동 · pipeline」 또는 「사람 · {이름}」(US-3.2). */
export function describeTransitionActor(actor: string) {
  return actor === PIPELINE_ACTOR ? `자동 · ${actor}` : `사람 · ${actor}`
}

/** 공개 회차 변경 종류 — 모르는 값은 받은 글자 그대로다. */
const REVEAL_CHANGE_NAMES: Record<string, string> = {
  save: '저장',
  revert: '자동값으로',
  pin_released: '고정 풀림',
}

export function describeRevealChange(changeKind: string) {
  return REVEAL_CHANGE_NAMES[changeKind] ?? changeKind
}

/** 공개 회차 값 — null은 끝까지 가림이다. */
export function describeRevealValue(revealStart: number | null) {
  return revealStart === null ? '끝까지 가림(미정)' : `${revealStart}화`
}

/** 공개 회차 변경의 행위자 — 파이프라인이 고정을 풀었으면 「자동」, 사람이면 계정 그대로다. */
export function describeRevealActor(actor: string) {
  return actor === PIPELINE_ACTOR ? '자동' : actor
}

/** 그 판의 첫 전이 — 전 상태가 없다. */
export const FIRST_STATUS = '(첫 상태)'

export interface StateDisplay {
  badge: string
  /** 배지 아래 보조 줄. 없는 상태(모르는 값)는 `null`이다. */
  note: string | null
}

/** 처리 상태 배지와 보조 줄 — 모르는 상태는 원값 그대로 배지에 선다. */
export function describeActivityState(
  activityState: string,
  fulfilledAt: string | null,
): StateDisplay {
  switch (activityState) {
    case 'open':
      return { badge: '소화 대기', note: '다음 증분 잡이 소화' }
    case 'fulfilled':
      return {
        badge: '소화됨',
        note: fulfilledAt === null ? null : formatTimestamp(fulfilledAt),
      }
    case 'canceled':
      return { badge: '취소됨', note: '소화 전 회수' }
    default:
      return { badge: activityState, note: null }
  }
}

export const ACTIVITY_MESSAGES = {
  commandsTab: '명령 기록',
  transitionsTab: '상태 전이',
  revealsTab: '공개 회차',
  subTabList: '활동 기록 서브 탭',
  loading: '불러오는 중…',
  emptyCommands: '기록 없음',
  emptyFiltered: '조건에 맞는 명령이 없습니다',
  emptyTransitions: '기록 없음',
  emptyFilteredTransitions: '조건에 맞는 전이가 없습니다',
  emptyReveals: '기록 없음',
  sortNote: '적재 시각 내림차순',
  transitionSortNote: '전이 번호 내림차순',
  revealSortNote: '변경 시각 내림차순',
  /** 이름 입력칸 도움말 — 파이프라인 전이는 이름으로 찾지 않는다(SPEC-FDH-144-transitions §8). */
  transitionActorHint: '파이프라인 전이는 칩으로',
  rawValues: '원시 값',
  groupFilterLabel: '갈래 좁히기',
  actorFilterLabel: '어드민',
  periodFilterLabel: '기간',
  periodStartLabel: '시작일',
  periodEndLabel: '종료일',
  /** 범위 안내 배너 — 첫 문장이 제목, 나머지가 설명이다. */
  scopeBannerTitle:
    '이 기록은 검수 명령·뷰 상태 전이·공개 회차 변경을 담습니다.',
  scopeBannerBody:
    '즉시 반영되는 교정(작품·회차 제목 · 비인물 수기 사전 · 글로서리 등재 철회 · 자막 파일 직접 매핑 · 삽입곡 수기 등재 · 작품 등록·철회)은 어드민 계약에 이력 표면이 없어 여기 실리지 않습니다 · 이력은 계약 도입 시점 이후분만 있습니다.',
  cancelPrefix: '취소',
  retry: '다시 시도',
} as const

/** 건수 줄 — 「1–20 / 47건 · 적재 시각 내림차순」 꼴. 빈 페이지면 범위를 적지 않는다. */
export function formatCountLine(
  page: number,
  size: number,
  rowCount: number,
  totalCount: number,
  sortNote: string = ACTIVITY_MESSAGES.sortNote,
) {
  if (rowCount === 0) return `${totalCount}건 · ${sortNote}`
  const first = (page - 1) * size + 1
  const last = first + rowCount - 1
  return `${first}–${last} / ${totalCount}건 · ${sortNote}`
}

export interface QueryFailure {
  message: string
  /** 재시도가 곧 복구인 갈래에서만 참이다 — 영영 실패하는 갈래에 재시도 수단을 내지 않는다. */
  retryable: boolean
}

/** 조회 실패를 화면 문면으로 옮긴다 — 분기 기준은 슬러그 하나다(SPEC §3 오류 표). */
export function describeQueryFailure(error: unknown): QueryFailure {
  const type = error instanceof ApiError ? error.type : null
  switch (type) {
    case 'invalid-request':
      return { message: '조회 조건이 잘못되었습니다', retryable: false }
    case 'not-found':
      return { message: '작품을 찾을 수 없습니다', retryable: false }
    default:
      return { message: '잠시 후 다시 시도해 주세요', retryable: true }
  }
}
