import type { ChatMessage } from '@/lib/cowatch/chat/chat-codec'
import type { PlaybackLine } from '@/lib/cowatch/chat/playback-notice'

/**
 * 채팅 목록 상태 기계(SPEC-FDH-237-chat-ui §2 · §3.1 · §5). React·연결과 무관한 순수 모듈이고 시계는
 * 부르는 쪽이 준다(`nowMs`). 도배 거부(FDH-238) · 신고함(FDH-239) · 클린챗 가림(FDH-240) 상태도 여기 둔다.
 *
 * - 남의 메시지는 messageId 순 자리에 끼우되 이 기기가 보낸 행보다 위로는 올리지 않는다(LD-9).
 *   이 기기가 보낸 행은 키가 `r:` + 요청 ID라 확정돼도 그대로 남아 하한 노릇을 한다
 * - 자기 메시지 확정은 실시간 `c`·조회 `requestId`가 대기 중 요청 ID와 맞을 때다 — 자리는 그대로, 시각은
 *   서버 시각으로 바꾼다(PRD-FDH-237 SD-12 · FR-6)
 * - 재전송은 처음 보낸 시각 기준 3·9·21·45초, 60초에 포기(§2 「자동 재전송」)
 */

export type PendingMessage = {
  requestId: string
  text: string
  sentAtMs: number
  attempts: number
}

export type MessageState = 'sending' | 'confirmed' | 'failed' | 'failed-final'

export type Notice =
  | { type: 'host-changed'; nickname: string | null }
  | { type: 'ended' }
  // 웹 채팅 화면의 「방장이 <회차>로 넘어갔어요」 — `label`은 그린 회차 글자다(SPEC-FDH-344-chat-web §3.1).
  | { type: 'episode-changed'; label: string }
  // 방장 재생 조작 줄(SPEC-FDH-376 §2) — 받은 동기화 상태 방송으로 만들고 저장하지 않는다.
  | {
      type: 'playback'
      line: Exclude<PlaybackLine['line'], 'episode-changed'>
      positionMs?: number
    }

export type Row =
  | {
      kind: 'message'
      key: string
      state: MessageState
      message: ChatMessage | PendingMessage
      /** 내 메시지(이 기기에서 보냈거나 작성자가 나) — 메뉴·닉네임 누름이 없다. */
      mine: boolean
      /** 표시 시각 — 서버 시각. 확정 전 내 행만 보낸 순간 기기 시각이다. */
      timeMs: number
    }
  | { kind: 'notice'; key: string; notice: Notice }

export type Rejection =
  | 'chat-empty'
  | 'chat-too-long'
  | 'chat-invalid-request'
  // 권한 거부(방 담당 슬러그 — ARCH-FDH-237 §5.4) — 보낸 사람에게 사유를 보이고 재전송하지 않는다(PRD-FDH-237 US-7.2).
  | 'room-ended'
  | 'room-not-found'
  | 'not-a-member'
  | 'kicked'

const REJECTIONS: ReadonlySet<string> = new Set<Rejection>([
  'chat-empty',
  'chat-too-long',
  'chat-invalid-request',
  'room-ended',
  'room-not-found',
  'not-a-member',
  'kicked',
])

const FAIL_AFTER_MS = 3_000
const RESEND_AT_MS = [3_000, 9_000, 21_000, 45_000]
const GIVE_UP_AFTER_MS = 60_000
const MAX_ROWS = 500
const SEEN_EVENTS = 100
const MAX_LENGTH = 200

/** 서버 정규화 1단계에서 지우는 글자(SPEC-FDH-237-chat-api §3.2). ZWJ·ZWNJ는 남긴다. */
const FORBIDDEN =
  /[\p{Cc}\u2028\u2029\u200B\u2060\uFEFF\u180E\u200E\u200F\u061C\u202A-\u202E\u2066-\u2069]/gu

/** 서버 정규화(chat-api §3.2 1~4단계) — 금지 문자 제거 · NFC · 공백 합치기 · 앞뒤 공백 제거. */
export function normalizeText(raw: string): string {
  return raw
    .replace(FORBIDDEN, '')
    .normalize('NFC')
    .replace(/\p{White_Space}+/gu, ' ')
    .trim()
}

/** 사전 판정 — 서버 정규화(chat-api §3.2 1~6단계)를 그대로 따라 한다. 보내는 본문은 원문이다. */
export function prejudge(raw: string): 'chat-empty' | 'chat-too-long' | null {
  const text = normalizeText(raw)
  if (text.replace(/\u200C|\u200D| /g, '') === '') return 'chat-empty'
  if ([...text].length > MAX_LENGTH) return 'chat-too-long'
  return null
}

