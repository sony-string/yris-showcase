import { slugOf } from '../-cowatch-bots/messages'

/**
 * 봇 계정 화면 문구 (SPEC-FDH-336-admin-fe §3.6 문구 표).
 *
 * 화면 글에 문서 키와 시안 프레임 번호를 넣지 않는다. 오류는 `type` 슬러그로만 가르고 서버 `detail`은
 * 그리지 않는다. 조사는 봇 방 화면의 목적격 조사 규칙(`withObjectParticle`)을 쓴다.
 */
export const ACCOUNT_MESSAGES = {
  menuLabel: '봇 계정',
  menuDescription: '시계 봇 시스템 계정',

  /* 목록 머리 · 도구 카드 */
  title: '봇 계정',
  description:
    '시계 봇이 쓰는 비회원 시스템 계정이에요. 닉네임만으로 만들고 식별 코드는 자동으로 붙어요. 회원 목록·재동의·Slack 알림에는 들어가지 않아요.',
  refresh: '새로고침',
  create: '계정 만들기',
  unreachableLine:
    '봇 서버에 연결할 수 없어 쓰는 봇을 알 수 없어요. 지우기는 봇 서버에 연결된 뒤에 할 수 있어요.',
  noticeTitle: '지우기는 돌고 있는 봇이 없을 때만',
  noticeBody:
    '운영 중이거나 새 방을 여는 봇이 쓰는 계정은 지울 수 없어요. 봇을 먼저 중지하세요. 지운 계정은 목록과 계정 고르기에서 사라지고, 그 계정을 쓰던 꺼진 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.',

  /* 표 */
  columns: {
    nickname: '닉네임',
    code: '식별 코드',
    createdAt: '만든 날',
    usingBot: '쓰는 봇',
    remove: '지우기',
  },
  remove: '지우기',
  listFoot:
    '「계정 만들기」는 닉네임 하나만 받아요. 1~50자이고 형식·금칙어 검사 없이 그대로 저장되며, 식별 코드는 회원과 같은 규칙으로 자동으로 붙어요. 같은 닉네임을 또 만들면 다른 코드로 둘 다 돼요. 봇이 쓰는 계정은 그 봇이 꺼져 있어도 봇 추가에서 고를 수 없고, 그 봇을 지우면 고를 수 있어요. 만들기·지우기는 운영팀 접속 기록에 남아요. 시스템 계정은 「운영 › 회원」 목록·검색·회원 수에 없어요.',
  emptyTitle: '아직 봇 계정이 없어요',
  emptyBody:
    '「계정 만들기」에서 닉네임만 넣으면 돼요. 봇 하나에 계정 하나가 필요해요.',

  /* 조회 */
  loading: '불러오는 중…',
  loadFailed: '봇 계정을 불러오지 못했어요',
  refetchFailed: '최신 상태를 받지 못했어요. 마지막으로 받은 값이에요.',

  /* 만들기 창 */
  createTitle: '봇 계정 만들기',
  nicknameLabel: '닉네임',
  nicknameHelp:
    '1~50자예요. 형식·금칙어 검사 없이 그대로 저장되고 식별 코드는 자동으로 붙어요. 생년월일·이메일·사진은 없어요.',
  nicknameTooLong: '닉네임은 50자까지예요.',
  cancel: '취소',
  submit: '만들기',

  /* 지우기 거절(6C) */
  blockedTitle: '계정을 지울 수 없어요',
  blockedBody:
    '돌고 있는 봇이 이 계정을 쓰고 있어요. 봇을 먼저 중지하세요. 중지한 뒤에는 지울 수 있고, 그 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.',
  ok: '확인',
} as const

/** 머리 칩 — 「계정 6」. */
export function countChipText(total: number): string {
  return `계정 ${total}`
}

/** 도구 카드 왼쪽 — 연결 실패면 쓰는 봇 수를 모른다. */
export function toolbarText(
  total: number,
  usingBots: number,
  reachable: boolean,
): string {
  return reachable
    ? `계정 ${total}개 · 쓰는 봇 ${usingBots}`
    : `계정 ${total}개 · 쓰는 봇 알 수 없음`
}

export function deleteConfirmTitle(nameWithParticle: string): string {
  return `${nameWithParticle} 지울까요?`
}

export function deleteConfirmBody(account: string): string {
  return `${account} 계정이 목록과 계정 고르기에서 사라져요. 이 계정을 쓰던 꺼진 봇은 「실행」 때 「계정이 지워졌어요」로 거절돼요.`
}

/** 배너 한 칸 — 제목과 본문. */
export interface AccountNotice {
  title: string
  body?: string
}

/** 만들기 실패(§3.6) — 창 안 배너. 입력은 둔다. */
export function createFailureNotice(error: unknown): AccountNotice {
  switch (slugOf(error)) {
    case 'invalid-request':
      return { title: '입력값을 확인해 주세요', body: '닉네임은 1~50자예요.' }
    case 'upstream-unavailable':
      return {
        title: '지금 만들 수 없어요',
        body: '잠시 뒤 다시 시도해 주세요.',
      }
    default:
      return {
        title: '만들기 결과를 확인하지 못했어요',
        body: '목록에 이 계정이 생겼는지 먼저 확인해 주세요.',
      }
  }
}

/**
 * 지우기 실패(§3.6) — 화면 배너 한 줄. 409 `cowatch-bot-account-running`은 6C 창이라 여기 오지 않는다(호출부가
 * 먼저 가른다).
 */
export function deleteFailureText(error: unknown): string {
  switch (slugOf(error)) {
    case 'bot-server-unavailable':
      return '봇 서버에 연결할 수 없어 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.'
    case 'upstream-unavailable':
      return '지금 처리할 수 없어요. 잠시 뒤 다시 시도해 주세요.'
    case 'cowatch-bot-account-not-found':
      return '이미 지워졌거나 없는 계정이에요.'
    case 'invalid-request':
      return '입력값을 확인해 주세요.'
    default:
      return '처리 결과를 확인하지 못했어요. 다시 받은 목록을 확인해 주세요.'
  }
}

export function isAccountRunning(error: unknown): boolean {
  return slugOf(error) === 'cowatch-bot-account-running'
}
