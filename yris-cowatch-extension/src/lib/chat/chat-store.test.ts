import { describe, expect, it } from 'vitest'
import { ChatCodec, MessageTime, type ChatMessage } from '@/lib/chat/chat-codec'
import { createChatStore, prejudge, type Row } from '@/lib/chat/chat-store'
import { restoreInput } from '@/lib/chat/flood'

/** SPEC-FDH-237-chat-ui §4 U 케이스 1~25 · SPEC-FDH-238-flood-ui §4 U 케이스 1~6. */

const ME = 'user-me'
const BASE_MS = Date.parse('2026-09-28T12:00:00Z')

/** n번째 메시지 ID — 앞 48비트는 BASE_MS + n초. */
const mid = (n: number) =>
  `m_${(BASE_MS + n * 1000).toString(16).padStart(12, '0')}${n.toString(16).padStart(20, '0')}`

const msg = (n: number, extra: Partial<ChatMessage> = {}): ChatMessage => ({
  messageId: mid(n),
  userId: `user-${n % 3}`,
  nickname: `닉${n}`,
  nicknameCode: '000123',
  text: `본문 ${n}`,
  requestId: null,
  moderation: 'clean',
  serverTimeMs: BASE_MS + n * 1000,
  kind: 'chat',
  ...extra,
})

const range = (from: number, to: number) =>
  Array.from({ length: to - from + 1 }, (_, i) => msg(from + i))

function setup() {
  let seq = 0
  const store = createChatStore({
    myUserId: ME,
    newRequestId: () => `req${String(++seq).padStart(5, '0')}`,
  })
  return store
}

/** 행을 짧은 글로 — 메시지는 번호(내 대기 행은 요청 ID), 알림 줄은 종류. */
const view = (rows: Row[]) =>
  rows.map((row) => {
    if (row.kind === 'notice') return `[${row.notice.type}]`
    if ('messageId' in row.message) return row.message.text.replace('본문 ', '')
    return row.message.requestId
  })

const echoOf = (requestId: string, n: number, text = 'hi') =>
  msg(n, { userId: ME, requestId, text })

describe('ChatCodec · MessageTime', () => {
  it('1 실시간 원소 해석', () => {
    expect(
      ChatCodec.fromWire({
        i: mid(1),
        u: 'U1',
        n: '미나',
        k: '004821',
        b: '안녕',
        c: 'Kq7Zp2Lm',
      }),
    ).toEqual({
      messageId: mid(1),
      userId: 'U1',
      nickname: '미나',
      nicknameCode: '004821',
      text: '안녕',
      requestId: 'Kq7Zp2Lm',
      // `f`가 없으면 clean(SPEC-FDH-240-cleanbot-ui §5.1).
      moderation: 'clean',
      serverTimeMs: BASE_MS + 1000,
      kind: 'chat',
    })
  })

  it('2 없는 키·모르는 키', () => {
    const m = ChatCodec.fromWire({ i: mid(1), u: 'U1', b: 'x', z: 1 })
    expect(m?.nickname).toBeNull()
    expect(m?.nicknameCode).toBeNull()
    expect(m).not.toHaveProperty('z')
  })

  it('3 REST 항목 해석 = 실시간 해석', () => {
    const rest = ChatCodec.fromRest({
      messageId: mid(1),
      sender: { userId: 'U1', nickname: '미나', nicknameCode: '004821' },
      text: '안녕',
      requestId: 'Kq7Zp2Lm',
      moderation: null,
    })
    expect(rest).toEqual(
      ChatCodec.fromWire({
        i: mid(1),
        u: 'U1',
        n: '미나',
        k: '004821',
        b: '안녕',
        c: 'Kq7Zp2Lm',
      }),
    )
  })

  it('4 시각 추출 — 12:05Z는 서울 21:05', () => {
    const ms = Date.parse('2026-09-28T12:05:00Z')
    const id = `m_${ms.toString(16).padStart(12, '0')}${'0'.repeat(20)}`
    expect(MessageTime.ms(id)).toBe(ms)
    expect(MessageTime.hhmm(ms, 'ko', 'Asia/Seoul')).toBe('21:05')
  })

  it('5 자정은 00:03', () => {
    expect(
      MessageTime.hhmm(Date.parse('2026-09-28T15:03:00Z'), 'en', 'Asia/Seoul'),
    ).toBe('00:03')
  })
})

