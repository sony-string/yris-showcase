import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { startRoomPairs } from '@/lib/handoff/room-pairs'
import {
  netflixTabSender,
  panelSender,
  sendMessageFrom,
} from '@/test/fake-chrome'
import {
  installHandoffChrome,
  readPairs,
  seedPairs,
  type HandoffChrome,
} from '@/test/fake-handoff'

const EPISODE_URL = 'https://www.netflix.com/watch/81234567'

let chrome: HandoffChrome
let stop: () => void

beforeEach(() => {
  chrome = installHandoffChrome()
  const pairs = startRoomPairs()
  stop = () => pairs.stop()
})

afterEach(() => {
  stop()
  vi.useRealTimers()
})

async function settle(): Promise<void> {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0))
}

const fromPanel = (message: unknown) => sendMessageFrom(panelSender(), message)
const fromTab = (tabId: number, message: unknown) =>
  sendMessageFrom(netflixTabSender(tabId), message)

describe('room/open-tab', () => {
  beforeEach(() => {
    chrome.addTab(3, {
      windowId: 1,
      url: 'http://localhost:5173',
      active: true,
    })
  })

  it('짝 탭 7이 있으면 주소를 바꾸고 활성 탭·포커스 창으로 만든 뒤 tabId 7로 답한다 — #25', async () => {
    chrome.addTab(7, { windowId: 1 })
    await seedPairs({ byTab: { '7': 'R' } })

    const outcome = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: EPISODE_URL,
    })

    expect(outcome.response).toEqual({ tabId: 7 })
    expect(chrome.tab(7)?.url).toBe(EPISODE_URL)
    expect(chrome.activeTab(1)).toBe(7)
    expect(chrome.windowsUpdate).toHaveBeenCalledWith(1, { focused: true })
  })

  it('탭 7이 이미 그 주소여도 주소를 1회 다시 넣어 새로 읽게 한다 — #26', async () => {
    chrome.addTab(7, { windowId: 1, url: EPISODE_URL })
    await seedPairs({ byTab: { '7': 'R' } })

    const outcome = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: EPISODE_URL,
    })

    expect(outcome.response).toEqual({ tabId: 7 })
    expect(chrome.tabsUpdate).toHaveBeenCalledTimes(1)
    expect(chrome.tabsUpdate).toHaveBeenCalledWith(7, {
      url: EPISODE_URL,
      active: true,
    })
  })

  it('빈 채로 열린 짝 탭 7(needsTab)은 그 탭의 주소를 바꾸고 needsTab만 false로 바꾼다 — #27', async () => {
    chrome.addTab(7, { windowId: 2, url: 'about:blank' })
    await seedPairs({
      byTab: { '7': 'R' },
      handoffs: { '7': { roomId: 'R', at: 1000, needsTab: true } },
    })

    const outcome = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: EPISODE_URL,
    })

    expect(outcome.response).toEqual({ tabId: 7 })
    expect(chrome.tab(7)?.url).toBe(EPISODE_URL)
    expect(chrome.activeTab(2)).toBe(7)
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '7': 'R' })
    expect(pairs.handoffs?.['7']).toEqual({
      roomId: 'R',
      at: 1000,
      needsTab: false,
    })
  })

  it('짝 탭이 없으면 탭을 열지 않고 null로 답한다 — #28', async () => {
    const outcome = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: EPISODE_URL,
    })

    expect(outcome).toEqual({ responded: true, response: null })
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
  })

  it('넷플릭스 주소가 아니면 invalid-url로 답하고 탭을 건드리지 않는다 — #29', async () => {
    chrome.addTab(7, { windowId: 1 })
    await seedPairs({ byTab: { '7': 'R' } })

    const outcome = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: 'https://evil.example/',
    })

    expect(outcome.response).toEqual({ error: 'invalid-url' })
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
  })
})

