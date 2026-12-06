import { z } from 'zod'
import { cowatchExtensionId } from '@/lib/cowatch-extension'

/**
 * 같이보기 확장 업데이트 요청과 크롬 웹 스토어 주소 — 설치 안내 화면이 쓰는 확장 쪽 조각.
 *
 * 확인(`ping`)·넘김(`open-room`)은 `cowatch-extension.ts`가 맡고, 여기는 업데이트 요청
 * (`request-update`) 하나만 보낸다. 요청은 「지금 업데이트」 클릭에서만 보낸다.
 *
 * `@types/chrome`을 들이지 않고, 쓰는 조각의 최소 타입만 여기 둔다.
 */

/** 설치 안내가 보이는 동안 확장을 다시 확인하는 간격(LD-2). */
export const CHECK_INTERVAL_MS = 1_000

/**
 * 업데이트를 요청한 뒤 새 규약을 기다리는 상한(LD-3).
 *
 * 🔴 임시 값이다. 스토어 등재(FDH-17) 뒤 실제 업데이트 시간을 재서 바꾼다.
 */
export const UPDATE_WAIT_MS = 15_000

/**
 * `update_available` 새 버전을 받아 확장이 다시 켜짐 · `no_update` 새 버전 없음 ·
 * `throttled` 크롬이 확인을 미룸 · `unreachable` 요청이 확장에 닿지 않았거나 답을 알아들을 수 없음
 */
export type UpdateResult =
  'update_available' | 'no_update' | 'throttled' | 'unreachable'

/** 확장의 업데이트 응답 — 모르는 필드는 무시한다(SD-8). */
const updateResponseSchema = z.object({
  status: z.enum(['update_available', 'no_update', 'throttled']),
})

interface ChromeRuntime {
  sendMessage?: (
    extensionId: string,
    message: unknown,
    callback: (response: unknown) => void,
  ) => void
  lastError?: { message?: string }
}

function chromeRuntime(): ChromeRuntime | undefined {
  return (window as unknown as { chrome?: { runtime?: ChromeRuntime } }).chrome
    ?.runtime
}

/**
 * 확장에 업데이트를 요청하고 그 답을 돌려준다.
 *
 * 런타임이나 확장 ID가 없거나, 콜백에 오류가 있거나, 보내기가 던지거나, 답의 모양이 다르면
 * `unreachable`이다. 자기 대기 상한은 두지 않는다 — 기다림은 부른 쪽이 {@link UPDATE_WAIT_MS}로 끊는다.
 */
export function requestUpdate(): Promise<UpdateResult> {
  const runtime = chromeRuntime()
  const extensionId = cowatchExtensionId()
  if (runtime?.sendMessage === undefined || extensionId === '') {
    return Promise.resolve('unreachable')
  }
  const sendMessage = runtime.sendMessage

  return new Promise((resolve) => {
    try {
      sendMessage(extensionId, { type: 'request-update' }, (response) => {
        // 콜백 안에서만 읽히는 값이다 — 확장이 없거나 받지 않으면 여기 오류가 실린다.
        if (chromeRuntime()?.lastError !== undefined) {
          resolve('unreachable')
          return
        }
        const parsed = updateResponseSchema.safeParse(response)
        resolve(parsed.success ? parsed.data.status : 'unreachable')
      })
    } catch {
      resolve('unreachable')
    }
  })
}

/** 크롬 웹 스토어의 확장 상세 주소 — 확장 ID로 조립한다(LD-7). ID가 비었으면 null. */
export function storeUrl(): string | null {
  const extensionId = cowatchExtensionId()
  return extensionId === ''
    ? null
    : `https://chromewebstore.google.com/detail/${extensionId}`
}
