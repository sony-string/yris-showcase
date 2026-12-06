import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import {
  createOriginCheck,
  startExternalMessages,
} from '@/lib/handoff/external'
import { registerHandoff } from '@/lib/handoff/register-handoff'
import { startRoomPairs } from '@/lib/handoff/room-pairs'
import { startUpdateHandling } from '@/lib/handoff/update'
import {
  WEB_ORIGIN,
  installHandoffChrome,
  readPairs,
  seedPairs,
  webSender,
  type HandoffChrome,
} from '@/test/fake-handoff'

const NETFLIX_URL = 'https://www.netflix.com/watch/81234567'

let chrome: HandoffChrome
let stop: () => void

beforeEach(() => {
  chrome = installHandoffChrome()
  stop = registerHandoff()
})

afterEach(() => stop())

/** 대기열(스토리지·탭 호출)이 끝날 때까지 흘린다. */
async function settle(): Promise<void> {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0))
}

function openRoom(roomId: string, ottUrl: string | null, sender = webSender()) {
  return chrome.sendExternal({ type: 'open-room', roomId, ottUrl }, sender)
}

const EMPTY_PAIRS = {
  byTab: undefined,
  handoffs: undefined,
  reverts: undefined,
}

const panelPathOf = (tabId: number) => `sidepanel.html?tabId=${tabId}`

