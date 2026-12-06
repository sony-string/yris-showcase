import type { IStompSocket } from '@stomp/stompjs'

/**
 * 송수신을 지켜보는 WebSocket 래퍼(SPEC-FDH-234-ext-connection §2 「CONNECT와 하트비트」 · §3.1 · ARCH §7).
 *
 * - 서버에서 하트비트나 프레임을 받았을 때 마지막 송신 뒤 5,000ms 이상 지났으면 LF 한 바이트를
 *   곧바로 보낸다. 숨은 패널은 크롬이 타이머를 늦춰 stompjs의 10초 하트비트가 밀리지만, 받은
 *   프레임 처리는 늦추지 않는다 — 서버의 10초 하트비트에 답하는 꼴로 송신 간격을 지킨다
 * - stompjs의 `webSocketFactory`가 이 래퍼를 준다. 시험은 안쪽 소켓을 가짜로 바꾼다
 */

/** 이만큼 보낸 것이 없을 때 받으면 LF로 답한다(ms). */
export const LF_REPLY_IDLE_MS = 5000

const OPEN = 1

type Handler = ((event?: unknown) => unknown) | null | undefined

export class WatchedSocket implements IStompSocket {
  onopen: Handler = null
  onmessage: Handler = null
  onclose: Handler = null
  onerror: Handler = null
  terminate?: (() => unknown) | null

  private lastSentAt: number

  constructor(
    private readonly inner: WebSocket,
    private readonly clock: () => number,
    /** 작업 0 PoC의 「LF 규칙 끔」 벌에서만 `false`. */
    private readonly replyWithLf = true,
  ) {
    this.lastSentAt = clock()
    inner.onopen = (event) => this.onopen?.(event)
    inner.onmessage = (event) => {
      this.replyIfIdle()
      this.onmessage?.(event)
    }
    inner.onclose = (event) => this.onclose?.(event)
    inner.onerror = (event) => this.onerror?.(event)
  }

  get url(): string {
    return this.inner.url
  }

  get readyState(): number {
    return this.inner.readyState
  }

  get binaryType(): string {
    return this.inner.binaryType
  }

  set binaryType(value: string) {
    this.inner.binaryType = value as BinaryType
  }

  send(data: string | ArrayBufferLike | Blob | ArrayBufferView): void {
    this.lastSentAt = this.clock()
    this.inner.send(data as string)
  }

  close(): void {
    this.inner.close()
  }

  private replyIfIdle(): void {
    if (!this.replyWithLf || this.inner.readyState !== OPEN) return
    if (this.clock() - this.lastSentAt >= LF_REPLY_IDLE_MS) this.send('\n')
  }
}
