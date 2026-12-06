import { vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import type { Browser } from 'wxt/browser'
import {
  ROOMS_BY_TAB_KEY,
  ROOMS_HANDOFFS_KEY,
  ROOMS_REVERTS_KEY,
  type RoomsByTab,
  type RoomsHandoffs,
  type RoomsReverts,
} from '@/schemas/room-pairs'

/**
 * ext-handoff 시험용 크롬 대역(SPEC-FDH-234-ext-handoff §4) — 골격 `fake-chrome.ts` 위에 덮는다.
 *
 * - 탭·창: 열기·닫기·주소 바꾸기·활성 탭·포커스 창과 `tabs.onRemoved`·`onReplaced`
 * - `sidePanel.setOptions`·`open`, `runtime.onMessageExternal`(보낸 쪽을 정해 처리기를 동기로 부름)
 * - 클릭 활성화: 크롬처럼 외부 메시지 처리기의 동기 구간과 거기서 부른 확장 API **콜백 한 단계**
 *   까지만 잇는다. 그 밖에서 부른 `sidePanel.open`은 크롬과 같은 오류로 거절한다
 * - `runtime.requestUpdateCheck`·`reload`
 *
 * 호출 순서는 `vi.fn`의 `invocationCallOrder`로 본다. 이 대역을 건 시험 파일은 골격의
 * `openTab`·`closeTab`(탭 통로용)을 쓰지 않는다.
 */

type Fn = (...args: never[]) => unknown

function createEvent<F extends Fn>() {
  const listeners = new Set<F>()
  return {
    addListener: (listener: F) => void listeners.add(listener),
    removeListener: (listener: F) => void listeners.delete(listener),
    hasListener: (listener: F) => listeners.has(listener),
    hasListeners: () => listeners.size > 0,
    listeners: () => [...listeners],
  }
}

interface FakeTab {
  id: number
  windowId: number
  url: string
}

type MessageSender = Browser.runtime.MessageSender

export interface ExternalOutcome {
  /** 처리기 안에서 동기로 나간 응답 수. */
  syncResponses: number
  /** 처리기가 `true`를 돌려 응답 통로를 열어 두었는가. */
  keptOpen: boolean
  /** 지금까지 나간 응답(비동기 응답 포함). */
  responses: unknown[]
}

export const WEB_ORIGIN = 'http://localhost:5173'

const GESTURE_ERROR =
  '`sidePanel.open()` may only be called in response to a user gesture.'
const BASE_SESSION_GET = Symbol('baseSessionGet')

type SessionGet = (keys: unknown) => Promise<Record<string, unknown>>

/** 웹 페이지(창 `windowId`의 탭 `tabId`)가 보낸 외부 메시지의 `sender`. */
export function webSender(
  options: { origin?: string; tabId?: number; windowId?: number } = {},
): MessageSender {
  const origin = options.origin ?? WEB_ORIGIN
  return {
    origin,
    url: `${origin}/cowatch/rooms`,
    tab: {
      id: options.tabId ?? 3,
      windowId: options.windowId ?? 1,
    } as Browser.tabs.Tab,
    frameId: 0,
  }
}

export function installHandoffChrome() {
  const tabs = new Map<number, FakeTab>()
  const activeByWindow = new Map<number, number>()
  const state = { nextTabId: 100, lastFocusedWindowId: 1 }
  /** 패널이 켜진 탭의 패널 주소와, 열린 패널의 탭. */
  const panelPaths = new Map<number, string>()
  const openPanels = new Set<number>()

  /** 지금 클릭 활성화가 살아 있는가 — `handler`는 처리기 동기 구간, `callback`은 콜백 한 단계. */
  let activation: 'handler' | 'callback' | null = null

  /**
   * 콜백 형 확장 API가 부른 순간 잡아 두는 응답 통로 — 처리기 동기 구간에서 부른 호출의 콜백에만
   * 활성화가 이어진다.
   */
  function reply(): (run: () => void) => void {
    const carries = activation === 'handler'
    return (run) => {
      const previous = activation
      activation = carries ? 'callback' : null
      try {
        run()
      } finally {
        activation = previous
      }
    }
  }

  const tabRemoved =
    createEvent<
      (
        tabId: number,
        info: { windowId: number; isWindowClosing: boolean },
      ) => void
    >()
  const tabReplaced =
    createEvent<(addedTabId: number, removedTabId: number) => void>()
  const messageExternal =
    createEvent<
      (
        message: unknown,
        sender: MessageSender,
        sendResponse: (response: unknown) => void,
      ) => unknown
    >()

  function toTab(tab: FakeTab): Browser.tabs.Tab {
    return {
      id: tab.id,
      windowId: tab.windowId,
      url: tab.url,
      active: activeByWindow.get(tab.windowId) === tab.id,
    } as Browser.tabs.Tab
  }

  function requireTab(tabId: number): FakeTab {
    const tab = tabs.get(tabId)
    if (!tab) throw new Error(`No tab with id: ${tabId}.`)
    return tab
  }

  const sidePanelSetOptions = vi.fn(
    async (options: { tabId: number; path: string; enabled: boolean }) => {
      requireTab(options.tabId)
      if (options.enabled) panelPaths.set(options.tabId, options.path)
    },
  )
  const sidePanelOpen = vi.fn(async (options: { tabId: number }) => {
    if (activation === null) throw new Error(GESTURE_ERROR)
    requireTab(options.tabId)
    openPanels.add(options.tabId)
  })
  const tabsCreate = vi.fn(
    (
      properties: { windowId?: number; url?: string; active?: boolean },
      callback?: (tab: Browser.tabs.Tab) => void,
    ) => {
      const tab: FakeTab = {
        id: state.nextTabId++,
        windowId: properties.windowId ?? state.lastFocusedWindowId,
        url: properties.url ?? 'about:blank',
      }
      tabs.set(tab.id, tab)
      if (properties.active) activeByWindow.set(tab.windowId, tab.id)
      if (!callback) return Promise.resolve(toTab(tab))
      const respond = reply()
      queueMicrotask(() => respond(() => callback(toTab(tab))))
      return undefined
    },
  )
  const tabsRemove = vi.fn(async (tabId: number) => closeTab(tabId))
  const tabsUpdate = vi.fn(
    async (tabId: number, properties: { url?: string; active?: boolean }) => {
      const tab = requireTab(tabId)
      if (properties.url !== undefined) tab.url = properties.url
      if (properties.active) activeByWindow.set(tab.windowId, tab.id)
      return toTab(tab)
    },
  )
  const windowsUpdate = vi.fn(
    async (windowId: number, properties: { focused?: boolean }) => {
      if (properties.focused) state.lastFocusedWindowId = windowId
      return { id: windowId }
    },
  )
  const requestUpdateCheck = vi.fn(async () => ({ status: 'no_update' }))
  const reload = vi.fn()

  const browser = fakeBrowser as unknown as Record<
    string,
    Record<string, unknown>
  >
  browser.tabs = {
    ...browser.tabs,
    create: tabsCreate,
    update: tabsUpdate,
    get: async (tabId: number) => toTab(requireTab(tabId)),
    query: async (query: { active?: boolean; windowId?: number }) =>
      [...tabs.values()]
        .filter(
          (tab) =>
            query.windowId === undefined || tab.windowId === query.windowId,
        )
        .filter(
          (tab) => !query.active || activeByWindow.get(tab.windowId) === tab.id,
        )
        .map(toTab),
    remove: tabsRemove,
    onRemoved: tabRemoved,
    onReplaced: tabReplaced,
  }
  browser.windows = {
    ...browser.windows,
    update: windowsUpdate,
  }
  browser.sidePanel = {
    ...browser.sidePanel,
    setOptions: sidePanelSetOptions,
    open: sidePanelOpen,
  }
  // `storage.session.get`에 콜백 형을 더한다 — 넘김이 클릭 활성화를 이으려고 콜백 형으로 읽는다.
  const session = fakeBrowser.storage.session as unknown as {
    get: unknown
    [BASE_SESSION_GET]?: SessionGet
  }
  const baseGet =
    session[BASE_SESSION_GET] ?? (session.get as SessionGet).bind(session)
  session[BASE_SESSION_GET] = baseGet
  session.get = (
    keys: unknown,
    callback?: (items: Record<string, unknown>) => void,
  ) => {
    if (!callback) return baseGet(keys)
    const respond = reply()
    void baseGet(keys).then((items) => respond(() => callback(items)))
    return undefined
  }
  const runtime = browser.runtime as Record<string, unknown>
  runtime.onMessageExternal = messageExternal
  runtime.requestUpdateCheck = requestUpdateCheck
  runtime.reload = reload

  function closeTab(tabId: number): void {
    const tab = requireTab(tabId)
    tabs.delete(tabId)
    panelPaths.delete(tabId)
    openPanels.delete(tabId)
    for (const listener of tabRemoved.listeners()) {
      listener(tabId, { windowId: tab.windowId, isWindowClosing: false })
    }
  }

  return {
    sidePanelSetOptions,
    sidePanelOpen,
    tabsCreate,
    tabsRemove,
    tabsUpdate,
    windowsUpdate,
    requestUpdateCheck,
    reload,

    /** 탭을 둔다. `active`면 그 창의 활성 탭이다. */
    addTab(
      tabId: number,
      options: { windowId?: number; url?: string; active?: boolean } = {},
    ): void {
      const windowId = options.windowId ?? 1
      tabs.set(tabId, {
        id: tabId,
        windowId,
        url: options.url ?? 'https://www.netflix.com/watch/81726716',
      })
      if (options.active) activeByWindow.set(windowId, tabId)
    },
    tab: (tabId: number): FakeTab | undefined => tabs.get(tabId),
    allTabs: (): FakeTab[] => [...tabs.values()],
    activeTab: (windowId: number): number | undefined =>
      activeByWindow.get(windowId),
    focusedWindow: (): number => state.lastFocusedWindowId,
    /** 그 탭에 켜진 패널 주소. 켜지 않았으면 `undefined`. */
    panelPath: (tabId: number): string | undefined => panelPaths.get(tabId),
    /** 패널이 열린 탭들. */
    openPanelTabs: (): number[] => [...openPanels],

    closeTab,
    replaceTab(addedTabId: number, removedTabId: number): void {
      const tab = requireTab(removedTabId)
      tabs.delete(removedTabId)
      tabs.set(addedTabId, { ...tab, id: addedTabId })
      for (const listener of tabReplaced.listeners()) {
        listener(addedTabId, removedTabId)
      }
    },

    /**
     * 웹 페이지가 보낸 것처럼 `onMessageExternal` 처리기를 **동기로** 부른다. 처리기가 동기로 답한
     * 수와 응답 통로를 열어 두었는지를 함께 돌려준다. `onResponse`는 응답이 나가는 순간 불린다.
     */
    sendExternal(
      message: unknown,
      sender: MessageSender,
      onResponse?: (response: unknown) => void,
      /** `false`면 클릭 없이 보낸 것이다(웹이 로그인에서 돌아와 스스로 보냄) — 패널 열기가 거절된다. */
      { activation: withActivation = true }: { activation?: boolean } = {},
    ): ExternalOutcome {
      const outcome: ExternalOutcome = {
        syncResponses: 0,
        keptOpen: false,
        responses: [],
      }
      let inHandler = true
      const sendResponse = (response: unknown) => {
        outcome.responses.push(response)
        if (inHandler) outcome.syncResponses++
        onResponse?.(response)
      }
      // 웹의 클릭 활성화는 처리기가 동기로 도는 동안만 살아 있다.
      activation = withActivation ? 'handler' : null
      try {
        for (const listener of messageExternal.listeners()) {
          if (listener(message, sender, sendResponse) === true) {
            outcome.keptOpen = true
          }
        }
      } finally {
        activation = null
      }
      inHandler = false
      return outcome
    },
  }
}

export type HandoffChrome = ReturnType<typeof installHandoffChrome>

/** 짝 기록을 백그라운드가 쓴 것처럼 둔다. */
export async function seedPairs(pairs: {
  byTab?: RoomsByTab
  handoffs?: RoomsHandoffs
  reverts?: RoomsReverts
}): Promise<void> {
  await fakeBrowser.storage.session.set({
    ...(pairs.byTab ? { [ROOMS_BY_TAB_KEY]: pairs.byTab } : {}),
    ...(pairs.handoffs ? { [ROOMS_HANDOFFS_KEY]: pairs.handoffs } : {}),
    ...(pairs.reverts ? { [ROOMS_REVERTS_KEY]: pairs.reverts } : {}),
  })
}

export async function readPairs(): Promise<{
  byTab: RoomsByTab | undefined
  handoffs: RoomsHandoffs | undefined
  reverts: RoomsReverts | undefined
}> {
  const stored = await fakeBrowser.storage.session.get([
    ROOMS_BY_TAB_KEY,
    ROOMS_HANDOFFS_KEY,
    ROOMS_REVERTS_KEY,
  ])
  return {
    byTab: stored[ROOMS_BY_TAB_KEY] as RoomsByTab | undefined,
    handoffs: stored[ROOMS_HANDOFFS_KEY] as RoomsHandoffs | undefined,
    reverts: stored[ROOMS_REVERTS_KEY] as RoomsReverts | undefined,
  }
}
