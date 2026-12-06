import { ApiError } from '@/lib/fetch-client'
import type { MemberSearchBy } from '@/schemas/members'
import { REASON_MAX_LENGTH } from './form-state'

/**
 * 회원 화면의 문구 표 — SPEC-FDH-294-admin-fe §3.4가 원천이고 코드에서는 이 파일이 그 표다.
 *
 * **슬러그가 분기 기준이고 한국어 문면은 화면이 정한다** — 서버의 `detail`은 진단용이라 그리지
 * 않는다. 글자를 바꾸려면 SPEC 표부터 고친다.
 */
export const MEMBER_MESSAGES = {
  listTitle: '회원',
  listSubtitle: '가입일 최신순이에요. 탈퇴한 회원은 보이지 않아요.',
  searchHelp:
    '닉네임은 일부만 넣어도 찾아요 · 이메일과 회원 식별번호는 전체가 같아야 찾아요',
  searchClear: '✕',
  searchClearLabel: '검색어 지우기',
  searchSubmit: '검색',
  /** 기준 선택·검색어 칸의 접근 이름 — 화면에 라벨을 그리지 않는 칸이다. */
  searchByLabel: '검색 기준',
  searchQueryLabel: '검색어',
  tableLabel: '회원 목록',
  open: '열기',
  emptySearch: '찾는 회원이 없어요',
  searchReset: '검색 초기화',
  emptyAll: '가입한 회원이 없어요',
  resetBanner: '검색 조건을 적용할 수 없어 전체 목록으로 되돌렸어요.',
  loading: '불러오는 중',
  temporary: '일시 장애예요. 잠시 후 다시 시도하세요.',
  listFailed: '회원 목록을 불러오지 못했어요.',
  detailFailed: '회원 정보를 불러오지 못했어요.',
  retry: '다시 시도',
  /** `AreaError`가 「{영역} 다시 시도」로 잇는다 — 접근 이름 「회원 목록 다시 시도」. */
  listArea: '회원 목록',
  /** 접근 이름 「회원 상세 다시 시도」. */
  detailArea: '회원 상세',
  notFound: '회원을 찾을 수 없어요',
  withdrawn: '탈퇴한 회원이에요',
  backToList: '회원 목록으로',
  detailFallbackTitle: '회원 상세',
  detailSubtitle: '회원 정보 중 닉네임만 바꿀 수 있어요.',
  infoCard: '회원 정보',
  infoUid: '회원 식별번호',
  infoNickname: '닉네임',
  infoCode: '식별 코드',
  infoJoinedAt: '가입일',
  infoProvider: '로그인 수단',
  infoEmail: '이메일',
  verified: '인증됨',
  unverified: '인증 안 됨',
  changeCard: '닉네임 바꾸기',
  changeOpen: '닉네임 바꾸기',
  changeDescription: '규칙을 어긴 닉네임만 바꿔요.',
  changeCodeNotice: '저장하면 식별 코드가 새로 정해져요.',
  currentNickname: '지금 닉네임',
  newNickname: '새 닉네임',
  reason: '사유',
  reasonHint: '회원에게 알릴 사유를 적어 주세요',
  cancel: '취소',
  save: '저장',
  sameNicknameHint: '지금 닉네임과 같아요',
  reasonTooLong: `사유는 ${REASON_MAX_LENGTH}자까지예요`,
  blockedSameNickname: '지금과 다른 닉네임을 넣어야 저장할 수 있어요',
  blockedReasonEmpty: '사유를 넣어야 저장할 수 있어요',
  confirmTitle: '닉네임을 바꿀까요?',
  confirmChange: '바꾸기',
  savedTitle: '닉네임을 바꿨어요',
  formatError:
    '쓸 수 없는 닉네임이에요. 한글·영문·숫자로 20자까지, 글자를 하나 이상 넣어 주세요.',
  conflict: '그사이 닉네임이 바뀌었어요',
  reload: '다시 불러오기',
  saveFailed: '일시 장애로 저장하지 못했어요. 잠시 후 다시 저장하세요.',
  unknownResult:
    '저장 결과를 확인하지 못했어요. 다시 불러와 지금 닉네임을 확인하세요.',
  invalidInput: '저장할 수 없는 입력이에요. 새 닉네임과 사유를 확인하세요.',
  historyTitle: '닉네임 변경 기록',
  historyNote: '어드민이 바꾼 기록만 보여요',
  historyEmpty: '어드민이 바꾼 기록이 없어요',
  historyRechanged: '마지막 변경 뒤에 닉네임이 다시 바뀌었어요',
} as const

/** 목록 표 머리 — 「동작」 칸은 행마다 「열기」만 둔다. */
export const MEMBER_TABLE_COLUMNS = [
  '닉네임',
  '식별 코드',
  '가입일',
  '동작',
] as const

/** 변경 기록 표 머리 — 이 순서가 열 순서다. */
export const HISTORY_COLUMNS = [
  '시각',
  '계정',
  '바꾸기 전',
  '바꾼 뒤',
  '사유',
] as const

/** 기준 선택의 표시 이름. */
export const SEARCH_BY_LABELS: Record<MemberSearchBy, string> = {
  nickname: '닉네임',
  email: '이메일',
  uid: '회원 식별번호',
}

/** 고른 기준에 맞춘 칸 안내(placeholder). */
export const SEARCH_PLACEHOLDERS: Record<MemberSearchBy, string> = {
  nickname: '닉네임 일부',
  email: '이메일 주소 전체',
  uid: '회원 식별번호 전체',
}

/** 머리 건수 — 검색 중이면 「검색 결과 {n}명」. */
export function countText(totalCount: number, isSearching: boolean): string {
  return isSearching ? `검색 결과 ${totalCount}명` : `${totalCount}명`
}

