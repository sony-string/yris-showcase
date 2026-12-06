import { z, type ZodType } from 'zod'
import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { providerOf } from '@/lib/ott/providers'

/**
 * OTT 탭 통로(SPEC-FDH-234-ext-shell §2 「넷플릭스 탭 통로」 · §3.3 · ARCH §5.3 · SPEC-FDH-409-extension §2.4).
 *
 * 패널 쪽 `connectTab`과 탭 스크립트 쪽 `onPanelConnect`가 포트 `yris-player`로 잇는 저수준 통로다.
 * 메시지 모양은 부르는 쪽이 Zod 스키마로 넘긴다(플레이어 메시지 정본은 ext-player, ARCH §5.6).
 *
 * 포트 위에는 이 파일만 아는 봉투를 싣는다 — 탭 쪽이 받자마자 `open`을 보내야 패널이 「이어짐」
 * (`onConnect`)을 알 수 있다. 크롬은 받는 쪽이 없어도 포트를 먼저 주고 끊김을 나중에 알린다.
 */

export const TAB_CHANNEL_PORT = 'yris-player'

export type TabDisconnectReason =
  'no-receiver' | 'tab-closed' | 'disconnected' | 'left-ott'

export interface TabChannel<In, Out> {
  send(message: Out): void
  onMessage(cb: (message: In) => void): () => void
  onConnect(cb: () => void): () => void
  onDisconnect(cb: (reason: TabDisconnectReason) => void): () => void
  close(): void
}

const envelopeSchema = z.discriminatedUnion('kind', [
  z.strictObject({ kind: z.literal('open') }),
  z.strictObject({ kind: z.literal('message'), message: z.unknown() }),
])

type Envelope = z.infer<typeof envelopeSchema>

const NO_RECEIVER = 'Receiving end does not exist'

/**
 * OTT 주소인가(`providerOf`, SPEC-FDH-409-extension §2.4). host 권한이 없는 주소는 `tab.url`이 오지
 * 않는다 — 주소가 없으면 OTT 밖이다(SPEC §8).
 */
function isOttUrl(url: string | undefined): boolean {
  return providerOf(url) !== null
}

