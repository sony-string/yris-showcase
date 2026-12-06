import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  connectPanelPresence,
  isAnyPanelOpen,
  isPanelOpen,
  onPanelOpenChange,
  startPanelPresence,
} from '@/lib/panel-presence'
import { restartBackground } from '@/test/fake-chrome'

let stopBackground: () => void

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
  stopBackground = startPanelPresence()
})

afterEach(() => {
  stopBackground()
  vi.useRealTimers()
})

async function settle(ms = 10): Promise<void> {
  await vi.advanceTimersByTimeAsync(ms)
}

describe('panel presence', () => {
  it('창 7에서 패널을 열고 닫으면 isPanelOpen(7)이 true → false이고 구독자는 2회 불린다 — #64', async () => {
    const listener = vi.fn()
    onPanelOpenChange(listener)

    const closePanel = connectPanelPresence(7)
    await settle()
    expect(isPanelOpen(7)).toBe(true)

    closePanel()
    await settle()

    expect(isPanelOpen(7)).toBe(false)
    expect(listener.mock.calls).toEqual([
      [7, true],
      [7, false],
    ])
  })

  it('패널이 열린 채 서비스 워커가 다시 뜨면 패널이 포트를 다시 열어 isPanelOpen이 true다 — #65', async () => {
    const closePanel = connectPanelPresence(7)
    await settle()

    restartBackground()
    stopBackground = startPanelPresence()
    expect(isPanelOpen(7)).toBe(false)
    await settle(200)

    expect(isPanelOpen(7)).toBe(true)
    closePanel()
  })

  it('패널이 없으면 1초를 기다린 뒤 false다 — #92', async () => {
    const answer = isAnyPanelOpen()
    await settle(1_000)

    await expect(answer).resolves.toBe(false)
  })

  it('창 7 패널이 열려 있으면 true다 — #92', async () => {
    const closePanel = connectPanelPresence(7)
    await settle()

    await expect(isAnyPanelOpen()).resolves.toBe(true)
    closePanel()
  })

  it('워커가 뜬 지 0.5초에 포트가 오면 기다렸다가 true다 — #92', async () => {
    const answer = isAnyPanelOpen()
    await settle(500)

    const closePanel = connectPanelPresence(7)
    await settle()

    await expect(answer).resolves.toBe(true)
    closePanel()
  })
})