/** 표 아래 범위 줄 — 「{from}–{to} / 전체 {n}명」. */
export function rangeText(
  page: number,
  size: number,
  count: number,
  totalCount: number,
): string {
  const from = (page - 1) * size + 1
  return `${from}–${from + count - 1} / 전체 ${totalCount}명`
}

/** 식별 코드 표기 — 받은 문자열 앞에 `#`만 붙인다. 0 채움은 서버 몫이다. */
export function codeText(code: string): string {
  return `#${code}`
}

/** 닉네임과 코드를 한 칸에 — 「{닉네임} #{코드}」. */
export function nicknameWithCode(nickname: string, code: string): string {
  return `${nickname} ${codeText(code)}`
}

/** 행 「열기」의 접근 이름 — 「{닉네임} #{코드} 열기」. */
export function openLabel(nickname: string, code: string): string {
  return `${nicknameWithCode(nickname, code)} ${MEMBER_MESSAGES.open}`
}

/** 상세 빵부스러기 끝·제목 — 값이 없으면 「회원 상세」. */
export function detailTitle(nickname: string | null): string {
  return nickname ?? MEMBER_MESSAGES.detailFallbackTitle
}

/** 사유 글자 수 — 「{n}/200」. */
export function reasonCountText(length: number): string {
  return `${length}/${REASON_MAX_LENGTH}`
}

/** 로그인 수단 표시 이름 — 모르는 값은 받은 값 그대로 둔다. */
export function providerLabel(provider: string): string {
  return provider === 'GOOGLE' ? 'Google' : provider
}

/**
 * 확인창 설명 — 문자열 하나라 한 문단으로 잇는다(`ConfirmProvider`가 `description`을 한 `<p>`로
 * 그린다).
 */
export function confirmDescription(
  beforeNickname: string,
  beforeCode: string,
  afterNickname: string,
): string {
  return `${nicknameWithCode(beforeNickname, beforeCode)} → ${afterNickname}. 식별 코드는 새로 정해져요. 회원의 계정 이메일로 사유와 이의 신청 방법을 알려야 해요.`
}

/** 상세 영역 전체를 바꾸는 두 안내 — 다시 시도가 없다. */
export type MemberTerminal = 'withdrawn' | 'not-found'

export function terminalMessage(terminal: MemberTerminal): string {
  return terminal === 'withdrawn'
    ? MEMBER_MESSAGES.withdrawn
    : MEMBER_MESSAGES.notFound
}

function slugOf(error: unknown): string | null {
  return error instanceof ApiError ? error.type : null
}

function terminalOf(type: string | null): MemberTerminal | null {
  if (type === 'member-withdrawn') return 'withdrawn'
  if (type === 'member-not-found') return 'not-found'
  return null
}

/**
 * 조회 실패의 자리 (§3.4 오류 분류 표 「조회」 열).
 *
 * - `terminal`: 없음·탈퇴 — 안내와 목록 링크만, 다시 시도 없음(상세만)
 * - `reset`: 목록의 `invalid-request` — 스토어를 기본 조건으로 되돌리고 되돌림 배너
 * - `retry`: 그 밖 전부 — 영역에 문구와 「다시 시도」
 */
export type LoadFailure =
  | { kind: 'terminal'; terminal: MemberTerminal }
  | { kind: 'reset' }
  | { kind: 'retry'; message: string }

export function classifyLoadError(
  error: unknown,
  target: 'list' | 'detail',
): LoadFailure {
  const type = slugOf(error)
  if (target === 'detail') {
    const terminal = terminalOf(type)
    if (terminal !== null) return { kind: 'terminal', terminal }
  }
  if (target === 'list' && type === 'invalid-request') return { kind: 'reset' }
  if (type === 'upstream-unavailable') {
    return { kind: 'retry', message: MEMBER_MESSAGES.temporary }
  }
  return {
    kind: 'retry',
    message:
      target === 'list'
        ? MEMBER_MESSAGES.listFailed
        : MEMBER_MESSAGES.detailFailed,
  }
}

/**
 * 저장 실패의 자리 (§3.4 오류 분류 표 「저장」 열).
 *
 * - `field`: 닉네임 칸 아래 — 형식 오류
 * - `form`: 폼 위 문구. `reload`가 참이면 「저장」 대신 「다시 불러오기」를 둔다(409·결과 모름)
 * - `terminal`: 상세 영역 전체를 없음·탈퇴 안내로 바꾼다
 *
 * 서버 판정을 받지 못한 실패(네트워크 오류·슬러그 없는 응답·성공 응답 검증 실패)는 «바뀌었을 수
 * 있다»라서 결과 모름이다 — 다시 저장 대신 다시 불러와 지금 값을 보게 한다(US-4.5).
 */
export type SaveFailure =
  | { place: 'field'; message: string }
  | { place: 'form'; message: string; reload: boolean }
  | { place: 'terminal'; terminal: MemberTerminal }

export function classifySaveError(error: unknown): SaveFailure {
  const type = slugOf(error)
  const terminal = terminalOf(type)
  if (terminal !== null) return { place: 'terminal', terminal }
  switch (type) {
    case 'nickname-invalid-format':
      return { place: 'field', message: MEMBER_MESSAGES.formatError }
    case 'member-nickname-changed':
      return { place: 'form', message: MEMBER_MESSAGES.conflict, reload: true }
    case 'invalid-request':
      return {
        place: 'form',
        message: MEMBER_MESSAGES.invalidInput,
        reload: false,
      }
    case 'upstream-unavailable':
      return {
        place: 'form',
        message: MEMBER_MESSAGES.saveFailed,
        reload: false,
      }
    default:
      return {
        place: 'form',
        message: MEMBER_MESSAGES.unknownResult,
        reload: true,
      }
  }
}
