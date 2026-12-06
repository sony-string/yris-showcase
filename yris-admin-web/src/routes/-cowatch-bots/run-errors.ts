import type { Provider } from '@/lib/cowatch-links'
import { RUN_NOTICES, settingsInvalidFailure, slugOf } from './messages'
import type { BotNotice, SettingsField } from './messages'
import { DEFAULT_PROVIDER } from './ott'

/**
 * 실행 실패 → 처리 (SPEC-FDH-336-admin-fe §3.6 거절 표 · SPEC-FDH-307-admin-fe §3.7 실행 실패 표).
 *
 * 순수 함수다 — 어디에 알릴지, ①로 돌아갈지, 무엇을 다시 받을지를 돌려줄 뿐 아무 상태도 바꾸지 않는다.
 * 입력은 화면이 그대로 둔다(어느 실패에서도 비우지 않는다).
 *
 * - 분기는 `type` 슬러그로만 한다. 서버 `detail`은 그리지 않는다.
 * - 표의 「오지 않음」 칸은 마지막 행(그 밖·결과 모름)으로 떨어진다.
 * - 계정 목록 무효는 결과와 관계없이 부른 쪽이 늘 한다(§2 계정 목록 받기) — 여기서는 다루지 않는다.
 */

type Row =
  | 'settings-invalid'
  | 'account-deleted'
  | 'account-in-use'
  | 'upstream'
  | 'bot-server'
  | 'running'
  | 'not-found'
  | 'invalid-request'
  | 'unknown'

function rowOf(error: unknown): Row {
  switch (slugOf(error)) {
    case 'cowatch-bot-settings-invalid':
      return 'settings-invalid'
    // 운영 중 구글 회원 봇·없는 계정의 404는 지운 계정과 같은 글이다(SD-5).
    case 'cowatch-bot-account-deleted':
    case 'cowatch-bot-account-not-found':
      return 'account-deleted'
    case 'cowatch-bot-account-in-use':
      return 'account-in-use'
    case 'upstream-unavailable':
      return 'upstream'
    case 'bot-server-unavailable':
      return 'bot-server'
    case 'cowatch-bot-running':
      return 'running'
    case 'cowatch-bot-not-found':
      return 'not-found'
    case 'invalid-request':
      return 'invalid-request'
    default:
      return 'unknown'
  }
}

/** 봇 추가 ② 「실행」 실패의 처리. */
export type AddRunFailure =
  /** 422 — 그 칸 아래 사유. */
  | { kind: 'field'; field: SettingsField; text: string }
  /** 422 칸을 모름 — 폼 위 배너. */
  | { kind: 'form-banner'; text: string }
  /** 409 같은 계정 — ①로 돌아가 고른 값을 비우고 ① 위에 복귀 배너. 방 설정 입력은 둔다. */
  | { kind: 'account-step' }
  /**
   * ② 바닥 배너. `accountDeleted`면 봇 계정 줄 알약을 「지워진 계정」으로 바꾼다. `refetchBots`면 봇 목록을
   * 무효로 한다(봇이 생겼을 수 있음).
   */
  | {
      kind: 'bottom'
      notice: BotNotice
      accountDeleted: boolean
      refetchBots: boolean
    }

/** `provider`는 보낸 설정의 OTT다 — 422 시작 회차 링크 글(「시작 회차에 TVING 링크가 없어요.」)에만 쓴다. */
export function classifyAddRunFailure(
  error: unknown,
  provider: Provider = DEFAULT_PROVIDER,
): AddRunFailure {
  switch (rowOf(error)) {
    case 'settings-invalid': {
      const failure = settingsInvalidFailure(error, provider)
      return failure.place === 'field'
        ? { kind: 'field', field: failure.field, text: failure.text }
        : { kind: 'form-banner', text: failure.text }
    }
    case 'account-deleted':
      return bottom(RUN_NOTICES.accountDeletedAdd, { accountDeleted: true })
    case 'account-in-use':
      return { kind: 'account-step' }
    case 'upstream':
      return bottom(RUN_NOTICES.upstreamAdd)
    case 'bot-server':
      return bottom(RUN_NOTICES.botServerAdd, { refetchBots: true })
    case 'invalid-request':
      return bottom(RUN_NOTICES.invalidRequest)
    default:
      return bottom(RUN_NOTICES.unknownAdd)
  }
}

function bottom(
  notice: BotNotice,
  flags: { accountDeleted?: boolean; refetchBots?: boolean } = {},
): AddRunFailure {
  return {
    kind: 'bottom',
    notice,
    accountDeleted: flags.accountDeleted ?? false,
    refetchBots: flags.refetchBots ?? false,
  }
}

/** 실행 창 「실행」 실패의 처리. */
export type DialogRunFailure =
  /** 창을 열어 둔 채 창 안 배너. `refetch`면 그 봇 조회를 다시 받는다. 「실행」은 다시 누를 수 있다. */
  | { kind: 'inline'; refetch: boolean; notice: BotNotice }
  /** 창을 닫고 그 봇 조회를 다시 받은 뒤 화면 배너. */
  | { kind: 'close'; notice: BotNotice }

export function classifyDialogRunFailure(error: unknown): DialogRunFailure {
  switch (rowOf(error)) {
    case 'account-deleted':
      return inline(false, RUN_NOTICES.accountDeletedDialog)
    case 'upstream':
      return inline(false, RUN_NOTICES.upstreamDialog)
    case 'bot-server':
      return inline(true, RUN_NOTICES.botServerDialog)
    case 'running':
      return { kind: 'close', notice: RUN_NOTICES.running }
    case 'not-found':
      return { kind: 'close', notice: RUN_NOTICES.notFound }
    case 'invalid-request':
      return inline(false, RUN_NOTICES.invalidRequest)
    default:
      return inline(true, RUN_NOTICES.unknownDialog)
  }
}

function inline(refetch: boolean, notice: BotNotice): DialogRunFailure {
  return { kind: 'inline', refetch, notice }
}
