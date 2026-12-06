import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ChatMessage } from '@/lib/cowatch/chat/chat-codec'
import {
  createChatStore,
  isMasked,
  type ChatStore,
  type Row,
} from '@/lib/cowatch/chat/chat-store'
import {
  createReportClient,
  createReportModalState,
  reportItemState,
  type ReportTarget,
} from '@/lib/cowatch/chat/report'

/** SPEC-FDH-239-report-ui §4 U 케이스 1~27. */

const ME = 'user-me'
const ROOM = 'room-1'
const BASE_MS = Date.parse('2026-09-28T12:00:00Z')

/** n번째 메시지 ID — 앞 48비트는 BASE_MS + n초. */
const mid = (n: number) =>
  `m_${(BASE_MS + n * 1000).toString(16).padStart(12, '0')}${n.toString(16).padStart(20, '0')}`

const msg = (n: number, extra: Partial<ChatMessage> = {}): ChatMessage => ({
  kind: 'chat',
  messageId: mid(n),
  userId: `user-${n % 3}`,
  nickname: `닉${n}`,
  nicknameCode: '000123',
  text: `본문 ${n}`,
  requestId: null,
  moderation: 'clean',
  serverTimeMs: BASE_MS + n * 1000,
  ...extra,
})

const range = (from: number, to: number) =>
  Array.from({ length: to - from + 1 }, (_, i) => msg(from + i))

function setup() {
  let seq = 0
  return createChatStore({ myUserId: ME, newRequestId: () => `req${++seq}` })
}

const ctxOf = (store: ChatStore, roomEnded = false) => ({
  myUserId: ME,
  roomEnded,
  isReported: store.isReported,
})

type MessageRow = Extract<Row, { kind: 'message' }>

/** 확정 메시지 행. */
function rowOf(store: ChatStore, messageId: string): MessageRow {
  const row = store
    .rows()
    .find(
      (r): r is MessageRow =>
        r.kind === 'message' &&
        'messageId' in r.message &&
        r.message.messageId === messageId,
    )
  if (!row) throw new Error(`행 없음: ${messageId}`)
  return row
}

/** 행의 `ChatMessage`와 방 ID로 만든 사본(§3.1) — 앱에서는 ChatRoom이 만든다. */
const toTarget = (m: ChatMessage): ReportTarget => ({
  roomId: ROOM,
  messageId: m.messageId,
  userId: m.userId,
  nickname: m.nickname,
  nicknameCode: m.nicknameCode,
  text: m.text,
  serverTimeMs: m.serverTimeMs,
})

const TARGET = toTarget(msg(1))

/** 사유를 고르고 제출해 완료 화면까지. */
function doneModal(canBlock: boolean) {
  const modal = createReportModalState()
  modal.open(TARGET, canBlock)
  modal.pick('ABUSE')
  modal.submit()
  modal.onSubmitResult('ok')
  return modal
}

type ApiFetch = Parameters<typeof createReportClient>[0]

const respond = (response: () => Response) =>
  vi.fn<ApiFetch>(() => Promise.resolve(response()))

afterEach(() => {
  vi.useRealTimers()
})

