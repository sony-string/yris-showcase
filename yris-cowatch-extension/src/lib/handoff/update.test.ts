import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { registerHandoff } from '@/lib/handoff/register-handoff'
import { connectPanelPresence, startPanelPresence } from '@/lib/panel-presence'
import {
  installHandoffChrome,
  webSender,
  type HandoffChrome,
} from '@/test/fake-handoff'

let chrome: HandoffChrome
let stopHandoff: () => void
let stopPresence: () => void

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  chrome = installHandoffChrome()
  stopPresence = startPanelPresence()
  stopHandoff = registerHandoff()
})

afterEach(() => {
  stopHandoff()
  stopPresence()
  vi.useRealTimers()
})

async function settle(ms = 10): Promise<void> {
  await vi.advanceTimersByTimeAsync(ms)
}

function requestUpdate(onResponse?: (response: unknown) => void) {
  return chrome.sendExternal(
    { type: 'request-update' },
    webSender(),
    onResponse,
  )
}

/** 새 버전을 받았다는 크롬 알림. */
async function updateArrives(): Promise<void> {
  await fakeBrowser.runtime.onUpdateAvailable.trigger({ version: '0.2.0' })
  await settle()
}

/** 패널을 연 창 하나 — 돌려준 함수로 닫는다. */
async function openPanel(windowId = 1): Promise<() => void> {
  const close = connectPanelPresence(windowId)
  await settle()
  return close
}

describe('request-update', () => {
  it('requestUpdateCheck가 update_available이면 그대로 답한다 — #16', async () => {
    chrome.requestUpdateCheck.mockResolvedValue({ status: 'update_available' })

    const outcome = requestUpdate()
    await settle()

    expect(outcome.keptOpen).toBe(true)
    expect(outcome.responses).toEqual([{ status: 'update_available' }])
  })

  it.each(['no_update', 'throttled'])(
    '%s도 그 값 그대로 답한다 — #17',
    async (status) => {
      chrome.requestUpdateCheck.mockResolvedValue({ status })

      const outcome = requestUpdate()
      await settle()

      expect(outcome.responses).toEqual([{ status }])
    },
  )

  it('확인이 예외를 던지면 no_update로 답하고 console.warn을 1회 남긴다 — #18', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    chrome.requestUpdateCheck.mockRejectedValue(new Error('unpacked'))

    const outcome = requestUpdate()
    await settle()

    expect(outcome.responses).toEqual([{ status: 'no_update' }])
    expect(warn).toHaveBeenCalledTimes(1)
  })

  it('두 요청이 겹치면 확인은 1회이고 둘 다 같은 답을 받는다 — #19', async () => {
    let resolveCheck: (value: { status: string }) => void = () => {}
    chrome.requestUpdateCheck.mockReturnValue(
      new Promise((resolve) => (resolveCheck = resolve)),
    )

    const first = requestUpdate()
    const second = requestUpdate()
    resolveCheck({ status: 'throttled' })
    await settle()

    expect(chrome.requestUpdateCheck).toHaveBeenCalledTimes(1)
    expect(first.responses).toEqual([{ status: 'throttled' }])
    expect(second.responses).toEqual([{ status: 'throttled' }])
  })
})

describe('onUpdateAvailable', () => {
  it('요청 30초 뒤 새 버전이 오면 패널이 열려 있어도 reload를 1회 부른다 — #20', async () => {
    await openPanel()
    chrome.requestUpdateCheck.mockResolvedValue({ status: 'update_available' })
    requestUpdate()
    await settle()

    await settle(30_000)
    await updateArrives()

    expect(chrome.reload).toHaveBeenCalledTimes(1)
  })

  it('요청 없이 와도 열린 패널이 없으면 reload를 1회 부른다 — #21', async () => {
    await updateArrives()
    // 워커가 뜬 지 1초 안에는 패널 포트를 기다린다(ext-shell isAnyPanelOpen).
    await settle(1_000)

    expect(chrome.reload).toHaveBeenCalledTimes(1)
  })

  it('요청 없이 패널로 보는 중이면 미루고, 패널이 닫혀 열린 패널이 없어지면 1회 부른다 — #22', async () => {
    const closePanel = await openPanel()

    await updateArrives()
    await settle(2_000)
    expect(chrome.reload).not.toHaveBeenCalled()

    closePanel()
    await settle()

    expect(chrome.reload).toHaveBeenCalledTimes(1)
  })

  it('미룬 상태에서 request-update가 오면 확인 없이 update_available로 답한 뒤 reload한다 — #23', async () => {
    await openPanel()
    await updateArrives()
    const order: string[] = []
    chrome.reload.mockImplementation(() => order.push('reload'))

    const outcome = requestUpdate((response) =>
      order.push(`response:${JSON.stringify(response)}`),
    )
    await settle()

    expect(chrome.requestUpdateCheck).not.toHaveBeenCalled()
    expect(outcome.responses).toEqual([{ status: 'update_available' }])
    expect(order).toEqual(['response:{"status":"update_available"}', 'reload'])
  })

  it('요청 61초 뒤 도착하면 요청 기억이 지나 패널이 열려 있는 동안 미룬다 — #24', async () => {
    await openPanel()
    chrome.requestUpdateCheck.mockResolvedValue({ status: 'update_available' })
    requestUpdate()
    await settle()

    await settle(61_000)
    await updateArrives()

    expect(chrome.reload).not.toHaveBeenCalled()
  })
})