describe('room/tab · room/current · room/forget', () => {
  it('짝 R=7이면 tabId 7, 짝이 없으면 null로 답한다 — #30', async () => {
    await seedPairs({ byTab: { '7': 'R' } })

    const paired = await fromPanel({ type: 'room/tab', roomId: 'R' })
    const unpaired = await fromPanel({ type: 'room/tab', roomId: 'S' })

    expect(paired.response).toEqual({ tabId: 7 })
    expect(unpaired).toEqual({ responded: true, response: null })
  })

  it('탭 7의 짝이 R이면 R, 짝 없는 탭 8이면 null이다 — #31', async () => {
    await seedPairs({ byTab: { '7': 'R' } })

    const answers = await Promise.all(
      [7, 8].map((tabId) => fromPanel({ type: 'room/current', tabId })),
    )

    expect(answers.map((answer) => answer.response)).toEqual(['R', null])
  })

  it('R을 잊으면 두 짝 기록에서 R 항목만 지우고 S는 둔다 — #32', async () => {
    await seedPairs({
      byTab: { '7': 'R', '8': 'S' },
      handoffs: {
        '7': { roomId: 'R', at: 1, needsTab: false },
        '8': { roomId: 'S', at: 2, needsTab: false },
      },
    })

    const outcome = await fromPanel({ type: 'room/forget', roomId: 'R' })
    await settle()

    expect(outcome.responded).toBe(false)
    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '8': 'S' })
    expect(pairs.handoffs).toEqual({
      '8': { roomId: 'S', at: 2, needsTab: false },
    })
  })
})

describe('탭 이벤트', () => {
  it('탭 7이 닫히면 byTab·handoffs의 7을 지우고 탭 8은 둔다 — #33', async () => {
    chrome.addTab(7, { windowId: 1 })
    const other = { roomId: 'S', at: 2, needsTab: false }
    await seedPairs({
      byTab: { '7': 'R', '8': 'S' },
      handoffs: { '7': { roomId: 'R', at: 1, needsTab: false }, '8': other },
    })

    chrome.closeTab(7)
    await settle()

    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '8': 'S' })
    expect(pairs.handoffs).toEqual({ '8': other })
  })

  it('tabs.onReplaced 9 ← 7이면 짝 R과 넘김 기록이 탭 9로 옮긴다 — #34', async () => {
    chrome.addTab(7, { windowId: 1 })
    const handoff = { roomId: 'R', at: 1, needsTab: false }
    await seedPairs({ byTab: { '7': 'R' }, handoffs: { '7': handoff } })

    chrome.replaceTab(9, 7)
    await settle()

    const pairs = await readPairs()
    expect(pairs.byTab).toEqual({ '9': 'R' })
    expect(pairs.handoffs).toEqual({ '9': handoff })
  })
})

describe('tab/revert', () => {
  beforeEach(async () => {
    chrome.addTab(3, {
      windowId: 1,
      url: 'http://localhost:5173',
      active: true,
    })
    chrome.addTab(7, {
      windowId: 1,
      url: 'https://www.netflix.com/watch/99999999',
    })
    await seedPairs({ byTab: { '7': 'R' } })
  })

  async function revert(videoId: string, tabId = 7) {
    const outcome = await fromTab(tabId, { type: 'tab/revert', videoId })
    await settle()
    return outcome
  }

  it('짝 탭 7이 되돌림을 보내면 그 번호의 재생 화면으로 바꾸고 활성 탭은 그대로 두며 기록을 남긴다 — #35', async () => {
    const outcome = await revert('81234567')

    expect(outcome.responded).toBe(false)
    expect(chrome.tab(7)?.url).toBe(EPISODE_URL)
    expect(chrome.activeTab(1)).toBe(3)
    expect((await readPairs()).reverts).toEqual({
      '7': { videoId: '81234567', at: expect.any(Number) },
    })
  })

  it('짝 없는 넷플릭스 탭의 되돌림은 아무것도 하지 않는다 — #36', async () => {
    chrome.addTab(8, { windowId: 1 })

    await revert('81234567', 8)

    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
    expect((await readPairs()).reverts).toBeUndefined()
  })

  it.each([
    ['문자', 'abc'],
    ['21자리', '1'.repeat(21)],
  ])('영상 번호가 %s이면 아무것도 하지 않는다 — #37', async (_label, id) => {
    await revert(id)

    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
  })

  it('같은 탭·같은 번호는 30초 뒤엔 거르고 61초 뒤엔 다시 바꾼다 — #38', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    const start = Date.now()
    await revert('81234567')

    vi.setSystemTime(start + 30_000)
    await revert('81234567')
    expect(chrome.tabsUpdate).toHaveBeenCalledTimes(1)

    vi.setSystemTime(start + 61_000)
    await revert('81234567')
    expect(chrome.tabsUpdate).toHaveBeenCalledTimes(2)
  })

  it('30초 뒤라도 다른 번호면 다시 바꾼다 — #38', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    const start = Date.now()
    await revert('81234567')

    vi.setSystemTime(start + 30_000)
    await revert('81234568')

    expect(chrome.tabsUpdate).toHaveBeenCalledTimes(2)
    expect(chrome.tab(7)?.url).toBe('https://www.netflix.com/watch/81234568')
  })

  it('되돌린 탭 7이 닫히면 reverts의 7을 지운다 — #39', async () => {
    await revert('81234567')

    chrome.closeTab(7)
    await settle()

    expect((await readPairs()).reverts).toEqual({})
  })
})