describe('입장 알림 · 메시지 종류(SPEC-FDH-237-join-ui §4)', () => {
  const join = (n: number, userId = 'U1'): ChatMessage => ({
    ...msg(n, { userId, nickname: '나', text: '', requestId: null }),
    kind: 'join',
  })

  it('1 실시간 입장 원소 — 본문 없이 kind join', () => {
    expect(
      ChatCodec.fromWire({
        i: mid(1),
        u: 'U1',
        n: '나',
        k: '000123',
        t: 'join',
      }),
    ).toEqual(join(1))
  })

  it('2 REST 입장 항목 — text null도 받는다', () => {
    expect(
      ChatCodec.fromRest({
        messageId: mid(1),
        sender: { userId: 'U1', nickname: '나', nicknameCode: '000123' },
        text: null,
        requestId: null,
        moderation: null,
        kind: 'join',
      }),
    ).toEqual(join(1))
  })

  it('6·7 안내·모르는 종류는 일반 메시지, 본문 없는 일반 원소는 버림', () => {
    for (const t of ['notice', 'x']) {
      expect(
        ChatCodec.fromWire({ i: mid(1), u: 'BOT', b: '다음 화', t }),
      ).toMatchObject({ kind: 'chat', text: '다음 화' })
    }
    expect(ChatCodec.fromWire({ i: mid(1), u: 'U1', t: 'x' })).toBeNull()
  })

  it('5 재접속 — 겹치는 줄이 입장 줄뿐이어도 교체가 아니라 병합', () => {
    const store = setup()
    store.applyRecent([...range(1, 3), join(4)])
    store.beginSubscribe()
    store.applyRecent([join(4), msg(5)])
    expect(
      store
        .rows()
        .map((row) =>
          row.kind === 'message' && 'messageId' in row.message
            ? row.message.messageId
            : null,
        ),
    ).toEqual([mid(1), mid(2), mid(3), mid(4), mid(5)])
  })
})

describe('ChatStore 병합·정렬', () => {
  it('6 입장 경합 — 조회보다 먼저 온 실시간도 한 번씩 오름차순', () => {
    const store = setup()
    store.applyRealtime([msg(121), msg(122)])
    store.applyRecent(range(71, 120))
    expect(view(store.rows())).toEqual(
      range(71, 122).map((m) => String(Number(m.text.slice(3)))),
    )
  })

  it('7 같은 messageId는 한 행', () => {
    const store = setup()
    store.applyRealtime([msg(5)])
    store.applyRecent([msg(5)])
    store.applyRealtime([msg(5)])
    expect(view(store.rows())).toEqual(['5'])
  })

  it('8 재접속 병합 — 겹치면 없는 것만 더함', () => {
    const store = setup()
    store.applyRecent(range(51, 100))
    store.beginSubscribe()
    store.applyRecent(range(81, 130))
    expect(view(store.rows())).toEqual(
      range(51, 130).map((m) => m.text.slice(3)),
    )
  })

  it('9 재접속 교체 — 안 겹치면 확정 행·알림 줄을 지우고 끝에 내 실패 메시지', () => {
    const store = setup()
    store.applyRecent(range(51, 100))
    store.setConnected(true)
    store.applyRoomEvent({
      eventId: 'e1',
      type: 'room.host-changed',
      payload: { host: { userId: 'U2', nickname: '준호' } },
    })
    store.send('나의 글', 0)
    store.due(3000)
    store.beginSubscribe()
    store.applyRecent(range(131, 180))
    expect(view(store.rows())).toEqual([
      ...range(131, 180).map((m) => m.text.slice(3)),
      'req00001',
    ])
  })

  it('10 내 메시지 자리 고정 — 더 작은 messageId의 남의 메시지는 그 아래', () => {
    const store = setup()
    store.applyRecent(range(1, 3))
    const { requestId } = store.send('내 글', 0) as { requestId: string }
    store.applyRealtime([echoOf(requestId, 10)])
    store.applyRealtime([msg(9)])
    expect(view(store.rows())).toEqual(['1', '2', '3', 'hi', '9'])
  })
})

