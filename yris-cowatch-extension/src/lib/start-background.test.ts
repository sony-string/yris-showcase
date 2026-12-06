import { describe, expect, it } from 'vitest'
import { startBackground } from '@/lib/start-background'
import {
  clickAction,
  openPanel,
  setPanelBehavior,
  setPanelOptions,
} from '@/test/fake-chrome'

describe('startBackground', () => {
  it('서비스 워커가 뜨면 툴바 아이콘으로 패널을 열게 1회 설정한다 — #4', () => {
    startBackground()

    expect(setPanelBehavior).toHaveBeenCalledTimes(1)
    expect(setPanelBehavior).toHaveBeenCalledWith({
      openPanelOnActionClick: true,
    })
  })

  it('패널을 켜지 않은 탭 5에서 아이콘을 누르면 그 탭에만 패널을 켜고 연다', () => {
    const stop = startBackground()

    clickAction(5)

    expect(setPanelOptions).toHaveBeenCalledWith({
      tabId: 5,
      path: 'sidepanel.html?tabId=5',
      enabled: true,
    })
    expect(openPanel).toHaveBeenCalledWith({ tabId: 5 })
    // 켜기를 기다리지 않고 같은 처리기 안에서 연다 — 기다리면 클릭 활성화가 끊긴다.
    expect(setPanelOptions.mock.invocationCallOrder[0]).toBeLessThan(
      openPanel.mock.invocationCallOrder[0] ?? -1,
    )

    stop()
    clickAction(6)
    expect(openPanel).toHaveBeenCalledTimes(1)
  })
})
