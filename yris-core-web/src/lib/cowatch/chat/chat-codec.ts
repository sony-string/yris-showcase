/**
 * 채팅 메시지 해석(SPEC-FDH-237-chat-ui §3.1 · ARCH-FDH-237 §5.2·§5.3).
 *
 * 실시간 배열 원소(한 글자 키)와 최근 50개 REST 항목을 같은 `ChatMessage`로 바꾼다. 모르는 키는
 * 무시하고, 모양이 틀린 원소는 `null`로 버린다 — 서버가 키를 더해도 깨지지 않게 한다.
 */

export type ChatMessage = {
  messageId: string
  userId: string
  nickname: string | null
  nicknameCode: string | null
  text: string
  requestId: string | null
  /** 처리 상태 — `clean`·`profanity`·후속 값(FDH-240). 닫힌 목록으로 좁히지 않는다(계약 1-2). */
  moderation: string
  /** 서버 수신 시각 — messageId 앞 48비트(LD-8). */
  serverTimeMs: number
  /** `join` = 입장 알림(본문 없음, SPEC-FDH-237-join-ui §3.1). 안내(`notice`)·모르는 종류는 `chat`이다. */
  kind: 'chat' | 'join'
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

const str = (value: unknown): string | null =>
  typeof value === 'string' && value !== '' ? value : null

/** messageId(`m_` + UUID v7 16진수 32자) 안의 시각. */
export const MessageTime = {
  ms: (messageId: string): number => parseInt(messageId.slice(2, 14), 16),
  /** 기기 시간대 24시간제 `HH:mm`(SD-12). `timeZone`은 시험이 고정할 때만 준다. */
  hhmm: (ms: number, locale: string, timeZone?: string): string =>
    new Intl.DateTimeFormat(locale, {
      hour: '2-digit',
      minute: '2-digit',
      hourCycle: 'h23',
      timeZone,
    }).format(ms),
}

function build(
  messageId: string | null,
  userId: string | null,
  text: unknown,
  kind: unknown,
  rest: Omit<
    ChatMessage,
    'messageId' | 'userId' | 'text' | 'serverTimeMs' | 'kind'
  >,
): ChatMessage | null {
  if (!messageId || !userId) return null
  // 입장 알림만 본문 없이 받는다 — 그 밖에 본문이 문자열이 아니면 버린다.
  if (kind === 'join')
    return withTime({
      messageId,
      userId,
      ...rest,
      text: '',
      requestId: null,
      kind: 'join',
    })
  if (typeof text !== 'string') return null
  return withTime({ messageId, userId, text, ...rest, kind: 'chat' })
}

function withTime(
  message: Omit<ChatMessage, 'serverTimeMs'>,
): ChatMessage | null {
  const serverTimeMs = MessageTime.ms(message.messageId)
  return Number.isNaN(serverTimeMs) ? null : { ...message, serverTimeMs }
}

export const ChatCodec = {
  /** 실시간 원소 `{i,u,n,k,b,c,f,t}`(ARCH §5.2). */
  fromWire(el: unknown): ChatMessage | null {
    if (!isRecord(el)) return null
    return build(str(el.i), str(el.u), el.b, el.t, {
      nickname: str(el.n),
      nicknameCode: str(el.k),
      requestId: str(el.c),
      moderation: typeof el.f === 'string' ? el.f : 'clean',
    })
  },

  /** REST `messages[]` 항목(ARCH §5.3). */
  fromRest(item: unknown): ChatMessage | null {
    if (!isRecord(item)) return null
    const sender = isRecord(item.sender) ? item.sender : {}
    return build(
      str(item.messageId),
      str(sender.userId),
      item.text,
      item.kind,
      {
        nickname: str(sender.nickname),
        nicknameCode: str(sender.nicknameCode),
        requestId: str(item.requestId),
        moderation:
          typeof item.moderation === 'string' ? item.moderation : 'clean',
      },
    )
  },
}