describe('ping', () => {
  it('허용 출처의 ping에 같은 처리기 안에서 설치됨과 규약 3(TVING을 앎)으로 답하고 서버를 부르지 않는다 — #1 · FDH-409 #63', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')

    const outcome = chrome.sendExternal({ type: 'ping' }, webSender())

    expect(outcome.syncResponses).toBe(1)
    expect(outcome.responses).toEqual([{ installed: true, protocolVersion: 4 }])
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('남의 출처가 보낸 ping·open-room에는 응답이 없고 패널·탭·저장이 그대로다 — #2', async () => {
    const evil = webSender({ origin: 'https://evil.example' })

    const ping = chrome.sendExternal({ type: 'ping' }, evil)
    const open = openRoom('R', NETFLIX_URL, evil)
    await settle()

    for (const outcome of [ping, open]) {
      expect(outcome.responses).toEqual([])
      expect(outcome.keptOpen).toBe(false)
    }
    expect(chrome.sidePanelOpen).not.toHaveBeenCalled()
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    expect(await readPairs()).toEqual(EMPTY_PAIRS)
  })

  it('개발 빌드는 localhost의 모든 포트에 답하고, 운영 빌드는 같은 출처에 답하지 않는다 — #3', () => {
    stop()
    const pairs = startRoomPairs()
    const update = startUpdateHandling()
    const devStop = startExternalMessages({
      pairs,
      update,
      isAllowedOrigin: createOriginCheck(WEB_ORIGIN, 'development'),
    })
    const devOutcomes = [WEB_ORIGIN, 'http://localhost:4173'].map((origin) =>
      chrome.sendExternal({ type: 'ping' }, webSender({ origin })),
    )
    devStop()
    const prodStop = startExternalMessages({
      pairs,
      update,
      isAllowedOrigin: createOriginCheck('https://yris.live', 'production'),
    })
    const prodLocal = chrome.sendExternal(
      { type: 'ping' },
      webSender({ origin: WEB_ORIGIN }),
    )
    const prodWeb = chrome.sendExternal(
      { type: 'ping' },
      webSender({ origin: 'https://yris.live' }),
    )
    stop = () => {
      prodStop()
      update.stop()
      pairs.stop()
    }

    expect(devOutcomes.map((outcome) => outcome.syncResponses)).toEqual([1, 1])
    expect(prodLocal.responses).toEqual([])
    expect(prodWeb.syncResponses).toBe(1)
  })

  it('모르는 종류 open-chat에는 응답이 없고 상태가 그대로다 — #4', async () => {
    const outcome = chrome.sendExternal(
      { type: 'open-chat', roomId: 'R' },
      webSender(),
    )
    await settle()

    expect(outcome.responses).toEqual([])
    expect(outcome.keptOpen).toBe(false)
    expect(chrome.sidePanelOpen).not.toHaveBeenCalled()
    expect(await readPairs()).toEqual(EMPTY_PAIRS)
  })
})

describe('open-room', () => {
  it('roomId 없는 open-room은 패널도 탭도 열지 않는다 — #5', async () => {
    chrome.sendExternal({ type: 'open-room', ottUrl: NETFLIX_URL }, webSender())
    await settle()

    expect(chrome.sidePanelOpen).not.toHaveBeenCalled()
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    expect(await readPairs()).toEqual(EMPTY_PAIRS)
  })

  it('넘김은 처리기가 돌아오기 전에 짝 읽기와 예비 탭 만들기를 시작하고, 그 탭에만 패널을 켜고 연다 — #6', async () => {
    const storageGet = vi.spyOn(fakeBrowser.storage.session, 'get')

    openRoom('R', NETFLIX_URL)

    // 처리기가 돌아온 순간 — 아직 마이크로태스크 하나도 흐르지 않았다.
    expect(storageGet).toHaveBeenCalledTimes(1)
    expect(chrome.tabsCreate).toHaveBeenCalledTimes(1)
    await settle()
    const [tab] = chrome.allTabs()
    expect(chrome.panelPath(tab?.id ?? -1)).toBe(panelPathOf(tab?.id ?? -1))
    // 대역은 크롬처럼 클릭 활성화 밖의 `sidePanel.open`을 거절한다 — 열렸다면 활성화 안이다.
    expect(chrome.openPanelTabs()).toEqual([tab?.id])
  })

  it('패널 열기가 동기로 던져도 경고만 남기고 짝 기록·탭은 처리한다 — §2 방 넘겨받기', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    chrome.sidePanelOpen.mockImplementation(() => {
      throw new Error(
        'sidePanel.open may only be called in response to a user gesture',
      )
    })

    openRoom('R', NETFLIX_URL)
    await settle()

    expect(warn).toHaveBeenCalledTimes(1)
    const [tab] = chrome.allTabs()
    expect(chrome.allTabs()).toHaveLength(1)
    expect((await readPairs()).handoffs?.[String(tab?.id)]?.roomId).toBe('R')
  })

  it('짝이 없으면 창 1에 탭 하나를 열어 앞으로 가져오고 byTab·handoffs를 쓴다 — #7', async () => {
    openRoom('R', NETFLIX_URL)
    await settle()

    const tabs = chrome.allTabs()
    expect(tabs).toHaveLength(1)
    const [tab] = tabs
    expect(tab).toMatchObject({ windowId: 1, url: NETFLIX_URL })
    expect(chrome.activeTab(1)).toBe(tab?.id)
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ [String(tab?.id)]: 'R' })
    expect(pairs.handoffs).toEqual({
      [String(tab?.id)]: {
        roomId: 'R',
        at: expect.any(Number),
        needsTab: false,
        // 보낸 웹 탭 — 「로그인」으로 패널이 연 탭이면 패널이 들어간 뒤 닫는다.
        fromTabId: 3,
      },
    })
  })

  it('ottUrl이 TVING 재생 화면이면 예비 탭을 그 주소로 열고 needsTab은 거짓이다 — FDH-409 #18', async () => {
    const tvingUrl = 'https://www.tving.com/player/E003278306'

    openRoom('R', tvingUrl)
    await settle()

    const [tab] = chrome.allTabs()
    expect(tab).toMatchObject({ windowId: 1, url: tvingUrl })
    expect((await readPairs()).handoffs?.[String(tab?.id)]?.needsTab).toBe(
      false,
    )
  })

  it('ottUrl이 TVING 영화 재생 화면(/player/M…)이어도 예비 탭을 그 주소로 열고 needsTab은 거짓이다 — FDH-409 #86', async () => {
    const movieUrl = 'https://www.tving.com/player/M000369589'

    openRoom('R', movieUrl)
    await settle()

    const [tab] = chrome.allTabs()
    expect(tab).toMatchObject({ windowId: 1, url: movieUrl })
    expect((await readPairs()).handoffs?.[String(tab?.id)]?.needsTab).toBe(
      false,
    )
  })

  it('open-room에는 응답하지 않는다 — #8', async () => {
    const outcome = openRoom('R', NETFLIX_URL)
    await settle()

    expect(outcome.responses).toEqual([])
    expect(outcome.keptOpen).toBe(false)
  })

  it('짝 탭 7이 있으면 같은 R을 다시 받아도 예비 탭은 닫고 탭 7에 패널을 열어 탭 7·창을 앞으로, 주소는 그대로, at은 새 값이다 — #9', async () => {
    chrome.addTab(3, {
      windowId: 1,
      url: `${WEB_ORIGIN}/cowatch`,
      active: true,
    })
    chrome.addTab(7, { windowId: 1, url: 'https://www.netflix.com/watch/1' })
    await seedPairs({
      byTab: { '7': 'R' },
      handoffs: { '7': { roomId: 'R', at: Date.now(), needsTab: false } },
    })
    const before = (await readPairs()).handoffs?.['7']?.at ?? 0

    openRoom('R', NETFLIX_URL)
    await settle()

    expect(chrome.allTabs().map((tab) => tab.id)).toEqual([3, 7])
    expect(chrome.openPanelTabs()).toEqual([7])
    expect(chrome.activeTab(1)).toBe(7)
    expect(chrome.windowsUpdate).toHaveBeenCalledWith(1, { focused: true })
    expect(chrome.tab(7)?.url).toBe('https://www.netflix.com/watch/1')
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '7': 'R' })
    expect(pairs.handoffs?.['7']?.at).toBeGreaterThan(before)
  })

  it('웹이 클릭 없이(활성화 없음) 같은 R을 보내도 짝 탭 7을 그대로 쓰고, 패널 열기 거절은 경고만 남기며 넘김 기록을 새로 쓴다', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    chrome.addTab(3, {
      windowId: 1,
      url: `${WEB_ORIGIN}/cowatch`,
      active: true,
    })
    chrome.addTab(7, { windowId: 1, url: 'https://www.netflix.com/watch/1' })
    await seedPairs({
      byTab: { '7': 'R' },
      handoffs: { '7': { roomId: 'R', at: Date.now(), needsTab: false } },
    })
    const before = (await readPairs()).handoffs?.['7']?.at ?? 0

    chrome.sendExternal(
      { type: 'open-room', roomId: 'R', ottUrl: NETFLIX_URL },
      webSender(),
      undefined,
      { activation: false },
    )
    await settle()

    // 예비 탭은 닫혀 남은 탭은 웹 탭과 짝 탭뿐이고, 짝 탭이 앞으로 온다.
    expect(chrome.allTabs().map((tab) => tab.id)).toEqual([3, 7])
    expect(chrome.activeTab(1)).toBe(7)
    expect(chrome.tab(7)?.url).toBe('https://www.netflix.com/watch/1')
    expect(chrome.openPanelTabs()).toEqual([])
    expect(warn).toHaveBeenCalledWith(
      '[yris] 패널을 열지 못했다',
      expect.anything(),
    )
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '7': 'R' })
    expect(pairs.handoffs?.['7']?.at).toBeGreaterThan(before)
  })

  it('짝 탭 7이 창 2에 있으면 창 1의 넘김도 패널은 탭 7에 열고 탭 7과 창 2를 앞으로 가져온다 — #10', async () => {
    chrome.addTab(7, { windowId: 2 })
    await seedPairs({ byTab: { '7': 'R' } })

    openRoom('R', NETFLIX_URL, webSender({ windowId: 1 }))
    await settle()

    expect(chrome.openPanelTabs()).toEqual([7])
    expect(chrome.activeTab(2)).toBe(7)
    expect(chrome.windowsUpdate).toHaveBeenCalledWith(2, { focused: true })
    expect(chrome.allTabs().map((tab) => tab.id)).toEqual([7])
  })

  it('짝 탭 7이 이미 닫혔으면 예비 탭이 그 방 탭이 되고 남은 짝은 버린다 — #9', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    await seedPairs({
      byTab: { '7': 'R' },
      handoffs: { '7': { roomId: 'R', at: 1, needsTab: false } },
    })

    openRoom('R', NETFLIX_URL)
    await settle()

    const [tab] = chrome.allTabs()
    expect(chrome.allTabs()).toHaveLength(1)
    expect(chrome.openPanelTabs()).toEqual([tab?.id])
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ [String(tab?.id)]: 'R' })
    expect(Object.keys(pairs.handoffs ?? {})).toEqual([String(tab?.id)])
  })

  it.each([
    ['null', null],
    ['다른 호스트', 'https://evil.example/watch/1'],
    ['http', 'http://www.netflix.com/watch/1'],
  ])(
    'ottUrl이 %s이면 빈 탭을 열어 패널을 붙이고 needsTab: true로 쓴다 — #11·#12',
    async (_label, ottUrl) => {
      openRoom('R', ottUrl)
      await settle()

      const [tab] = chrome.allTabs()
      expect(chrome.allTabs()).toHaveLength(1)
      expect(tab?.url).toBe('about:blank')
      expect(chrome.openPanelTabs()).toEqual([tab?.id])
      const pairs = await readPairs()
      expect(pairs.byTab).toEqual({ [String(tab?.id)]: 'R' })
      expect(pairs.handoffs?.[String(tab?.id)]).toMatchObject({
        roomId: 'R',
        needsTab: true,
      })
    },
  )

  it('빈 탭으로 열린 R을 다시 받아도 needsTab은 그대로 true다 — #11', async () => {
    chrome.addTab(7, { windowId: 1, url: 'about:blank' })
    await seedPairs({
      byTab: { '7': 'R' },
      handoffs: { '7': { roomId: 'R', at: 1, needsTab: true } },
    })

    openRoom('R', NETFLIX_URL)
    await settle()

    expect(chrome.tab(7)?.url).toBe('about:blank')
    expect((await readPairs()).handoffs?.['7']?.needsTab).toBe(true)
  })

  it('같은 R open-room 두 건이 연달아 와도 넷플릭스 탭은 하나다 — #13', async () => {
    openRoom('R', NETFLIX_URL)
    openRoom('R', NETFLIX_URL)
    await settle()

    expect(chrome.allTabs()).toHaveLength(1)
    expect(chrome.tabsRemove).toHaveBeenCalledTimes(1)
    const [tab] = chrome.allTabs()
    expect((await readPairs()).byTab).toEqual({ [String(tab?.id)]: 'R' })
  })

  it('R 탭 7이 있는 창에서 S를 받으면 S 탭을 새로 열고 R의 짝·넘김 기록은 그대로다 — #14', async () => {
    chrome.addTab(7, { windowId: 1 })
    const handoffR = { roomId: 'R', at: 1, needsTab: false }
    await seedPairs({ byTab: { '7': 'R' }, handoffs: { '7': handoffR } })

    openRoom('S', NETFLIX_URL)
    await settle()

    const pairs = await readPairs()
    const newTabId = chrome.allTabs().find((tab) => tab.id !== 7)?.id
    expect(chrome.allTabs()).toHaveLength(2)
    expect(pairs.byTab).toEqual({ '7': 'R', [String(newTabId)]: 'S' })
    expect(pairs.handoffs?.['7']).toEqual(handoffR)
    expect(pairs.handoffs?.[String(newTabId)]?.roomId).toBe('S')
    expect(chrome.openPanelTabs()).toEqual([newTabId])
  })

  it('보낸 탭이 없는 open-room은 패널·탭·저장을 건드리지 않는다 — #15', async () => {
    const sender = webSender()
    delete sender.tab

    openRoom('R', NETFLIX_URL, sender)
    await settle()

    expect(chrome.sidePanelOpen).not.toHaveBeenCalled()
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    expect(await readPairs()).toEqual(EMPTY_PAIRS)
  })
})

