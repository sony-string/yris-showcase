import { vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import type { Browser } from 'wxt/browser'

/**
 * `fakeBrowser`에 없는 크롬 API의 테스트 대역(SPEC-FDH-234-ext-shell §4·§6 스텁).
 *
 * - `cookies`: 이름·도메인·경로로 가르는 쿠키 단지(`yris_rt`·`yris_vid`)와 `onChanged`(사유 포함)
 * - `sidePanel.setPanelBehavior`·`setOptions`·`open`, `action.onClicked`, `i18n.getUILanguage`
 * - `runtime.sendMessage`: 보낸 쪽(`sender`)을 싣는다. fakeBrowser 원본은 빈 `sender`를 준다
 * - 포트: `runtime.connect`(→ 백그라운드)·`tabs.connect`(→ 그 탭)·`runtime.onConnect`
 * - 탭 수명: 열기·새로 읽기·다른 곳으로 가기·닫기와 `tabs.onUpdated`·`onRemoved`
 *
 * 한 테스트 안에서 백그라운드·패널·탭 스크립트가 같은 `browser`를 쓰므로, `runtime.onConnect`
 * 처리기가 어느 쪽(백그라운드·탭 n)에 걸렸는지를 `inTab()`으로 가른다. 크롬은 이벤트를 비동기로
 * 보내므로 대역도 마이크로태스크 뒤에 보낸다.
 */

type Fn = (...args: never[]) => unknown

interface FakeEvent<F extends Fn> {
  addListener(listener: F): void
  removeListener(listener: F): void
  hasListener(listener: F): boolean
  hasListeners(): boolean
  emit(...args: Parameters<F>): void
  clear(): void
}

function createEvent<F extends Fn>(): FakeEvent<F> {
  const listeners: F[] = []
  return {
    addListener: (listener) => void listeners.push(listener),
    removeListener: (listener) => {
      const index = listeners.indexOf(listener)
      if (index >= 0) listeners.splice(index, 1)
    },
    hasListener: (listener) => listeners.includes(listener),
    hasListeners: () => listeners.length > 0,
    emit: (...args) => {
      for (const listener of [...listeners]) listener(...args)
    },
    clear: () => void (listeners.length = 0),
  }
}

const NO_RECEIVER =
  'Could not establish connection. Receiving end does not exist.'

/** 마이크로태스크 몇 번을 흘려 비동기 이벤트 사슬을 끝낸다. */
export async function flushMicrotasks(times = 20): Promise<void> {
  for (let i = 0; i < times; i++) await Promise.resolve()
}

// ── 쿠키 ────────────────────────────────────────────────────────────────

type Cookie = Browser.cookies.Cookie
type CookieChangeCause = Browser.cookies.CookieChangeInfo['cause']

/** 크롬처럼 이름·도메인·경로가 모두 같아야 같은 쿠키다. */
const cookieJar = new Map<string, Cookie>()
const cookieChanged =
  createEvent<(info: Browser.cookies.CookieChangeInfo) => void>()

interface CookiePlace {
  /** 기본 `/auth`(로그인 쿠키 자리). */
  path?: string
  /** 기본 `localhost`(core 주소). */
  domain?: string
}

const cookieKey = (name: string, domain: string, path: string) =>
  `${name}|${domain}|${path}`

/** 자리를 주면 그 쿠키, 안 주면 그 이름의 첫 쿠키. */
function findCookieKey(name: string, place?: CookiePlace): string | null {
  if (place?.path !== undefined || place?.domain !== undefined) {
    const key = cookieKey(
      name,
      place.domain ?? 'localhost',
      place.path ?? '/auth',
    )
    return cookieJar.has(key) ? key : null
  }
  for (const [key, cookie] of cookieJar) {
    if (cookie.name === name) return key
  }
  return null
}

function makeCookie(
  name: string,
  value: string,
  domain: string,
  path: string,
): Cookie {
  return {
    name,
    value,
    domain,
    hostOnly: !domain.startsWith('.'),
    path,
    secure: false,
    httpOnly: true,
    sameSite: 'lax',
    session: false,
    storeId: '0',
  } as Cookie
}

/**
 * 쿠키를 심는다. 이미 있으면 크롬처럼 `overwrite` 제거 뒤 새 값 설정 순서로 알린다.
 * `notifyDelayMs`를 주면 알림이 그만큼 늦게 간다 — 응답보다 늦게 도착하는 알림을 흉내 낸다.
 * `path`·`domain`을 주면 그 자리에 심는다(방문자 번호 쿠키는 `/v1`).
 */
export function setCookie(
  name: string,
  value: string,
  options: { notifyDelayMs?: number } & CookiePlace = {},
): void {
  const domain = options.domain ?? 'localhost'
  const path = options.path ?? '/auth'
  const key = cookieKey(name, domain, path)
  const previous = cookieJar.get(key)
  const next = makeCookie(name, value, domain, path)
  cookieJar.set(key, next)
  const notify = () => {
    if (previous) {
      cookieChanged.emit({
        cookie: previous,
        removed: true,
        cause: 'overwrite',
      })
    }
    cookieChanged.emit({ cookie: next, removed: false, cause: 'explicit' })
  }
  if (options.notifyDelayMs === undefined) queueMicrotask(notify)
  else setTimeout(notify, options.notifyDelayMs)
}

/** 쿠키를 지운다(웹 로그아웃은 `explicit`·만료 덮어쓰기는 `expired_overwrite`). */
export function removeCookie(
  name: string,
  cause: CookieChangeCause = 'explicit',
  place?: CookiePlace,
): void {
  const key = findCookieKey(name, place)
  const previous = key === null ? undefined : cookieJar.get(key)
  if (key === null || !previous) return
  cookieJar.delete(key)
  queueMicrotask(() =>
    cookieChanged.emit({ cookie: previous, removed: true, cause }),
  )
}

export function getCookieValue(
  name: string,
  place?: CookiePlace,
): string | null {
  const key = findCookieKey(name, place)
  return key === null ? null : (cookieJar.get(key)?.value ?? null)
}

// ── 메시지 ──────────────────────────────────────────────────────────────

type MessageSender = Browser.runtime.MessageSender

/** 패널(확장 페이지)이 보낸 것처럼 보이는 `sender`. */
export function panelSender(): MessageSender {
  return {
    id: fakeBrowser.runtime.id,
    url: fakeBrowser.runtime.getURL('/sidepanel.html'),
    origin: `chrome-extension://${fakeBrowser.runtime.id}`,
  }
}

/** 넷플릭스 탭 스크립트가 보낸 것처럼 보이는 `sender`. */
export function netflixTabSender(tabId = 7): MessageSender {
  return {
    id: fakeBrowser.runtime.id,
    url: 'https://www.netflix.com/watch/81726716',
    origin: 'https://www.netflix.com',
    tab: { id: tabId } as Browser.tabs.Tab,
    frameId: 0,
  }
}

interface MessageOutcome {
  responded: boolean
  response?: unknown
}

/**
 * 보낸 쪽을 정해 `runtime.onMessage`로 보낸다. 처리기가 `true`를 돌려주면 `sendResponse`를
 * 기다리고, 아무도 답하지 않으면 `responded: false`로 끝난다(크롬은 이때 포트를 닫는다).
 */
export async function sendMessageFrom(
  sender: MessageSender,
  message: unknown,
): Promise<MessageOutcome> {
  const event = fakeBrowser.runtime.onMessage as unknown as {
    hasListeners(): boolean
    trigger(...args: unknown[]): Promise<unknown[]>
  }
  if (!event.hasListeners()) throw new Error(NO_RECEIVER)
  let respond: (value: unknown) => void = () => {}
  const response = new Promise<unknown>((resolve) => (respond = resolve))
  const results = await event.trigger(message, sender, respond)
  if (!results.some((result) => result === true)) return { responded: false }
  return { responded: true, response: await response }
}

// ── 포트 ────────────────────────────────────────────────────────────────

type Port = Browser.runtime.Port
type ConnectListener = (port: Port) => void

interface FakePortEnd extends Port {
  other: FakePortEnd | null
  connected: boolean
  realm: string
  messageEvent: FakeEvent<(message: unknown, port: Port) => void>
  disconnectEvent: FakeEvent<(port: Port) => void>
}

const BACKGROUND_REALM = 'background'
const tabRealm = (tabId: number) => `tab:${tabId}`

let currentRealm = BACKGROUND_REALM
const connectListeners: { realm: string; listener: ConnectListener }[] = []
const openPorts = new Set<FakePortEnd>()

function setLastError(message: string | undefined): void {
  const runtime = fakeBrowser.runtime as unknown as {
    lastError?: { message: string }
  }
  runtime.lastError = message === undefined ? undefined : { message }
}

function createPortEnd(
  name: string,
  realm: string,
  sender?: MessageSender,
): FakePortEnd {
  const messageEvent = createEvent<(message: unknown, port: Port) => void>()
  const disconnectEvent = createEvent<(port: Port) => void>()
  const end: FakePortEnd = {
    name,
    sender,
    other: null,
    connected: true,
    realm,
    messageEvent,
    disconnectEvent,
    onMessage: messageEvent as unknown as Port['onMessage'],
    onDisconnect: disconnectEvent as unknown as Port['onDisconnect'],
    postMessage(message: unknown) {
      if (!end.connected) {
        throw new Error('Attempting to use a disconnected port object')
      }
      const target = end.other
      const copy: unknown = JSON.parse(JSON.stringify(message ?? null))
      queueMicrotask(() => {
        if (target?.connected) target.messageEvent.emit(copy, target)
      })
    },
    disconnect() {
      closePair(end, undefined)
    },
  }
  openPorts.add(end)
  return end
}

/** 한쪽이 끊으면 다른 쪽에만 `onDisconnect`가 간다(크롬 규칙). */
function closePair(from: FakePortEnd, lastError: string | undefined): void {
  if (!from.connected) return
  from.connected = false
  openPorts.delete(from)
  const target = from.other
  if (!target?.connected) return
  target.connected = false
  openPorts.delete(target)
  queueMicrotask(() => {
    setLastError(lastError)
    target.disconnectEvent.emit(target)
    setLastError(undefined)
  })
}

function connectTo(realm: string, name: string): Port {
  const opener = createPortEnd(name, 'opener')
  const listeners = connectListeners.filter((entry) => entry.realm === realm)
  if (listeners.length === 0) {
    // 크롬은 받는 쪽이 없어도 포트를 먼저 주고, 끊김은 나중에 `lastError`와 함께 알린다.
    queueMicrotask(() => {
      opener.connected = false
      openPorts.delete(opener)
      setLastError(NO_RECEIVER)
      opener.disconnectEvent.emit(opener)
      setLastError(undefined)
    })
    return opener
  }
  const receiver = createPortEnd(name, realm, panelSender())
  opener.other = receiver
  receiver.other = opener
  queueMicrotask(() => {
    for (const entry of listeners) {
      if (receiver.connected) entry.listener(receiver)
    }
  })
  return opener
}

/** 그 탭의 탭 스크립트로서 `fn`을 실행한다 — 안에서 건 `runtime.onConnect`는 그 탭 몫이다. */
export function inTab<T>(tabId: number, fn: () => T): T {
  const previous = currentRealm
  currentRealm = tabRealm(tabId)
  try {
    return fn()
  } finally {
    currentRealm = previous
  }
}

/** 탭 문서가 사라짐 — 탭 쪽 포트를 끊고 탭 스크립트 처리기를 지운다. */
function destroyRealm(realm: string): void {
  for (const port of [...openPorts]) {
    if (port.realm === realm) closePair(port, undefined)
  }
  for (let i = connectListeners.length - 1; i >= 0; i--) {
    if (connectListeners[i]?.realm === realm) connectListeners.splice(i, 1)
  }
}

/** 서비스 워커가 다시 뜸 — 백그라운드 포트가 끊기고 처리기가 사라진다. */
export function restartBackground(): void {
  destroyRealm(BACKGROUND_REALM)
  const onMessage = fakeBrowser.runtime.onMessage as unknown as {
    removeListener(listener: unknown): void
  }
  for (const listener of backgroundMessageListeners) {
    onMessage.removeListener(listener)
  }
  backgroundMessageListeners.length = 0
}

const backgroundMessageListeners: unknown[] = []

// ── 탭·창 ───────────────────────────────────────────────────────────────

interface FakeTab {
  id: number
  windowId: number
  url: string
}

const fakeTabs = new Map<number, FakeTab>()
const tabUpdated =
  createEvent<
    (
      tabId: number,
      changeInfo: { status?: string },
      tab: Browser.tabs.Tab,
    ) => void
  >()
const tabRemoved =
  createEvent<
    (
      tabId: number,
      info: { windowId: number; isWindowClosing: boolean },
    ) => void
  >()

const NETFLIX_ORIGIN = 'https://www.netflix.com'
const TVING_ORIGIN = 'https://www.tving.com'
const COUPANG_PLAY_ORIGIN = 'https://www.coupangplay.com'

/**
 * host 권한과 탭 스크립트가 있는 OTT 주소인가 — 넷플릭스·TVING·쿠팡플레이(SPEC-FDH-409-extension §3.8 ·
 * cowatch-extension#66 계약 §8).
 */
function isOttTabUrl(url: string): boolean {
  return [NETFLIX_ORIGIN, TVING_ORIGIN, COUPANG_PLAY_ORIGIN].some((origin) =>
    url.startsWith(`${origin}/`),
  )
}

/** host 권한이 없는 주소는 `url`이 오지 않는다(크롬 규칙 — `tabs` 권한 없음). */
function visibleTab(tab: FakeTab): Browser.tabs.Tab {
  const visible = isOttTabUrl(tab.url)
  return {
    id: tab.id,
    windowId: tab.windowId,
    index: 0,
    pinned: false,
    highlighted: false,
    active: false,
    incognito: false,
    selected: false,
    discarded: false,
    autoDiscardable: true,
    frozen: false,
    groupId: -1,
    ...(visible ? { url: tab.url } : {}),
  } as Browser.tabs.Tab
}

export function openTab(
  tabId: number,
  url = `${NETFLIX_ORIGIN}/watch/81726716`,
  windowId = 1,
): void {
  fakeTabs.set(tabId, { id: tabId, windowId, url })
}

function navigate(tabId: number, url: string, reinject: () => void): void {
  const tab = fakeTabs.get(tabId)
  if (!tab) throw new Error(`No tab with id: ${tabId}.`)
  tab.url = url
  tabUpdated.emit(tabId, { status: 'loading' }, visibleTab(tab))
  destroyRealm(tabRealm(tabId))
  queueMicrotask(() => {
    if (isOttTabUrl(url)) inTab(tabId, reinject)
    tabUpdated.emit(tabId, { status: 'complete' }, visibleTab(tab))
  })
}

/** 같은 주소를 새로 읽는다. `reinject`는 새 문서에서 다시 뜬 탭 스크립트다. */
export function reloadTab(
  tabId: number,
  reinject: () => void = () => {},
): void {
  navigate(tabId, fakeTabs.get(tabId)?.url ?? NETFLIX_ORIGIN, reinject)
}

export function navigateTab(
  tabId: number,
  url: string,
  reinject: () => void = () => {},
): void {
  navigate(tabId, url, reinject)
}

export function closeTab(tabId: number): void {
  const tab = fakeTabs.get(tabId)
  if (!tab) return
  fakeTabs.delete(tabId)
  destroyRealm(tabRealm(tabId))
  queueMicrotask(() =>
    tabRemoved.emit(tabId, { windowId: tab.windowId, isWindowClosing: false }),
  )
}

let currentWindowId = 1

/** 패널이 떠 있는 창 — `windows.getCurrent()`가 이 값을 준다. */
export function setCurrentWindow(windowId: number): void {
  currentWindowId = windowId
}

let uiLanguage = 'ko-KR'

export function setUiLanguage(language: string): void {
  uiLanguage = language
}

// ── 설치 ────────────────────────────────────────────────────────────────

export const setPanelBehavior = vi.fn(async () => {})
export const setPanelOptions = vi.fn<
  (options: { tabId: number; path: string; enabled: boolean }) => Promise<void>
>(async () => {})
export const openPanel = vi.fn<(options: { tabId: number }) => Promise<void>>(
  async () => {},
)

const actionClicked = createEvent<(tab: Browser.tabs.Tab) => void>()

/** 그 탭에서 툴바 아이콘을 누른다 — 크롬은 패널을 켜지 않은 탭에서만 이 이벤트를 보낸다. */
export function clickAction(tabId: number): void {
  actionClicked.emit({ id: tabId } as Browser.tabs.Tab)
}

/** 매 테스트 전에 부른다 — `fakeBrowser.reset()` 뒤 빈 자리를 채운다. */
export function installFakeChrome(): void {
  cookieJar.clear()
  cookieChanged.clear()
  connectListeners.length = 0
  openPorts.clear()
  backgroundMessageListeners.length = 0
  currentRealm = BACKGROUND_REALM
  fakeTabs.clear()
  tabUpdated.clear()
  tabRemoved.clear()
  currentWindowId = 1
  uiLanguage = 'ko-KR'
  setPanelBehavior.mockClear()
  setPanelOptions.mockClear()
  openPanel.mockClear()
  actionClicked.clear()
  setLastError(undefined)

  const browser = fakeBrowser as unknown as Record<
    string,
    Record<string, unknown>
  >

  browser.cookies = {
    get: async (details: { url: string; name: string }) => {
      const url = new URL(details.url)
      for (const cookie of cookieJar.values()) {
        const domain = cookie.domain.replace(/^\./, '')
        const matches =
          cookie.name === details.name &&
          (url.hostname === domain || url.hostname.endsWith(`.${domain}`)) &&
          url.pathname.startsWith(cookie.path)
        if (matches) return { ...cookie }
      }
      return null
    },
    onChanged: cookieChanged,
  }

  browser.sidePanel = {
    setPanelBehavior,
    setOptions: setPanelOptions,
    open: openPanel,
  }
  browser.action = { onClicked: actionClicked }
  browser.i18n = { getUILanguage: () => uiLanguage }

  const runtime = browser.runtime as Record<string, unknown>
  const onMessage = fakeBrowser.runtime.onMessage as unknown as {
    addListener(listener: unknown): void
  }
  const originalAddListener = onMessage.addListener.bind(onMessage)
  onMessage.addListener = (listener: unknown) => {
    if (currentRealm === BACKGROUND_REALM) {
      backgroundMessageListeners.push(listener)
    }
    originalAddListener(listener)
  }
  runtime.sendMessage = async (message: unknown) => {
    const outcome = await sendMessageFrom(panelSender(), message)
    return outcome.response
  }
  runtime.connect = (info?: { name?: string }) =>
    connectTo(BACKGROUND_REALM, info?.name ?? '')
  runtime.onConnect = {
    addListener: (listener: ConnectListener) =>
      connectListeners.push({ realm: currentRealm, listener }),
    removeListener: (listener: ConnectListener) => {
      const index = connectListeners.findIndex(
        (entry) => entry.listener === listener,
      )
      if (index >= 0) connectListeners.splice(index, 1)
    },
    hasListener: (listener: ConnectListener) =>
      connectListeners.some((entry) => entry.listener === listener),
  }

  browser.tabs = {
    ...browser.tabs,
    connect: (tabId: number, info?: { name?: string }) =>
      connectTo(tabRealm(tabId), info?.name ?? ''),
    get: async (tabId: number) => {
      const tab = fakeTabs.get(tabId)
      if (!tab) throw new Error(`No tab with id: ${tabId}.`)
      return visibleTab(tab)
    },
    onUpdated: tabUpdated,
    onRemoved: tabRemoved,
  }

  browser.windows = {
    ...browser.windows,
    getCurrent: async () => ({ id: currentWindowId }),
  }
}

/** 다른 확장이나 다른 이름으로 그 탭에 포트를 연다(케이스 63). */
export function connectForeignPort(
  tabId: number,
  options: { name: string; extensionId?: string },
): Port {
  const listeners = connectListeners.filter(
    (entry) => entry.realm === tabRealm(tabId),
  )
  const opener = createPortEnd(options.name, 'opener')
  const receiver = createPortEnd(options.name, tabRealm(tabId), {
    ...panelSender(),
    id: options.extensionId ?? fakeBrowser.runtime.id,
  })
  opener.other = receiver
  receiver.other = opener
  queueMicrotask(() => {
    for (const entry of listeners) entry.listener(receiver)
  })
  return opener
}

export function isPortOpen(port: Port): boolean {
  return (port as FakePortEnd).connected
}