describe('ChatStore 전송·재전송·거부·알림', () => {
  it('11 에코로 확정 — 자리는 그대로, 시각은 서버 시각(PRD-FDH-237 SD-12)', () => {
    const store = setup()
    store.applyRecent([])
    const { requestId } = store.send('hi', 1234) as { requestId: string }
    expect(store.rows()[0]).toMatchObject({ timeMs: 1234 })
    store.applyRealtime([msg(1)])
    const echo = echoOf(requestId, 50)
    store.applyRealtime([echo])
    const mine = store.rows()[0]
    expect(mine).toMatchObject({
      kind: 'message',
      state: 'confirmed',
      timeMs: echo.serverTimeMs,
      mine: true,
    })
    expect(view(store.rows())).toEqual(['hi', '1'])
  })

  it('12 조회로 확정 — 재전송·중복 없음', () => {
    const store = setup()
    store.applyRecent([msg(1)])
    store.setConnected(true)
    const { requestId } = store.send('hi', 0) as { requestId: string }
    store.beginSubscribe()
    store.applyRecent([msg(1), echoOf(requestId, 2)])
    store.setConnected(true)
    expect(store.due(5000).resend).toEqual([])
    expect(view(store.rows())).toEqual(['1', 'hi'])
    expect(store.rows()[1]).toMatchObject({ state: 'confirmed' })
  })

  it('13 즉시 표시 — 확정과 같은 모습의 행 1개', () => {
    const store = setup()
    store.send('hi', 0)
    expect(store.rows()).toHaveLength(1)
    expect(store.rows()[0]).toMatchObject({ state: 'sending', mine: true })
  })

  it('14 재전송 일정 — 3·9·21·45초, 60초에 포기', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    store.due(0)
    const { requestId } = store.send('hi', 0) as { requestId: string }
    const sentAt: number[] = []
    for (let t = 0; t <= 61_000; t += 1000) {
      const { resend } = store.due(t)
      if (resend.length) {
        expect(resend).toEqual([{ requestId, text: 'hi' }])
        sentAt.push(t / 1000)
      }
      if (t === 2000)
        expect(store.rows()[0]).toMatchObject({ state: 'sending' })
      if (t === 3000) expect(store.rows()[0]).toMatchObject({ state: 'failed' })
    }
    expect(sentAt).toEqual([3, 9, 21, 45])
    expect(store.rows()[0]).toMatchObject({ state: 'failed-final' })
  })

  it('15 재전송 중 확정 — 표시 지우고 남은 재전송 없음', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    store.due(0)
    const { requestId } = store.send('hi', 0) as { requestId: string }
    store.due(3000)
    store.applyRealtime([echoOf(requestId, 1)])
    expect(store.rows()[0]).toMatchObject({ state: 'confirmed' })
    expect(store.due(21_000).resend).toEqual([])
    expect(store.due(45_000).resend).toEqual([])
  })

  it('16 일시 실패 응답 — 바로 실패 표시, 다음 재전송은 3초', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    store.due(0)
    const { requestId } = store.send('hi', 0) as { requestId: string }
    expect(store.applyError({ type: 'chat-unavailable', requestId })).toBeNull()
    expect(store.rows()[0]).toMatchObject({ state: 'failed' })
    expect(store.due(2000).resend).toEqual([])
    expect(store.due(3000).resend).toHaveLength(1)
  })

  it('17 끊김 중 재전송 보류 — 재연결·조회 뒤 한 번', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    store.due(0)
    store.send('hi', 0)
    expect(store.due(3000).resend).toHaveLength(1)
    store.beginSubscribe()
    expect(store.due(9000).resend).toEqual([])
    expect(store.due(21_000).resend).toEqual([])
    store.applyRecent([])
    store.setConnected(true)
    expect(store.due(30_000).resend).toHaveLength(1)
    expect(store.due(31_000).resend).toEqual([])
    expect(store.due(45_000).resend).toHaveLength(1)
  })

  it('18 창 밖 늦은 확정 — failed-final에서 확정으로', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    const { requestId } = store.send('hi', 0) as { requestId: string }
    store.due(61_000)
    expect(store.rows()[0]).toMatchObject({ state: 'failed-final' })
    store.beginSubscribe()
    store.applyRecent([echoOf(requestId, 1)])
    expect(store.rows()[0]).toMatchObject({ state: 'confirmed' })
  })

  it('19 거부 응답 — 행을 빼고 사유를 준다', () => {
    const store = setup()
    store.applyRecent([])
    const { requestId } = store.send('hi', 0) as { requestId: string }
    expect(store.applyError({ type: 'chat-too-long', requestId })).toBe(
      'chat-too-long',
    )
    expect(store.rows()).toEqual([])
  })

  it('20 사전 판정 — 한글 201자는 보내지 않음', () => {
    const store = setup()
    expect(store.send('가'.repeat(201), 0)).toEqual({
      rejected: 'chat-too-long',
    })
    expect(store.send('가'.repeat(200), 0)).toHaveProperty('requestId')
  })

  it('21 사전 판정 — 공백·개행 / ZWJ만은 빈 메시지', () => {
    expect(prejudge(' \n\t ')).toBe('chat-empty')
    expect(prejudge('\u200D\u200C')).toBe('chat-empty')
    expect(prejudge('\u200B a')).toBeNull()
    // 분해형 한글 200자는 NFC로 합쳐 200자다
    expect(prejudge('\u1100\u1161'.repeat(200))).toBeNull()
  })

  it('22 방장 변경 알림 — 같은 eventId 두 번이면 한 줄', () => {
    const store = setup()
    store.applyRecent([])
    const ev = {
      eventId: 'e1',
      type: 'room.host-changed',
      payload: { host: { userId: 'U2', nickname: '미나' } },
    }
    store.applyRoomEvent(ev)
    store.applyRoomEvent(ev)
    expect(store.rows()).toEqual([
      {
        kind: 'notice',
        key: 'n:1',
        notice: { type: 'host-changed', nickname: '미나' },
      },
    ])
  })

  it('23 방 종료 — 알림 줄, 대기 메시지 failed-final, 이후 재전송 없음', () => {
    const store = setup()
    store.applyRecent([])
    store.setConnected(true)
    store.send('hi', 0)
    store.applyRoomEvent({
      eventId: 'e9',
      type: 'room.ended',
      payload: { reason: null },
    })
    expect(view(store.rows())).toEqual(['req00001', '[ended]'])
    expect(store.rows()[0]).toMatchObject({ state: 'failed-final' })
    expect(store.ended()).toBe(true)
    expect(store.due(3000).resend).toEqual([])
  })

  it('24 목록 상한 500행', () => {
    const store = setup()
    store.applyRecent(range(1, 500))
    store.applyRealtime([msg(501)])
    const rows = store.rows()
    expect(rows).toHaveLength(500)
    expect(view(rows)[0]).toBe('2')
  })

  it('25 내 메시지 시각 — 확정 전엔 기기 시각, 에코 뒤엔 서버 시각', () => {
    const store = setup()
    store.applyRecent([msg(1)])
    const deviceMs = BASE_MS + 2000 + 180_000
    const { requestId } = store.send('hi', deviceMs) as { requestId: string }
    expect(store.rows()[1]).toMatchObject({ timeMs: deviceMs })
    store.applyRealtime([echoOf(requestId, 2)])
    expect(store.rows()[1]).toMatchObject({ timeMs: BASE_MS + 2000 })
    store.beginSubscribe()
    store.applyRecent([echoOf(requestId, 2), msg(3)])
    const replaced = store.rows()[0]
    expect(view(store.rows())).toEqual(['hi', '3'])
    expect(replaced).toMatchObject({ timeMs: BASE_MS + 2000, mine: true })
  })
})