describe('모르는 필드 — SD-8', () => {
  it('모르는 필드가 붙은 open-room도 패널을 열고 탭을 열어 짝을 기록한다', async () => {
    chrome.sendExternal(
      { type: 'open-room', roomId: 'R', ottUrl: NETFLIX_URL, from: 'lobby' },
      webSender(),
    )
    await settle()

    const [tab] = chrome.allTabs()
    expect(chrome.allTabs()).toHaveLength(1)
    expect(chrome.openPanelTabs()).toEqual([tab?.id])
    const pairs = await readPairs()
    expect(pairs.handoffs?.[String(tab?.id)]).toMatchObject({
      roomId: 'R',
      needsTab: false,
    })
    expect(Object.values(pairs.byTab ?? {})).toEqual(['R'])
  })

  it('모르는 필드가 붙은 ping·request-update에도 같은 답을 한다', async () => {
    const ping = chrome.sendExternal(
      { type: 'ping', webProtocolVersion: 2 },
      webSender(),
    )
    const update = chrome.sendExternal(
      { type: 'request-update', reason: 'update' },
      webSender(),
    )
    await settle()

    expect(ping.syncResponses).toBe(1)
    expect(ping.responses).toEqual([{ installed: true, protocolVersion: 4 }])
    expect(update.keptOpen).toBe(true)
    expect(update.responses).toEqual([{ status: 'no_update' }])
  })
})