describe('ReportItem 「신고」 항목', () => {
  it('1 남의 확정 메시지', () => {
    const store = setup()
    store.applyRecent([msg(1)])
    expect(reportItemState(rowOf(store, mid(1)), ctxOf(store))).toBe('enabled')
  })

  it('2 내 메시지 — 확정 · 전송 중 · 실패 모두 숨김', () => {
    const store = setup()
    store.applyRecent([])
    const { requestId } = store.send('확정될 글', 2500) as { requestId: string }
    store.send('전송 중 글', 2500)
    store.send('실패할 글', 0)
    store.applyRealtime([msg(10, { userId: ME, requestId })])
    store.due(3000)
    // 다른 기기에서 내가 보낸 메시지
    store.applyRealtime([msg(11, { userId: ME })])
    const rows = store.rows().filter((r) => r.kind === 'message')
    expect(rows.map((r) => r.state)).toEqual([
      'confirmed',
      'sending',
      'failed',
      'confirmed',
    ])
    for (const row of rows)
      expect(reportItemState(row, ctxOf(store))).toBe('hidden')
  })

  it('3 알림 줄 — 방장 변경 · 방 종료', () => {
    const store = setup()
    store.applyRecent([])
    store.applyRoomEvent({
      eventId: 'e1',
      type: 'room.host-changed',
      payload: { host: { userId: 'U2', nickname: '미나' } },
    })
    store.applyRoomEvent({ eventId: 'e2', type: 'room.ended', payload: {} })
    const notices = store.rows()
    expect(notices.map((r) => r.kind)).toEqual(['notice', 'notice'])
    // 방 종료 여부와 따로 — 알림 줄이라서 숨김
    for (const row of notices)
      expect(reportItemState(row, ctxOf(store, false))).toBe('hidden')
  })

  it('4 방 종료 뒤 — 모든 행 숨김', () => {
    const store = setup()
    store.applyRecent([msg(1), msg(2)])
    store.applyRoomEvent({ eventId: 'e1', type: 'room.ended', payload: {} })
    expect(store.ended()).toBe(true)
    for (const row of store.rows())
      expect(reportItemState(row, ctxOf(store, store.ended()))).toBe('hidden')
  })

  it('5 신고함', () => {
    const store = setup()
    store.applyRecent([msg(1), msg(2)])
    store.markReported(mid(1))
    expect(reportItemState(rowOf(store, mid(1)), ctxOf(store))).toBe('reported')
    expect(reportItemState(rowOf(store, mid(2)), ctxOf(store))).toBe('enabled')
  })

  it('6 재접속 교체에 유지', () => {
    const store = setup()
    store.applyRecent(range(51, 100))
    const row = rowOf(store, mid(60))
    store.markReported(mid(60))
    store.beginSubscribe()
    store.applyRecent(range(131, 180))
    // 교체됐다 — 남은 행은 새 50개뿐
    expect(store.rows()).toHaveLength(50)
    expect(store.snapshot().reported.has(mid(60))).toBe(true)
    expect(reportItemState(row, ctxOf(store))).toBe('reported')
  })

  it('7 패널 재열기에 비움', () => {
    const before = setup()
    before.applyRecent([msg(1)])
    before.markReported(mid(1))
    const store = setup()
    store.applyRecent([msg(1)])
    expect(store.snapshot().reported.size).toBe(0)
    expect(reportItemState(rowOf(store, mid(1)), ctxOf(store))).toBe('enabled')
  })
})

