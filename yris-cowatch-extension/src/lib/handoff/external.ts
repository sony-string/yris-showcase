import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { env } from '@/lib/env'
import type { RoomPairs } from '@/lib/handoff/room-pairs'
import type { UpdateHandling } from '@/lib/handoff/update'
import {
  PROTOCOL_VERSION,
  externalRequestSchema,
  type PingResponse,
} from '@/schemas/messages'

/**
 * 웹 → 확장 메시지 셋(SPEC-FDH-234-ext-handoff §2 「외부 메시지 받기」·「방 넘겨받기」 · ARCH §5.1 ·
 * 계약 4-3 · SD-8 · SD-10).
 *
 * 보낸 쪽 출처와 본문 모양을 다시 대조하고, 맞지 않으면 응답도 상태 변화도 없다. `open-room`은
 * **처리기의 첫 `await` 전에** 방 넘김(`pairs.handOff`)을 시작한다 — 크롬은 웹의 클릭 활성화를
 * 처리기가 동기로 도는 동안과 거기서 부른 확장 API 콜백 한 단계까지만 인정하고(SD-10), 넘김이 그
 * 안에서 방 탭에 패널을 연다. 그래서 이 처리기는 `async`가 아니다.
 */

/**
 * 받는 출처(§3.3). 운영은 웹 주소의 출처 하나, 개발 모드는 `http://localhost`의 모든 포트를 더한다
 * (개발 매니페스트의 외부 연결 주소 `http://localhost/*`와 같은 범위).
 */
export function createOriginCheck(
  webBaseUrl: string,
  mode: string,
): (origin: string | undefined) => boolean {
  const webOrigin = new URL(webBaseUrl).origin
  const isDevelopment = mode === 'development'
  return (origin) => {
    if (!origin) return false
    if (origin === webOrigin) return true
    if (!isDevelopment) return false
    try {
      const url = new URL(origin)
      return url.protocol === 'http:' && url.hostname === 'localhost'
    } catch {
      return false
    }
  }
}

interface ExternalDeps {
  pairs: RoomPairs
  update: UpdateHandling
  isAllowedOrigin?: (origin: string | undefined) => boolean
}

/** `onMessageExternal` 처리기를 건다. 돌려준 함수로 걷는다. */
export function startExternalMessages({
  pairs,
  update,
  isAllowedOrigin = createOriginCheck(env.webBaseUrl, import.meta.env.MODE),
}: ExternalDeps): () => void {
  const handleExternal = (
    message: unknown,
    sender: Browser.runtime.MessageSender,
    sendResponse: (response: unknown) => void,
  ): true | undefined => {
    if (!isAllowedOrigin(sender.origin)) return undefined
    const parsed = externalRequestSchema.safeParse(message)
    if (!parsed.success) return undefined
    const request = parsed.data

    switch (request.type) {
      case 'ping': {
        // 서버를 부르지 않고 같은 처리기 안에서 답한다(FR-1·NFR-2).
        const response: PingResponse = {
          installed: true,
          protocolVersion: PROTOCOL_VERSION,
        }
        sendResponse(response)
        return undefined
      }
      case 'open-room': {
        const windowId = sender.tab?.windowId
        if (windowId === undefined) return undefined
        // 첫 `await` 전 — 결과를 기다리지 않는다(SD-10).
        void pairs
          .handOff({
            roomId: request.roomId,
            ottUrl: request.ottUrl,
            windowId,
            fromTabId: sender.tab?.id,
          })
          .catch(() => {})
        // 웹은 기다리지 않는다 — 응답하지 않는다(계약 4-3).
        return undefined
      }
      case 'request-update':
        update.request(sendResponse)
        return true
    }
  }

  browser.runtime.onMessageExternal.addListener(handleExternal)
  return () => browser.runtime.onMessageExternal.removeListener(handleExternal)
}
