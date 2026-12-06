import { browser } from 'wxt/browser'
import { isAnyPanelOpen, onPanelOpenChange } from '@/lib/panel-presence'
import {
  requestUpdateResponseSchema,
  type RequestUpdateResponse,
} from '@/schemas/messages'

/**
 * 업데이트 요청과 도착(SPEC-FDH-234-ext-handoff §2 「업데이트 요청」 · FR-10 · SD-12 · ARCH §9 ②).
 *
 * - `request-update`: `chrome.runtime.requestUpdateCheck()`의 `status`를 그대로 답한다. 진행 중이면
 *   다시 부르지 않고 같은 결과를 함께 받는다
 * - `onUpdateAvailable`: 웹이 요청한 업데이트(60초 안)이거나 열린 패널이 없으면 곧바로 `reload()`.
 *   패널로 보는 중이면 미루고, 패널이 모두 닫히는 순간 `reload()`(SD-12)
 * - 「요청한 업데이트」·「미룬 업데이트」는 메모리에만 둔다(§5)
 */

/** 웹이 요청한 업데이트로 기억하는 시간. 웹 대기 상한(LD-3 🔴 15초)보다 넉넉하다. */
export const UPDATE_REQUEST_WINDOW_MS = 60_000

type UpdateStatus = RequestUpdateResponse['status']

export interface UpdateHandling {
  /** `request-update` 하나를 처리하고 `respond`로 답한다. */
  request(respond: (response: RequestUpdateResponse) => void): void
  stop(): void
}

const updateStatusSchema = requestUpdateResponseSchema.shape.status

/**
 * `onUpdateAvailable` 처리기를 **동기로** 건다 — 서비스 워커 최상위에서 불려야 잠든 워커를 깨운
 * 이벤트를 놓치지 않는다. 돌려준 `stop()`은 시험에서 처리기를 걷는 데 쓴다.
 */
export function startUpdateHandling(): UpdateHandling {
  let requestedUntil = 0
  let deferred = false
  let reloaded = false
  let inFlight: Promise<UpdateStatus> | null = null
  let stopWatchingPanels: (() => void) | null = null

  function reload(): void {
    if (reloaded) return
    reloaded = true
    stopWatchingPanels?.()
    browser.runtime.reload()
  }

  async function check(): Promise<UpdateStatus> {
    try {
      const result = await browser.runtime.requestUpdateCheck()
      const status = updateStatusSchema.parse(result.status)
      if (status === 'update_available') {
        requestedUntil = Date.now() + UPDATE_REQUEST_WINDOW_MS
      }
      return status
    } catch (error) {
      console.warn('[yris] 업데이트 확인 실패', error)
      return 'no_update'
    }
  }

  function request(respond: (response: RequestUpdateResponse) => void): void {
    if (deferred) {
      // 받아 둔 새 버전이 있다 — 확인 없이 답하고, 답이 나간 뒤 다시 켠다.
      respond({ status: 'update_available' })
      reload()
      return
    }
    inFlight ??= check().finally(() => {
      inFlight = null
    })
    void inFlight.then((status) => respond({ status }))
  }

  async function reloadIfNoPanel(): Promise<void> {
    if (!(await isAnyPanelOpen())) reload()
  }

  async function handleUpdateAvailable(): Promise<void> {
    if (Date.now() < requestedUntil || !(await isAnyPanelOpen())) {
      reload()
      return
    }
    // 패널로 보는 중이고 요청도 없었다 — 패널을 다 닫을 때까지 옛 버전으로 둔다(SD-12).
    if (deferred) return
    deferred = true
    stopWatchingPanels = onPanelOpenChange(() => {
      void reloadIfNoPanel()
    })
  }

  const handleUpdateAvailableEvent = () => {
    void handleUpdateAvailable()
  }

  browser.runtime.onUpdateAvailable.addListener(handleUpdateAvailableEvent)
  return {
    request,
    stop() {
      browser.runtime.onUpdateAvailable.removeListener(
        handleUpdateAvailableEvent,
      )
      stopWatchingPanels?.()
    },
  }
}
