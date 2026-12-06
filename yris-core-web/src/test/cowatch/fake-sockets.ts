import { FakeWebSocket } from '@/test/cowatch/realtime-harness'

/**
 * 페이지 테스트의 실시간 연결 대역 — 전역 `WebSocket`을 가짜 소켓으로 바꿔, 채팅 화면이 만든 복사한 연결이 진짜
 * 소켓을 열지 않게 한다. 만든 소켓을 차례로 모아 테스트가 서버 쪽 동작(`open`·`connected`·`ackRoom`·`message`)을
 * 부른다. `setup.ts`가 MSW `listen()` 뒤에 깔고(MSW가 전역 `WebSocket`을 가로채기로 바꾼다) 매 테스트 뒤 비운다.
 */

const sockets: FakeWebSocket[] = []

class RecordedWebSocket extends FakeWebSocket {
  constructor(url: string, protocols?: string | string[]) {
    super(url, protocols)
    sockets.push(this)
  }
}

export function installFakeWebSockets(): void {
  Object.defineProperty(globalThis, 'WebSocket', {
    configurable: true,
    writable: true,
    value: RecordedWebSocket,
  })
}

export function fakeSockets(): readonly FakeWebSocket[] {
  return sockets
}

/** 가장 최근에 만든 소켓. */
export function latestSocket(): FakeWebSocket {
  const socket = sockets.at(-1)
  if (!socket) throw new Error('아직 만든 소켓이 없다')
  return socket
}

export function resetFakeSockets(): void {
  sockets.length = 0
}