describe('ReportModalState 대상 · 사유', () => {
  it('8 대상 고정 — 새 메시지 600개(상한 삭제 · 교체) 뒤에도 그대로', async () => {
    const store = setup()
    store.applyRecent(range(1, 50))
    const target = toTarget(rowOf(store, mid(10)).message as ChatMessage)
    const copy = structuredClone(target)
    const modal = createReportModalState()
    modal.open(target, false)

    store.applyRealtime(range(51, 600))
    store.beginSubscribe()
    store.applyRecent(range(601, 650))
    expect(store.rows().some((r) => r.key === mid(10))).toBe(false)

    expect(modal.view()?.target).toEqual(copy)
    modal.pick('SPOILER')
    const body = modal.submit()
    const request = respond(() => new Response(null, { status: 200 }))
    const view = modal.view()
    if (!view || !body) throw new Error('제출 불가')
    await createReportClient(request).send(view.target, body)
    expect(request.mock.calls[0]?.[1]).toBe(
      `/v1/rooms/${ROOM}/messages/${mid(10)}/reports`,
    )
  })

  it('9 원문 — 클린챗 가림 메시지도 target.text는 원문', () => {
    const store = setup()
    store.applyRecent([msg(1, { moderation: 'profanity', text: '원문 욕설' })])
    const row = rowOf(store, mid(1))
    expect(
      isMasked(row, { myUserId: ME, cleanbot: true, revealed: new Set() }),
    ).toBe(true)
    const modal = createReportModalState()
    modal.open(toTarget(row.message as ChatMessage), false)
    expect(modal.view()?.target.text).toBe('원문 욕설')
  })

  it('10 사유 없음', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    expect(modal.view()).toMatchObject({ step: 'picking', reason: null })
    expect(modal.canSubmit()).toBe(false)
    expect(modal.submit()).toBeNull()
  })

  it('11 기타 빈 입력 — 빈 값 · 공백 · ZWJ만', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('OTHER')
    for (const text of ['', '   \n\t', '‍', '‍‌']) {
      modal.typeOther(text)
      expect(modal.canSubmit()).toBe(false)
    }
  })

  it('12 기타 경계 — 1자 · 200자 · 201자', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('OTHER')
    for (const [n, ok] of [
      [1, true],
      [200, true],
      [201, false],
    ] as const) {
      modal.typeOther('가'.repeat(n))
      expect(modal.canSubmit()).toBe(ok)
      expect(modal.otherCount()).toBe(n)
    }
  })

  it('13 사유 전환 — 입력은 남고 본문에는 안 실음', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('OTHER')
    modal.typeOther('abc')
    modal.pick('SPOILER')
    modal.pick('OTHER')
    expect(modal.view()).toMatchObject({ reason: 'OTHER', otherText: 'abc' })
    modal.pick('SPOILER')
    expect(modal.submit()).toStrictEqual({ reason: 'SPOILER' })
  })

  it('14 원문 전송', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('OTHER')
    modal.typeOther('  abc ')
    expect(modal.submit()).toStrictEqual({
      reason: 'OTHER',
      reasonText: '  abc ',
    })
  })
})

describe('ReportModalState 제출 · 차단 묻기 · 방 종료', () => {
  it('15 이중 제출 막기', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('ABUSE')
    expect(modal.submit()).not.toBeNull()
    expect(modal.view()?.step).toBe('submitting')
    expect(modal.submit()).toBeNull()
  })

  it('16 완료 — done, 신고함에 추가', () => {
    const store = setup()
    store.applyRecent([msg(1)])
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('ABUSE')
    modal.submit()
    modal.onSubmitResult('ok')
    expect(modal.view()?.step).toBe('done')
    // 200이면 신고함에 더한다(§3.4 — 훅이 ChatStore에 반영)
    store.markReported(TARGET.messageId)
    expect(reportItemState(rowOf(store, mid(1)), ctxOf(store))).toBe('reported')
  })

  it('17 실패 — 사유 · 입력 유지, 다시 제출 가능', () => {
    const modal = createReportModalState()
    modal.open(TARGET, false)
    modal.pick('OTHER')
    modal.typeOther('abc')
    modal.submit()
    modal.onSubmitResult('failed')
    expect(modal.view()).toMatchObject({
      step: 'failed',
      reason: 'OTHER',
      otherText: 'abc',
    })
    expect(modal.canSubmit()).toBe(true)
  })

  it('18 차단 묻기', () => {
    expect(doneModal(true).view()).toMatchObject({ step: 'done', block: 'ask' })
  })

  it('19 차단 기능 없음', () => {
    const modal = doneModal(false)
    expect(modal.view()).toMatchObject({ step: 'done', block: 'none' })
    expect(modal.startBlock()).toBeNull()
  })

  it('20 차단 성공 — 대상 작성자 userId, 모달 닫힘', () => {
    const modal = doneModal(true)
    expect(modal.startBlock()).toBe(TARGET.userId)
    expect(modal.view()).toMatchObject({ block: 'blocking' })
    modal.onBlockResult('blocked')
    expect(modal.view()).toBeNull()
  })

  it('21 가득 참', () => {
    const modal = doneModal(true)
    modal.startBlock()
    modal.onBlockResult('full')
    expect(modal.view()).toMatchObject({ step: 'done', block: 'block-full' })
    expect(modal.startBlock()).toBeNull()
  })

  it('22 차단 재시도', () => {
    const modal = doneModal(true)
    modal.startBlock()
    modal.onBlockResult('failed')
    expect(modal.view()).toMatchObject({ block: 'block-failed' })
    expect(modal.startBlock()).toBe(TARGET.userId)
    expect(modal.view()).toMatchObject({ block: 'blocking' })
    modal.onBlockResult('blocked')
    expect(modal.view()).toBeNull()
  })

  it('23 닫기 — 차단 안 부름', () => {
    const modal = doneModal(true)
    const startBlock = vi.spyOn(modal, 'startBlock')
    modal.close()
    expect(startBlock).toHaveBeenCalledTimes(0)
    expect(modal.view()).toBeNull()
    // 닫은 뒤에는 차단을 부를 수 없다
    expect(modal.startBlock()).toBeNull()
  })

  it('24 방 종료 — 완료 전은 닫힘, 완료는 유지', () => {
    const picking = createReportModalState()
    picking.open(TARGET, false)

    const submitting = createReportModalState()
    submitting.open(TARGET, false)
    submitting.pick('ABUSE')
    submitting.submit()

    const failed = createReportModalState()
    failed.open(TARGET, false)
    failed.pick('ABUSE')
    failed.submit()
    failed.onSubmitResult('failed')

    for (const modal of [picking, submitting, failed]) {
      modal.onRoomEnded()
      expect(modal.view()).toBeNull()
    }

    const done = doneModal(true)
    done.onRoomEnded()
    expect(done.view()).toMatchObject({ step: 'done', block: 'ask' })
  })
})

