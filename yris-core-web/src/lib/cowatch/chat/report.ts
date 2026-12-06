import type { ApiFetchInit } from '@/lib/cowatch/api-fetch'
import {
  normalizeText,
  prejudge,
  type Row,
} from '@/lib/cowatch/chat/chat-store'

/**
 * 채팅 신고(SPEC-FDH-239-report-ui §3.1) — 「신고」 항목 상태 · 신고 모달 상태 기계 · 신고 요청.
 * 모두 React와 무관한 순수 모듈이다.
 */

export const REPORT_REASONS = [
  'ABUSE',
  'SPOILER',
  'ADVERTISING',
  'FLOOD',
  'OTHER',
] as const
export type ReportReason = (typeof REPORT_REASONS)[number]

/** 신고 대상 — 모달을 연 순간 행의 사본. 이후 목록이 바뀌어도 그대로다. */
export type ReportTarget = {
  roomId: string
  messageId: string
  userId: string
  nickname: string | null
  nicknameCode: string | null
  text: string
  serverTimeMs: number
}

export type BlockResult = 'blocked' | 'full' | 'failed'

/** 알림 줄 · 내 메시지(전송 중·실패 포함) · 방 종료 뒤엔 없음, 신고한 메시지는 「신고함」. */
export function reportItemState(
  row: Row,
  ctx: {
    myUserId: string | null
    roomEnded: boolean
    isReported(messageId: string): boolean
  },
): 'hidden' | 'enabled' | 'reported' {
  if (row.kind !== 'message' || row.mine || ctx.roomEnded) return 'hidden'
  if (!('messageId' in row.message)) return 'hidden'
  if (row.message.userId === ctx.myUserId) return 'hidden'
  return ctx.isReported(row.message.messageId) ? 'reported' : 'enabled'
}

export type ModalView =
  | {
      step: 'picking' | 'submitting' | 'failed'
      target: ReportTarget
      reason: ReportReason | null
      otherText: string
    }
  | {
      step: 'done'
      target: ReportTarget
      block: 'none' | 'ask' | 'blocking' | 'block-failed' | 'block-full'
    }

export type ReportBody = { reason: ReportReason; reasonText?: string }

/** 모달 하나의 상태 기계. 화면은 `view()`만 보고 그린다. */
export function createReportModalState() {
  let current: ModalView | null = null
  let canBlock = false
  let reason: ReportReason | null = null
  let otherText = ''

  const picking = (): boolean =>
    current?.step === 'picking' || current?.step === 'failed'

  const self = {
    view: (): ModalView | null => current,

    open(target: ReportTarget, blockAvailable: boolean) {
      canBlock = blockAvailable
      reason = null
      otherText = ''
      current = { step: 'picking', target, reason, otherText }
    },

    pick(next: ReportReason) {
      if (!current || !picking() || current.step === 'done') return
      reason = next
      current = { ...current, reason }
    },

    typeOther(text: string) {
      if (!current || current.step === 'done') return
      otherText = text
      current = { ...current, otherText }
    },

    /** 정규화 뒤 코드포인트 수 — 카운터 `n/200`. */
    otherCount: (): number => [...normalizeText(otherText)].length,

    canSubmit(): boolean {
      if (!picking() || reason === null) return false
      return reason !== 'OTHER' || prejudge(otherText) === null
    },

    /** 보낼 본문. 제출할 수 없으면 null. 기타가 아니면 입력 글을 싣지 않는다. */
    submit(): ReportBody | null {
      if (!current || current.step === 'done' || !self.canSubmit() || !reason)
        return null
      current = { ...current, step: 'submitting' }
      return reason === 'OTHER' ? { reason, reasonText: otherText } : { reason }
    },

    onSubmitResult(result: 'ok' | 'failed') {
      if (current?.step !== 'submitting') return
      current =
        result === 'ok'
          ? {
              step: 'done',
              target: current.target,
              block: canBlock ? 'ask' : 'none',
            }
          : { ...current, step: 'failed' }
    },

    /** 부를 userId. 차단 묻기·차단 실패 상태가 아니면 null. */
    startBlock(): string | null {
      if (
        current?.step !== 'done' ||
        (current.block !== 'ask' && current.block !== 'block-failed')
      )
        return null
      current = { ...current, block: 'blocking' }
      return current.target.userId
    },

    onBlockResult(result: BlockResult) {
      if (current?.step !== 'done' || current.block !== 'blocking') return
      if (result === 'blocked') current = null
      else
        current = {
          ...current,
          block: result === 'full' ? 'block-full' : 'block-failed',
        }
    },

    /** 끝난 방의 신고는 거부되므로 완료 화면이 아닌 모달은 닫는다(LD-7). */
    onRoomEnded() {
      if (current && current.step !== 'done') current = null
    },

    close() {
      current = null
    },
  }
  return self
}

export type ReportModalState = ReturnType<typeof createReportModalState>

type ApiFetch = (
  target: 'core' | 'cowatch',
  path: string,
  init?: ApiFetchInit,
) => Promise<Response>

const REPORT_TIMEOUT_MS = 10_000

/** 신고 요청 — 200이면 본문·헤더를 보지 않고 `ok`, 그 밖 · 네트워크 실패 · 10초 무응답은 `failed`. */
export function createReportClient(request: ApiFetch) {
  return {
    async send(
      target: ReportTarget,
      body: ReportBody,
    ): Promise<'ok' | 'failed'> {
      const controller = new AbortController()
      const timer = setTimeout(() => controller.abort(), REPORT_TIMEOUT_MS)
      try {
        const response = await request(
          'cowatch',
          `/v1/rooms/${encodeURIComponent(target.roomId)}/messages/${encodeURIComponent(target.messageId)}/reports`,
          {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body),
            signal: controller.signal,
          },
        )
        return response.status === 200 ? 'ok' : 'failed'
      } catch {
        return 'failed'
      } finally {
        clearTimeout(timer)
      }
    },
  }
}

export type ReportClient = ReturnType<typeof createReportClient>