describe('ChatStore 권한 거부·방장(PRD-FDH-237 US-7.2 · PRD-FDH-253 US-3-2)', () => {
  it.each(['room-ended', 'room-not-found', 'not-a-member', 'kicked'])(
    '권한 거부 %s — 행을 빼고 사유를 돌려주며 다시 보내지 않는다',
    (type) => {
      const store = setup()
      store.applyRecent([])
      store.setConnected(true)
      const { requestId } = store.send('hi', BASE_MS) as { requestId: string }
      expect(store.applyError({ type, requestId })).toBe(type)
      expect(store.rows()).toEqual([])
      expect(store.due(BASE_MS + 9_000).resend).toEqual([])
    },
  )

  it('모르는 사유·남의 요청 ID는 무시한다', () => {
    const store = setup()
    store.applyRecent([])
    const { requestId } = store.send('hi', BASE_MS) as { requestId: string }
    expect(store.applyError({ type: 'not-host', requestId })).toBeNull()
    expect(store.applyError({ type: 'kicked', requestId: 'other' })).toBeNull()
    expect(view(store.rows())).toEqual([requestId])
  })

  it('35 방장 — 입장 값으로 시작하고 room.host-changed로 바뀐다', () => {
    const store = setup()
    expect(store.snapshot().host).toBeNull()
    store.setHost(ME)
    expect(store.snapshot().host).toBe(ME)
    store.applyRoomEvent({
      eventId: 'e1',
      type: 'room.host-changed',
      payload: { host: { userId: 'U2', nickname: '미나' } },
    })
    expect(store.snapshot().host).toBe('U2')
  })
})