describe('ReportClient', () => {
  it('25 요청 성공 — POST · 경로 · JSON 본문', async () => {
    const request = respond(() => new Response(null, { status: 200 }))
    const body = { reason: 'OTHER' as const, reasonText: '  abc ' }
    await expect(createReportClient(request).send(TARGET, body)).resolves.toBe(
      'ok',
    )
    expect(request).toHaveBeenCalledTimes(1)
    const [target, path, init] = request.mock.calls[0] ?? []
    expect(target).toBe('cowatch')
    expect(path).toBe(`/v1/rooms/${ROOM}/messages/${mid(1)}/reports`)
    expect(init).toMatchObject({
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
    })
    expect(JSON.parse(String(init?.body))).toEqual(body)
    expect(init?.signal).toBeInstanceOf(AbortSignal)
  })

  it('26 장애 — 503 · 401 · 네트워크 오류 · 10초 무응답', async () => {
    const body = { reason: 'ABUSE' as const }
    for (const status of [503, 401]) {
      const request = respond(() => new Response(null, { status }))
      await expect(
        createReportClient(request).send(TARGET, body),
      ).resolves.toBe('failed')
    }

    const offline = vi.fn<ApiFetch>(() =>
      Promise.reject(new TypeError('Failed to fetch')),
    )
    await expect(createReportClient(offline).send(TARGET, body)).resolves.toBe(
      'failed',
    )

    // fetch처럼 signal이 끊기면 AbortError로 거부한다
    vi.useFakeTimers()
    const silent = vi.fn<ApiFetch>(
      (...args) =>
        new Promise<Response>((_, reject) => {
          args[2]?.signal?.addEventListener('abort', () =>
            reject(new DOMException('aborted', 'AbortError')),
          )
        }),
    )
    let result: string | null = null
    void createReportClient(silent)
      .send(TARGET, body)
      .then((r) => (result = r))
    await vi.advanceTimersByTimeAsync(9_999)
    expect(result).toBeNull()
    await vi.advanceTimersByTimeAsync(1)
    expect(result).toBe('failed')
  })

  it('27 본문 무시 — 200이면 본문 · 헤더와 관계없이 ok', async () => {
    const body = { reason: 'ABUSE' as const }
    const responses = [
      () => new Response(null, { status: 200 }),
      () =>
        new Response('{"outcome":"duplicate"}', {
          status: 200,
          headers: { 'X-Report-Outcome': 'duplicate' },
        }),
      () =>
        new Response('not json', {
          status: 200,
          headers: { 'X-Report-Outcome': 'rejected' },
        }),
    ]
    for (const response of responses)
      await expect(
        createReportClient(respond(response)).send(TARGET, body),
      ).resolves.toBe('ok')
  })
})