describe('보낸 쪽 검사', () => {
  it('탭 스크립트의 room/open-tab과 패널의 tab/revert는 응답도 처리도 하지 않는다 — #40', async () => {
    chrome.addTab(7, { windowId: 1 })
    await seedPairs({ byTab: { '7': 'R' } })

    const openTab = await fromTab(7, {
      type: 'room/open-tab',
      roomId: 'R',
      url: EPISODE_URL,
    })
    const revert = await fromPanel({
      type: 'tab/revert',
      videoId: '81234567',
    })
    await settle()

    expect(openTab.responded).toBe(false)
    expect(revert.responded).toBe(false)
    expect(chrome.tabsUpdate).not.toHaveBeenCalled()
    expect(chrome.tabsCreate).not.toHaveBeenCalled()
  })
})

describe('TVING 방(SPEC-FDH-409-extension §2.4)', () => {
  const TVING_URL = 'https://www.tving.com/player/E003278306'

  beforeEach(() => {
    chrome.addTab(3, {
      windowId: 1,
      url: 'http://localhost:5173',
      active: true,
    })
  })

  it('room/open-tab에 TVING 주소면 짝 탭을 그 주소로 옮기고, OTT가 아닌 주소면 invalid-url — FDH-409 #19', async () => {
    chrome.addTab(7, { windowId: 1 })
    await seedPairs({ byTab: { '7': 'R' } })

    const opened = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: TVING_URL,
    })
    const evil = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: 'https://evil.example/player/E003278306',
    })

    expect(opened.response).toEqual({ tabId: 7 })
    expect(chrome.tab(7)?.url).toBe(TVING_URL)
    expect(evil.response).toEqual({ error: 'invalid-url' })
  })

  it('room/open-tab에 TVING 영화 주소(/player/M…)면 짝 탭을 그 주소로 옮긴다 — FDH-409 #86', async () => {
    const movieUrl = 'https://www.tving.com/player/M000369589'
    chrome.addTab(7, { windowId: 1 })
    await seedPairs({ byTab: { '7': 'R' } })

    const opened = await fromPanel({
      type: 'room/open-tab',
      roomId: 'R',
      url: movieUrl,
    })

    expect(opened.response).toEqual({ tabId: 7 })
    expect(chrome.tab(7)?.url).toBe(movieUrl)
  })

  it('넷플릭스 탭의 tab/revert는 넷플릭스 코드만 그 재생 화면으로 옮기고, TVING 코드·옛 키는 무시한다 — FDH-409 #23', async () => {
    chrome.addTab(7, {
      windowId: 1,
      url: 'https://www.netflix.com/watch/99999999',
    })
    await seedPairs({ byTab: { '7': 'R' } })

    await fromTab(7, { type: 'tab/revert', videoId: 'E003278306' })
    await fromTab(7, { type: 'tab/revert', netflixVideoId: '81234567' })
    await settle()
    expect(chrome.tabsUpdate).not.toHaveBeenCalled()

    await fromTab(7, { type: 'tab/revert', videoId: '81234567' })
    await settle()
    expect(chrome.tab(7)?.url).toBe('https://www.netflix.com/watch/81234567')
    expect(chrome.tabsUpdate).toHaveBeenCalledTimes(1)
  })
})