function createListeners<F extends (...args: never[]) => void>() {
  const listeners = new Set<F>()
  return {
    add(listener: F): () => void {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    emit(...args: Parameters<F>): void {
      for (const listener of [...listeners]) listener(...args)
    },
    clear: () => listeners.clear(),
  }
}

/** 봉투를 풀고 넘겨받은 스키마로 검사한다. 틀리면 버리고 기록만 남긴다. */
function readMessage<In>(
  envelope: Extract<Envelope, { kind: 'message' }>,
  incoming: ZodType<In>,
): { ok: true; message: In } | { ok: false } {
  const parsed = incoming.safeParse(envelope.message)
  if (parsed.success) return { ok: true, message: parsed.data }
  console.warn('[yris] 탭 통로: 모양이 틀린 메시지를 버렸다', envelope.message)
  return { ok: false }
}

function safePost(port: Browser.runtime.Port | null, envelope: Envelope) {
  try {
    port?.postMessage(envelope)
  } catch {
    // 막 끊긴 포트 — 끊김 알림이 곧 온다.
  }
}

async function readTab(tabId: number): Promise<Browser.tabs.Tab | null> {
  try {
    return (await browser.tabs.get(tabId)) ?? null
  } catch {
    return null
  }
}

/**
 * 패널 쪽 끝 — 그 탭의 탭 스크립트와 잇는다.
 *
 * - 받는 쪽 없음(`no-receiver`): 그 탭 읽기가 끝나면(`complete`) 다시 잇는다
 * - 같은 OTT 페이지 새로 읽기(`disconnected`): 읽기가 끝나면 다시 잇고 `onConnect`
 * - OTT 밖(`left-ott`): OTT(넷플릭스·TVING·쿠팡플레이)로 돌아와 읽기가 끝나면 다시 잇는다
 * - 탭 닫힘(`tab-closed`): 통로를 끝낸다
 */
export function connectTab<In, Out>(
  tabId: number,
  incoming: ZodType<In>,
): TabChannel<In, Out> {
  const messageListeners = createListeners<(message: In) => void>()
  const connectListeners = createListeners<() => void>()
  const disconnectListeners =
    createListeners<(reason: TabDisconnectReason) => void>()

  let port: Browser.runtime.Port | null = null
  let state: 'connecting' | 'connected' | 'waiting' | 'closed' = 'connecting'
  let lastReason: TabDisconnectReason | null = null

  function disconnectWith(reason: TabDisconnectReason): void {
    lastReason = reason
    disconnectListeners.emit(reason)
  }

  function finish(reason: TabDisconnectReason): void {
    if (state === 'closed') return
    state = 'closed'
    detach()
    disconnectWith(reason)
  }

  function open(): void {
    state = 'connecting'
    const current = browser.tabs.connect(tabId, { name: TAB_CHANNEL_PORT })
    port = current
    current.onMessage.addListener((raw: unknown) => {
      if (port !== current) return
      const envelope = envelopeSchema.safeParse(raw)
      if (!envelope.success) {
        console.warn('[yris] 탭 통로: 알 수 없는 봉투를 버렸다', raw)
        return
      }
      if (envelope.data.kind === 'open') {
        if (state !== 'connecting') return
        state = 'connected'
        lastReason = null
        connectListeners.emit()
        return
      }
      const read = readMessage(envelope.data, incoming)
      if (read.ok) messageListeners.emit(read.message)
    })
    current.onDisconnect.addListener(() => {
      if (port !== current) return
      const lastError = browser.runtime.lastError?.message
      port = null
      void handleDisconnect(lastError)
    })
  }

  /** 포트가 끊겼고 사유(새로 읽기·이탈·닫힘)를 아직 정하지 못했다. */
  let reasonPending = false

  async function handleDisconnect(lastError: string | undefined) {
    if (state === 'closed') return
    state = 'waiting'
    if (lastError?.includes(NO_RECEIVER)) {
      // 확장 설치·업데이트 전에 연 탭 — 탭을 새로 읽으면 새 탭 스크립트가 뜬다(SPEC §8).
      disconnectWith('no-receiver')
      return
    }
    reasonPending = true
    const tab = await readTab(tabId)
    // 읽기 완료(`complete`)가 먼저 와서 사유를 이미 정했으면 둔다.
    if (!reasonPending || state !== 'waiting') return
    reasonPending = false
    if (!tab) {
      finish('tab-closed')
      return
    }
    disconnectWith(isOttUrl(tab.url) ? 'disconnected' : 'left-ott')
  }

  const handleUpdated = (
    updatedTabId: number,
    changeInfo: { status?: string },
    tab: Browser.tabs.Tab,
  ) => {
    if (updatedTabId !== tabId || state !== 'waiting') return
    if (changeInfo.status !== 'complete') return
    const onOtt = isOttUrl(tab.url)
    if (reasonPending) {
      reasonPending = false
      disconnectWith(onOtt ? 'disconnected' : 'left-ott')
    } else if (!onOtt && lastReason !== 'left-ott') {
      // 끊길 때는 아직 OTT 주소였는데 읽기가 끝나 보니 OTT 밖이다.
      disconnectWith('left-ott')
    }
    if (onOtt) open()
  }

  const handleRemoved = (removedTabId: number) => {
    if (removedTabId === tabId) finish('tab-closed')
  }

  function detach(): void {
    browser.tabs.onUpdated.removeListener(handleUpdated)
    browser.tabs.onRemoved.removeListener(handleRemoved)
    const current = port
    port = null
    current?.disconnect()
  }

  browser.tabs.onUpdated.addListener(handleUpdated)
  browser.tabs.onRemoved.addListener(handleRemoved)
  open()

  return {
    send(message) {
      if (state === 'connected') safePost(port, { kind: 'message', message })
    },
    onMessage: (cb) => messageListeners.add(cb),
    onConnect: (cb) => connectListeners.add(cb),
    onDisconnect: (cb) => disconnectListeners.add(cb),
    close() {
      if (state === 'closed') return
      state = 'closed'
      detach()
      messageListeners.clear()
      connectListeners.clear()
      disconnectListeners.clear()
    },
  }
}

/** 탭 쪽 통로 하나(포트 하나). 이미 이어진 채로 처리기에 넘어간다. */
function createTabSideChannel<In, Out>(
  port: Browser.runtime.Port,
  incoming: ZodType<In>,
): TabChannel<In, Out> {
  const messageListeners = createListeners<(message: In) => void>()
  const disconnectListeners =
    createListeners<(reason: TabDisconnectReason) => void>()
  let connected = true

  port.onMessage.addListener((raw: unknown) => {
    const envelope = envelopeSchema.safeParse(raw)
    if (!envelope.success || envelope.data.kind !== 'message') return
    const read = readMessage(envelope.data, incoming)
    if (read.ok) messageListeners.emit(read.message)
  })
  port.onDisconnect.addListener(() => {
    if (!connected) return
    connected = false
    // 탭 쪽 끊김 사유는 하나다 — 패널이 닫혔든 확장이 바뀌었든 이 통로는 끝났다.
    disconnectListeners.emit('disconnected')
  })

  return {
    send(message) {
      if (connected) safePost(port, { kind: 'message', message })
    },
    onMessage: (cb) => messageListeners.add(cb),
    // 탭 쪽 통로는 처리기에 넘어갈 때 이미 이어져 있어 다시 알릴 일이 없다.
    onConnect: () => () => {},
    onDisconnect: (cb) => disconnectListeners.add(cb),
    close() {
      if (!connected) return
      connected = false
      port.disconnect()
      messageListeners.clear()
      disconnectListeners.clear()
    },
  }
}

/**
 * 탭 스크립트 쪽 끝 — 패널이 이을 때마다 포트마다 `handler`를 따로 부른다(SD-22, 탭마다 패널).
 * 이 확장의 것이 아니거나 이름이 다른 포트는 받지 않는다.
 */
export function onPanelConnect<In, Out>(
  incoming: ZodType<In>,
  handler: (channel: TabChannel<In, Out>) => void,
): void {
  browser.runtime.onConnect.addListener((port: Browser.runtime.Port) => {
    if (port.name !== TAB_CHANNEL_PORT) return
    if (port.sender?.id !== browser.runtime.id) {
      port.disconnect()
      return
    }
    const channel = createTabSideChannel<In, Out>(port, incoming)
    // `open`을 먼저 보내야 처리기가 곧바로 보내는 메시지(`player/ready`) 앞에 선다.
    safePost(port, { kind: 'open' })
    handler(channel)
  })
}