const isConfirmed = (
  message: ChatMessage | PendingMessage,
): message is ChatMessage => 'messageId' in message

const isLocal = (row: Row) => row.key.startsWith('r:')

/**
 * 클린챗 가림(SPEC-FDH-240-cleanbot-ui §5.1) — 확정된 남의 `profanity` 메시지이고, 클린챗이 켜져 있고,
 * 눌러서 보지 않았을 때만. 모르는 처리 상태는 가리지 않는다.
 */
export function isMasked(
  row: Row,
  ctx: {
    myUserId: string | null
    cleanbot: boolean
    revealed: ReadonlySet<string>
  },
): boolean {
  return (
    row.kind === 'message' &&
    isConfirmed(row.message) &&
    row.message.moderation === 'profanity' &&
    row.message.userId !== ctx.myUserId &&
    ctx.cleanbot &&
    !ctx.revealed.has(row.message.messageId)
  )
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

interface ChatStoreOptions {
  myUserId: string | null
  newRequestId: () => string
  /** 패널 단위 신고 기록(FDH-239) — 방을 옮겼다 돌아와도 「신고함」이 남는다(PRD-FDH-239 US-2-5). */
  reportedLog?: Set<string>
}

export type ChatStore = ReturnType<typeof createChatStore>

export function createChatStore({
  myUserId,
  newRequestId,
  reportedLog,
}: ChatStoreOptions) {
  let rows: Row[] = []
  const ids = new Set<string>()
  const pending = new Map<string, PendingMessage>()
  /** 구독 중(조회 전)에 온 실시간 메시지. `null`이면 바로 반영한다. */
  let buffer: ChatMessage[] | null = []
  let connected = false
  let flushOnReconnect = false
  let ended = false
  /** 방장 userId — 내가 방장이면 닉네임 메뉴에 「내보내기」가 있다(PRD-FDH-253 US-3-2). */
  let host: string | null = null
  const seenEvents: string[] = []
  let noticeSeq = 0
  /** 신고 요청이 200을 받은 messageId(FDH-239) — 재접속 교체에도 남는다. */
  let reported: ReadonlySet<string> = new Set(reportedLog)
  let cleanbot = true
  /** 가림 문구를 눌러 본 messageId(FDH-240). */
  let revealed: ReadonlySet<string> = new Set()
  const listeners = new Set<() => void>()
  const view = () => ({ rows, ended, host, reported, cleanbot, revealed })
  let snapshot = view()

  const emit = () => {
    snapshot = view()
    listeners.forEach((listener) => listener())
  }

  /** 대기 중인 내 메시지를 빼고 재전송을 멈춘다 — 검증 거부·도배 거부가 같이 쓴다. */
  function dropPending(requestId: string) {
    pending.delete(requestId)
    rows = rows.filter((row) => row.key !== `r:${requestId}`)
  }

  const toRow = (message: ChatMessage): Row => ({
    kind: 'message',
    key: message.messageId,
    state: 'confirmed',
    message,
    mine: message.userId === myUserId,
    timeMs: message.serverTimeMs,
  })

  /** 남의 메시지 자리 — 끝에서 올라가며 더 큰 messageId만 넘는다. 알림 줄·이 기기 행에서 멈춘다. */
  function insertOther(message: ChatMessage) {
    let at = rows.length
    while (at > 0) {
      const prev = rows[at - 1]
      if (
        !prev ||
        prev.kind !== 'message' ||
        isLocal(prev) ||
        !isConfirmed(prev.message) ||
        prev.message.messageId < message.messageId
      )
        break
      at--
    }
    rows = [...rows.slice(0, at), toRow(message), ...rows.slice(at)]
    ids.add(message.messageId)
  }

  function confirm(requestId: string, message: ChatMessage) {
    const key = `r:${requestId}`
    rows = rows.map((row) =>
      row.key === key && row.kind === 'message'
        ? { ...row, state: 'confirmed', message, timeMs: message.serverTimeMs }
        : row,
    )
    pending.delete(requestId)
    ids.add(message.messageId)
  }

  function ingest(message: ChatMessage) {
    if (ids.has(message.messageId)) return
    const requestId = message.requestId
    if (
      requestId &&
      message.userId === myUserId &&
      pending.has(requestId) &&
      rows.some((row) => row.key === `r:${requestId}`)
    )
      confirm(requestId, message)
    else insertOther(message)
  }

  /** 목록 상한 — 가장 오래된 행부터 지운다. 지워진 대기 메시지는 재전송도 멈춘다. */
  function trim() {
    if (rows.length <= MAX_ROWS) return
    for (const row of rows.slice(0, rows.length - MAX_ROWS)) {
      if (row.kind !== 'message') continue
      if (isConfirmed(row.message)) ids.delete(row.message.messageId)
      if (isLocal(row)) pending.delete(row.key.slice(2))
    }
    rows = rows.slice(-MAX_ROWS)
  }

  function setState(key: string, state: MessageState) {
    rows = rows.map((row) =>
      row.key === key && row.kind === 'message' ? { ...row, state } : row,
    )
  }

  /** 이동 줄 묶기(SPEC-FDH-376) — 같은 `seekId`가 다시 오면 이 줄의 시각만 바꾼다. */
  let seekRow: { seekId: number; key: string } | null = null

  function pushNotice(notice: Notice) {
    rows = [...rows, { kind: 'notice', key: `n:${++noticeSeq}`, notice }]
  }

  return {
    subscribe(listener: () => void): () => void {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },

    rows: (): Row[] => rows,

    /** React `useSyncExternalStore`용 — 바뀔 때만 새 객체다. */
    snapshot: () => snapshot,

    /** 구독을 다시 시작한다(재연결 포함). 조회가 올 때까지 실시간은 모아 둔다. */
    beginSubscribe() {
      buffer ??= []
      connected = false
    },

    /** 최근 50개 — 기존 확정 행과 겹치면 병합, 하나도 안 겹치면 교체(§2 「입장·재접속 병합」). */
    applyRecent(items: ChatMessage[]) {
      const all = [...items, ...(buffer ?? [])].sort((a, b) =>
        a.messageId < b.messageId ? -1 : a.messageId > b.messageId ? 1 : 0,
      )
      buffer = null
      // 이 기기에서 보낸 행은 겹침으로 세지 않는다 — 끊긴 사이 남의 메시지가 50개를 넘었는지가 기준이다.
      const others = new Set(
        rows.flatMap((row) =>
          row.kind === 'message' && !isLocal(row) && isConfirmed(row.message)
            ? [row.message.messageId]
            : [],
        ),
      )
      if (others.size > 0 && !all.some((m) => others.has(m.messageId))) {
        const confirmedHere = new Set(
          all.filter((m) => m.userId === myUserId).map((m) => m.requestId),
        )
        const kept = rows.filter(
          (row) =>
            row.kind === 'message' &&
            !isConfirmed(row.message) &&
            !confirmedHere.has(row.message.requestId),
        )
        for (const requestId of [...pending.keys()])
          if (!kept.some((row) => row.key === `r:${requestId}`))
            pending.delete(requestId)
        rows = []
        ids.clear()
        for (const message of all) {
          if (ids.has(message.messageId)) continue
          rows.push(toRow(message))
          ids.add(message.messageId)
        }
        rows.push(...kept)
      } else {
        all.forEach(ingest)
      }
      trim()
      emit()
    },

    applyRealtime(batch: ChatMessage[]) {
      if (buffer) {
        buffer.push(...batch)
        return
      }
      batch.forEach(ingest)
      trim()
      emit()
    },

    send(
      text: string,
      nowMs: number,
    ): { requestId: string } | { rejected: 'chat-empty' | 'chat-too-long' } {
      const rejected = prejudge(text)
      if (rejected) return { rejected }
      const requestId = newRequestId()
      const message = { requestId, text, sentAtMs: nowMs, attempts: 0 }
      pending.set(requestId, message)
      rows = [
        ...rows,
        {
          kind: 'message',
          key: `r:${requestId}`,
          state: 'sending',
          message,
          mine: true,
          timeMs: nowMs,
        },
      ]
      trim()
      emit()
      return { requestId }
    },

    /** 개인 오류 큐의 채팅 오류. 보낸 사람에게 보일 거부 사유를 돌려준다. */
    applyError(problem: Record<string, unknown>): Rejection | null {
      const { type, requestId } = problem
      if (typeof type !== 'string' || typeof requestId !== 'string') return null
      if (!pending.has(requestId)) return null
      const key = `r:${requestId}`
      if (type === 'chat-unavailable') {
        const row = rows.find((r) => r.key === key)
        if (row?.kind === 'message' && row.state === 'sending') {
          setState(key, 'failed')
          emit()
        }
        return null
      }
      if (!REJECTIONS.has(type)) return null
      dropPending(requestId)
      emit()
      return type as Rejection
    },

    /** 도배 거부(SPEC-FDH-238-flood-ui §3.1) — 행을 빼고 재전송을 멈추고, 되돌릴 원문을 준다. */
    applyRateLimited(requestId: string | null): { restoreText: string | null } {
      const message = requestId ? pending.get(requestId) : undefined
      if (!message) return { restoreText: null }
      dropPending(message.requestId)
      emit()
      return { restoreText: message.text }
    },

    markReported(messageId: string) {
      reportedLog?.add(messageId)
      if (reported.has(messageId)) return
      reported = new Set([...reported, messageId])
      emit()
    },

    isReported: (messageId: string): boolean => reported.has(messageId),

    /** 값이 바뀔 때만 눌러서 본 집합을 비운다(SPEC-FDH-240-cleanbot-ui §5.1). */
    setCleanbot(enabled: boolean) {
      if (cleanbot === enabled) return
      cleanbot = enabled
      revealed = new Set()
      emit()
    },

    reveal(messageId: string) {
      if (revealed.has(messageId)) return
      revealed = new Set([...revealed, messageId])
      emit()
    },

    /** `/topic/rooms/{id}/room` 봉투 — 방장 변경·방 종료만 알림 줄로(LD-11). */
    applyRoomEvent(envelope: unknown) {
      if (!isRecord(envelope)) return
      const { eventId, type, payload } = envelope
      if (typeof eventId === 'string') {
        if (seenEvents.includes(eventId)) return
        seenEvents.push(eventId)
        if (seenEvents.length > SEEN_EVENTS) seenEvents.shift()
      }
      if (type === 'room.host-changed') {
        const next =
          isRecord(payload) && isRecord(payload.host) ? payload.host : null
        if (!next || typeof next.userId !== 'string') return
        host = next.userId
        pushNotice({
          type: 'host-changed',
          nickname: typeof next.nickname === 'string' ? next.nickname : null,
        })
        emit()
      } else if (type === 'room.ended' && !ended) {
        ended = true
        pushNotice({ type: 'ended' })
        for (const requestId of pending.keys())
          setState(`r:${requestId}`, 'failed-final')
        emit()
      }
    },

    /** 회차 바뀜 알림 줄을 넣는다 — 웹 채팅 화면이 받은 동기화 상태의 회차가 바뀌면 부른다. */
    pushEpisodeChanged(label: string) {
      pushNotice({ type: 'episode-changed', label })
      emit()
    },

    /** 방장 재생 조작 줄을 넣는다(SPEC-FDH-376 §2 「알림 줄 그리기」). 이동 줄은 같은 `seekId`면 그 줄을 바꾼다. 회차 줄은 `pushEpisodeChanged`가 넣는다. */
    pushPlayback(line: PlaybackLine) {
      if (line.line === 'episode-changed') return
      if (line.line !== 'seeked') {
        pushNotice({ type: 'playback', line: line.line })
      } else {
        const notice: Notice = {
          type: 'playback',
          line: 'seeked',
          positionMs: line.positionMs,
        }
        const same = seekRow?.seekId === line.seekId ? seekRow.key : null
        if (same !== null) {
          rows = rows.map((row) =>
            row.kind === 'notice' && row.key === same
              ? { ...row, notice }
              : row,
          )
        } else {
          pushNotice(notice)
          seekRow = { seekId: line.seekId, key: `n:${noticeSeq}` }
        }
      }
      emit()
    },

    /** 방 연결이 `ready`가 아니면 `false`. `true`로 돌아오면 다음 `due`가 대기분을 한 번 보낸다. */
    setConnected(next: boolean) {
      if (next && !connected) flushOnReconnect = true
      connected = next
    },

    ended: (): boolean => ended,

    /** 방장 초기값(입장 스냅샷). 그 뒤는 `room.host-changed`가 바꾼다. */
    setHost(userId: string | null) {
      if (host === userId) return
      host = userId
      emit()
    },

    /** 1초 타이머가 부른다 — 실패 표시·포기를 반영하고 지금 다시 보낼 것을 준다. */
    due(nowMs: number): { resend: { requestId: string; text: string }[] } {
      const resend: { requestId: string; text: string }[] = []
      let changed = false
      for (const message of pending.values()) {
        const key = `r:${message.requestId}`
        const row = rows.find((r) => r.key === key)
        if (row?.kind !== 'message' || row.state === 'failed-final') continue
        const age = nowMs - message.sentAtMs
        let state: MessageState = row.state
        if (age >= GIVE_UP_AFTER_MS) {
          state = 'failed-final'
        } else {
          if (state === 'sending' && age >= FAIL_AFTER_MS) state = 'failed'
          if (connected) {
            let now = flushOnReconnect
            while (age >= (RESEND_AT_MS[message.attempts] ?? Infinity)) {
              message.attempts++
              now = true
            }
            if (now)
              resend.push({ requestId: message.requestId, text: message.text })
          }
        }
        if (state !== row.state) {
          setState(key, state)
          changed = true
        }
      }
      if (connected) flushOnReconnect = false
      if (changed) emit()
      return { resend }
    },
  }
}