describe('도배 거부(SPEC-FDH-238-flood-ui)', () => {
  it('flood 1 대기 메시지 거부 — sending · failed 모두 행 제거, 원문 되돌림, 재전송 없음', () => {
    const store = setup()
    store.setConnected(true)
    const a = store.send('ㅋㅋ', BASE_MS) as { requestId: string }
    const b = store.send(' 와 ', BASE_MS) as { requestId: string }
    store.applyError({ type: 'chat-unavailable', requestId: b.requestId })
    expect(store.rows()[1]).toMatchObject({ state: 'failed' })

    expect(store.applyRateLimited(a.requestId)).toEqual({ restoreText: 'ㅋㅋ' })
    expect(store.applyRateLimited(b.requestId)).toEqual({ restoreText: ' 와 ' })
    expect(store.rows()).toEqual([])
    expect(store.due(BASE_MS + 50_000).resend).toEqual([])
  })

  it('flood 2 모르는 requestId — 목록 그대로, 되돌릴 글 없음', () => {
    const store = setup()
    store.send('hi', BASE_MS)
    const before = store.rows()
    expect(store.applyRateLimited(null)).toEqual({ restoreText: null })
    expect(store.applyRateLimited('nope0000')).toEqual({ restoreText: null })
    expect(store.rows()).toBe(before)
  })

  it('flood 3 되돌림 — 빈 입력창', () => {
    expect(restoreInput('ㅋㅋ', '', null)).toBe('ㅋㅋ')
  })

  it('flood 4 되돌림 — 새로 친 글 뒤에 거부된 글을 앞에', () => {
    expect(restoreInput('ㅋㅋ', '와', null)).toBe('ㅋㅋ 와')
  })

  it('flood 5 되돌림 — 연달아 거부되면 보낸 순서', () => {
    const first = restoreInput('A', '', null)
    expect(first).toBe('A')
    expect(restoreInput('B', first, first)).toBe('A B')
  })

  it('flood 6 합친 글 200자 초과 — 자르지 않고 사전 판정이 막는다', () => {
    const merged = restoreInput('가'.repeat(150), '나'.repeat(60), null)
    expect([...merged]).toHaveLength(211)
    const store = setup()
    expect(store.send(merged, BASE_MS)).toEqual({ rejected: 'chat-too-long' })
  })
})

describe('신고 기록(PRD-FDH-239 US-2-5)', () => {
  it('패널의 신고 기록을 받은 새 store도 「신고함」을 안다 — 방을 옮겼다 돌아와도', () => {
    const reportedLog = new Set<string>()
    const first = createChatStore({
      myUserId: ME,
      newRequestId: () => 'r',
      reportedLog,
    })
    first.markReported(mid(1))
    const again = createChatStore({
      myUserId: ME,
      newRequestId: () => 'r',
      reportedLog,
    })
    expect(again.isReported(mid(1))).toBe(true)
    expect(again.snapshot().reported.has(mid(1))).toBe(true)
  })
})

describe('재생 조작 줄(SPEC-FDH-376)', () => {
  const notices = (store: ReturnType<typeof createChatStore>) =>
    store
      .snapshot()
      .rows.flatMap((row) =>
        row.kind === 'notice' ? [{ key: row.key, notice: row.notice }] : [],
      )

  it('같은 seekId 이동은 새 줄 없이 그 줄의 시각만 바꾼다(자리·키 그대로)', () => {
    const store = createChatStore({ myUserId: 'me', newRequestId: () => 'r' })
    store.pushPlayback({ line: 'seeked', positionMs: 240_000, seekId: 1 })
    const [first] = notices(store)
    store.pushPlayback({ line: 'paused' })
    store.pushPlayback({ line: 'seeked', positionMs: 724_000, seekId: 1 })
    store.pushPlayback({ line: 'seeked', positionMs: 60_000, seekId: 2 })
    store.pushPlayback({ line: 'episode-changed' })
    const rows = notices(store)
    expect(rows.map((n) => n.notice)).toEqual([
      { type: 'playback', line: 'seeked', positionMs: 724_000 },
      { type: 'playback', line: 'paused' },
      { type: 'playback', line: 'seeked', positionMs: 60_000 },
    ])
    expect(rows[0]?.key).toBe(first?.key)
  })
})
