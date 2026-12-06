import { expect } from 'vitest'
import {
  extensionResponseSchema,
  NETFLIX_EXTENSION_PORT_NAME,
  type ExtensionResponse,
} from '@/schemas/netflix-extension'
import type { ExtensionPort } from '../connection'

/**
 * 테스트 포트 — 화면 쪽 끝을 흉내 낸다. 확장이 보낸 메시지는 화면처럼 규약 스키마로 검사해 쌓는다.
 *
 * 크롬처럼 끊긴 포트의 `postMessage`는 예외를 던진다 — 확장이 끊긴 뒤에도 보내려 하면
 * `postsAfterClose`가 는다(케이스 26).
 */
export class FakePort implements ExtensionPort {
  readonly name: string
  readonly sender: { readonly origin?: string }
  readonly received: ExtensionResponse[] = []
  /** 확장이 `disconnect()`를 불렀다. */
  disconnectedByExtension = false
  /** 화면이 포트를 닫았다. */
  closedByScreen = false
  postsAfterClose = 0

  private readonly messageListeners: ((message: unknown) => void)[] = []
  private readonly disconnectListeners: (() => void)[] = []

  readonly onMessage = {
    addListener: (callback: (message: unknown) => void) => {
      this.messageListeners.push(callback)
    },
  }

  readonly onDisconnect = {
    addListener: (callback: () => void) => {
      this.disconnectListeners.push(callback)
    },
  }

  constructor(
    origin: string | undefined,
    name: string = NETFLIX_EXTENSION_PORT_NAME,
  ) {
    this.name = name
    this.sender = origin === undefined ? {} : { origin }
  }

  get closed(): boolean {
    return this.disconnectedByExtension || this.closedByScreen
  }

  get listening(): boolean {
    return this.messageListeners.length > 0
  }

  postMessage(message: unknown): void {
    if (this.closed) {
      this.postsAfterClose++
      throw new Error('Attempting to use a disconnected port object')
    }
    const parsed = extensionResponseSchema.safeParse(message)
    expect(parsed.success, JSON.stringify(message)).toBe(true)
    if (parsed.success) {
      this.received.push(parsed.data)
    }
  }

  disconnect(): void {
    this.disconnectedByExtension = true
  }

  /** 화면 → 확장. */
  send(message: unknown): void {
    for (const listener of this.messageListeners) {
      listener(message)
    }
  }

  /** 화면이 포트를 닫는다 — 확장 쪽 `onDisconnect`가 돈다. */
  close(): void {
    this.closedByScreen = true
    for (const listener of this.disconnectListeners) {
      listener()
    }
  }

  get last(): ExtensionResponse | undefined {
    return this.received.at(-1)
  }

  /** 작업의 마지막 답(진행 메시지 말고). */
  get result(): ExtensionResponse | undefined {
    return this.received.filter((message) => message.type !== 'progress').at(-1)
  }
}
