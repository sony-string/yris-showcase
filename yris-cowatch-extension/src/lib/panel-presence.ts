import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { isExtensionPage } from '@/lib/extension-sender'
import { PANEL_PORT_NAME, panelOpenMessageSchema } from '@/schemas/messages'

/**
 * 패널 열림·닫힘(SPEC-FDH-234-ext-shell §2 「패널 열림·닫힘」 · ARCH §5.3).
 *
 * 패널이 열리면 백그라운드에 포트 `panel`을 열고 창 ID를 보낸다. 백그라운드는 포트가 살아 있는
 * 창을 열림으로 둔다. 크롬에는 패널이 열렸는지 묻는 API가 없어 포트 수명으로 잰다.
 */

/** 서비스 워커가 막 뜬 직후에는 패널 포트가 아직 안 왔을 수 있다 — 이만큼 기다린다. */
export const PANEL_STARTUP_GRACE_MS = 1_000
/** 패널 쪽 포트가 끊긴 뒤(서비스 워커 재시작) 다시 여는 간격. */
export const PANEL_RECONNECT_DELAY_MS = 100

// ── 백그라운드 쪽 ──

let startedAt = 0
const openPorts = new Map<number, number>()
const changeListeners = new Set<(windowId: number, open: boolean) => void>()
const waiters = new Set<() => void>()

function notify(windowId: number, open: boolean): void {
  for (const listener of [...changeListeners]) listener(windowId, open)
  if (open) for (const wake of [...waiters]) wake()
}

function handleConnect(port: Browser.runtime.Port): void {
  if (port.name !== PANEL_PORT_NAME || !isExtensionPage(port.sender)) return
  let windowId: number | null = null
  port.onMessage.addListener((raw: unknown) => {
    const message = panelOpenMessageSchema.safeParse(raw)
    if (!message.success || windowId !== null) return
    windowId = message.data.windowId
    const count = openPorts.get(windowId) ?? 0
    openPorts.set(windowId, count + 1)
    if (count === 0) notify(windowId, true)
  })
  port.onDisconnect.addListener(() => {
    if (windowId === null) return
    const count = (openPorts.get(windowId) ?? 1) - 1
    if (count > 0) {
      openPorts.set(windowId, count)
      return
    }
    openPorts.delete(windowId)
    notify(windowId, false)
  })
}

/** 백그라운드에서 패널 포트를 받기 시작한다(서비스 워커가 뜰 때마다). */
export function startPanelPresence(): () => void {
  startedAt = Date.now()
  openPorts.clear()
  browser.runtime.onConnect.addListener(handleConnect)
  return () => {
    browser.runtime.onConnect.removeListener(handleConnect)
    openPorts.clear()
    changeListeners.clear()
    for (const wake of [...waiters]) wake()
  }
}

export function isPanelOpen(windowId: number): boolean {
  return (openPorts.get(windowId) ?? 0) > 0
}

/**
 * 열린 패널이 하나라도 있는가. 서비스 워커가 뜬 지 1초 안이고 열린 창이 없으면, 포트가 오거나
 * 1초가 될 때까지 기다린 뒤 답한다 — 워커가 다시 뜬 직후엔 패널이 포트를 다시 여는 중이다.
 */
export async function isAnyPanelOpen(): Promise<boolean> {
  if (openPorts.size > 0) return true
  const remaining = startedAt + PANEL_STARTUP_GRACE_MS - Date.now()
  if (remaining <= 0) return false
  await new Promise<void>((resolve) => {
    const wake = () => {
      clearTimeout(timer)
      waiters.delete(wake)
      resolve()
    }
    const timer = setTimeout(wake, remaining)
    waiters.add(wake)
  })
  return openPorts.size > 0
}

export function onPanelOpenChange(
  listener: (windowId: number, open: boolean) => void,
): () => void {
  changeListeners.add(listener)
  return () => changeListeners.delete(listener)
}

// ── 패널 쪽 ──

/**
 * 패널이 열려 있는 동안 백그라운드 포트를 쥐고 있는다. 포트가 끊기면(서비스 워커 재시작)
 * 다시 연다. 패널이 닫히면 페이지와 함께 포트가 끊겨 백그라운드가 닫힘으로 둔다.
 */
export function connectPanelPresence(windowId: number): () => void {
  let stopped = false
  let port: Browser.runtime.Port | null = null
  let retry: ReturnType<typeof setTimeout> | null = null

  function open(): void {
    const current = browser.runtime.connect({ name: PANEL_PORT_NAME })
    port = current
    current.onDisconnect.addListener(() => {
      if (stopped || port !== current) return
      port = null
      retry = setTimeout(open, PANEL_RECONNECT_DELAY_MS)
    })
    try {
      current.postMessage({ type: 'panel/open', windowId })
    } catch {
      // 막 끊긴 포트 — 끊김 알림이 다시 열기를 맡는다.
    }
  }

  open()
  return () => {
    stopped = true
    if (retry) clearTimeout(retry)
    port?.disconnect()
    port = null
  }
}
