import { COUPANG_PLAY_MIN_PROTOCOL_VERSION } from '@/lib/cowatch-extension'

/**
 * 목 dev의 가짜 같이보기 확장 — 확장 없이 참여·방 만들기 흐름을 끝까지 볼 수 있게 한다.
 *
 * 확인에는 지금 확장의 규약(쿠팡플레이까지 아는 4)으로, 업데이트 요청에는 「새 버전 없음」으로 답한다. 늘 규약이
 * 맞으므로 dev에서 설치 안내는 곧 설치 확인 화면이 된다(TVING·쿠팡플레이 방도).
 *
 * 확장 런타임이 이미 있으면(실제 확장이 깔린 크롬, E2E가 심은 가짜) 물러난다. 지원 브라우저 판별 정보는
 * 건드리지 않는다 — 판별은 브라우저 그대로다.
 */
export function installFakeCowatchExtension(): void {
  const target = window as unknown as {
    chrome?: { runtime?: { sendMessage?: unknown } }
  }
  if (target.chrome?.runtime?.sendMessage !== undefined) return

  target.chrome = {
    ...target.chrome,
    runtime: {
      sendMessage: (
        _extensionId: string,
        message: { type?: string; roomId?: string },
        callback?: (response: unknown) => void,
      ) => {
        if (message.type === 'ping') {
          setTimeout(
            () =>
              callback?.({
                installed: true,
                protocolVersion: COUPANG_PLAY_MIN_PROTOCOL_VERSION,
              }),
            50,
          )
          return
        }
        if (message.type === 'request-update') {
          setTimeout(() => callback?.({ status: 'no_update' }), 50)
          return
        }
        if (message.type === 'open-room') {
          console.info('[yris:fake-extension] open-room', message.roomId)
        }
        callback?.(undefined)
      },
    },
  }
}
