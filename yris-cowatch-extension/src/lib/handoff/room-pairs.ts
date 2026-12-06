import type { ZodType } from 'zod'
import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { isExtensionPage } from '@/lib/extension-sender'
import {
  isVideoIdOf,
  providerOf,
  watchUrlOf,
  type Provider,
} from '@/lib/ott/providers'
import { openTabPanel } from '@/lib/tab-panel'
import {
  roomRequestSchema,
  type RoomCurrentRequest,
  type RoomOpenTabRequest,
  type RoomOpenTabResponse,
  type RoomTabResponse,
} from '@/schemas/messages'
import {
  ROOMS_BY_TAB_KEY,
  ROOMS_HANDOFFS_KEY,
  ROOMS_REVERTS_KEY,
  roomsByTabSchema,
  roomsHandoffsSchema,
  roomsRevertsSchema,
  type RoomsByTab,
  type RoomsHandoffs,
  type RoomsReverts,
} from '@/schemas/room-pairs'

/**
 * 방 짝 기록과 처리기 다섯(SPEC-FDH-234-ext-handoff §2 「방 짝 처리기」 · ARCH §4·§5.5 · LD-11·LD-13).
 *
 * `rooms.byTab`·`rooms.handoffs`·`rooms.reverts`의 읽기·쓰기는 **한 줄 대기열**로 차례로 한다 —
 * 같은 방 넘김이 겹쳐도 넷플릭스 탭은 하나다(ARCH §4 불변식). 한 칸 안에서 읽고, 바뀐 키만 한 번의
 * `chrome.storage.session.set`으로 쓴다.
 *
 * 패널은 방의 넷플릭스 탭에만 붙는다(`lib/tab-panel.ts`) — 방 하나에 탭 하나, 탭 하나에 패널 하나.
 */

/** 같은 탭·같은 영상 번호 되돌림을 거르는 시간(LD-13). */
export const REVERT_DEDUP_MS = 60_000

/** 넷플릭스 주소를 모르는 넘김의 예비 탭 주소 — 패널이 입장 응답의 주소로 옮긴다. */
const BLANK_URL = 'about:blank'

interface Pairs {
  byTab: RoomsByTab
  handoffs: RoomsHandoffs
  reverts: RoomsReverts
}

/** `open-room` 하나 — 창은 보낸 탭의 창이다. */
export interface HandOffRequest {
  roomId: string
  ottUrl: string | null
  windowId: number
  /** 보낸 웹 탭 — 넘김 기록에 남겨 패널이 「로그인」으로 연 탭인지 가린다. */
  fromTabId?: number
}

export interface RoomPairs {
  handOff(request: HandOffRequest): Promise<void>
  stop(): void
}

/** 기록이 없거나 모양이 틀리면 빈 기록으로 본다 — 쓰는 쪽은 이 파일 하나다. */
function parseRecord<T>(schema: ZodType<Record<string, T>>, value: unknown) {
  const parsed = schema.safeParse(value ?? {})
  return parsed.success ? parsed.data : {}
}

async function readPairs(): Promise<Pairs> {
  const stored = await browser.storage.session.get([
    ROOMS_BY_TAB_KEY,
    ROOMS_HANDOFFS_KEY,
    ROOMS_REVERTS_KEY,
  ])
  return {
    byTab: parseRecord(roomsByTabSchema, stored[ROOMS_BY_TAB_KEY]),
    handoffs: parseRecord(roomsHandoffsSchema, stored[ROOMS_HANDOFFS_KEY]),
    reverts: parseRecord(roomsRevertsSchema, stored[ROOMS_REVERTS_KEY]),
  }
}

/** 바뀐 키만 한 번에 쓴다 — 바뀌지 않은 키에 변경 이벤트를 내지 않는다. */
async function writePairs(next: Partial<Pairs>): Promise<void> {
  const items: Record<string, unknown> = {}
  if (next.byTab) items[ROOMS_BY_TAB_KEY] = next.byTab
  if (next.handoffs) items[ROOMS_HANDOFFS_KEY] = next.handoffs
  if (next.reverts) items[ROOMS_REVERTS_KEY] = next.reverts
  if (Object.keys(items).length > 0) await browser.storage.session.set(items)
}

function without<T>(
  record: Record<string, T>,
  keep: (key: string, value: T) => boolean,
): Record<string, T> {
  return Object.fromEntries(
    Object.entries(record).filter(([key, value]) => keep(key, value)),
  )
}

/** 그 방과 짝지은 탭 ID. 방 하나에 탭 하나다. */
function tabOf(byTab: RoomsByTab, roomId: string): number | null {
  const entry = Object.entries(byTab).find(([, value]) => value === roomId)
  return entry ? Number(entry[0]) : null
}

/** 닫힌 탭이면 `null` — 서비스 워커가 잠든 사이 닫힌 탭의 짝이 남아 있을 수 있다. */
async function readTab(tabId: number): Promise<Browser.tabs.Tab | null> {
  try {
    return (await browser.tabs.get(tabId)) ?? null
  } catch {
    return null
  }
}

/** 그 탭을 활성 탭으로, 그 창을 포커스 창으로. `url`을 주면 주소도 바꾼다(같은 주소면 다시 읽음). */
async function bringToFront(
  tab: Browser.tabs.Tab,
  url?: string,
): Promise<void> {
  if (tab.id === undefined) return
  await browser.tabs.update(
    tab.id,
    url ? { url, active: true } : { active: true },
  )
  await browser.windows.update(tab.windowId, { focused: true })
}

/** 같은 방을 다시 받아도 `at`이 늘 바뀌게 한다 — 같은 ms 안의 두 넘김도 패널이 알아챈다. */
function nextAt(previous: number | undefined): number {
  return Math.max(Date.now(), (previous ?? 0) + 1)
}

/**
 * 탭 스크립트(OTT 탭 안의 이 확장)가 보냈으면 그 탭 주소의 OTT. 패널·웹 페이지·OTT 밖은 `null`
 * (SPEC-FDH-409-extension §2.4).
 */
function ottTabScriptOf(
  sender: Browser.runtime.MessageSender,
): { tabId: number; provider: Provider } | null {
  if (sender.id !== browser.runtime.id) return null
  const tabId = sender.tab?.id
  const provider = providerOf(sender.url)
  if (typeof tabId !== 'number' || provider === null) return null
  return { tabId, provider }
}

function createQueue() {
  let tail: Promise<unknown> = Promise.resolve()
  return function enqueue<T>(task: () => Promise<T>): Promise<T> {
    const result = tail.then(task)
    tail = result.catch((error: unknown) => {
      console.warn('[yris] 방 짝 처리 오류', error)
    })
    return result
  }
}

/**
 * 짝 기록 대기열과 처리기 다섯, 탭 이벤트를 건다(백그라운드). `handOff`는 `open-room` 처리기
 * (`external.ts`)가 부른다. `stop()`은 시험에서 처리기를 걷는 데 쓴다.
 */
export function startRoomPairs(): RoomPairs {
  const enqueue = createQueue()

  function handOff({ roomId, ottUrl, windowId, fromTabId }: HandOffRequest) {
    // 여기부터 콜백 둘까지가 웹의 클릭 활성화가 살아 있는 구간이다(`openTabPanel`). 짝을 읽은 뒤에
    // 탭을 만들면 콜백이 두 단계가 돼 패널이 열리지 않으므로, 짝 읽기와 예비 탭 만들기를 함께
    // 시작하고 각 콜백에서 바로 패널을 연다.
    // ponytail: 짝이 있는 방을 다시 받을 때마다 예비 탭을 만들었다 닫는다. 눈에 띄면 서비스 워커
    // 메모리에 짝 사본을 두고 있을 때만 건너뛴다(워커가 막 뜬 넘김은 사본이 없어 이 길이 남는다).
    browser.storage.session.get(ROOMS_BY_TAB_KEY, (stored) => {
      const pairedTabId = tabOf(
        parseRecord(roomsByTabSchema, stored?.[ROOMS_BY_TAB_KEY]),
        roomId,
      )
      if (pairedTabId !== null) openTabPanel(pairedTabId)
    })
    const spare = new Promise<Browser.tabs.Tab | undefined>((resolve) => {
      browser.tabs.create(
        {
          windowId,
          url:
            ottUrl !== null && providerOf(ottUrl) !== null ? ottUrl : BLANK_URL,
          active: false,
        },
        (tab: Browser.tabs.Tab | undefined) => {
          if (tab?.id !== undefined) openTabPanel(tab.id)
          resolve(tab)
        },
      )
    })

    return enqueue(async () => {
      const spareTab = await spare
      const pairs = await readPairs()
      const pairedTabId = tabOf(pairs.byTab, roomId)
      const pairedTab = pairedTabId === null ? null : await readTab(pairedTabId)
      // 같은 방 다시 넘김·「패널 다시 열기」 — 예비 탭은 닫고 짝 탭을 앞으로, 주소는 그대로(SD-14).
      if (pairedTab && spareTab?.id !== undefined) {
        await browser.tabs.remove(spareTab.id)
      }
      const tab = pairedTab ?? spareTab
      if (tab?.id === undefined) return
      const previous = pairs.handoffs[tab.id]
      await writePairs({
        // 닫힌 탭의 남은 짝은 버리고 예비 탭과 짝짓는다.
        byTab: pairedTab
          ? undefined
          : {
              ...without(pairs.byTab, (_, value) => value !== roomId),
              [tab.id]: roomId,
            },
        handoffs: {
          ...without(pairs.handoffs, (_, handoff) => handoff.roomId !== roomId),
          [tab.id]: {
            roomId,
            at: nextAt(previous?.at),
            needsTab: pairedTab
              ? (previous?.needsTab ?? false)
              : providerOf(ottUrl) === null,
            ...(fromTabId === undefined ? {} : { fromTabId }),
          },
        },
      })
      // 짝 기록을 쓴 뒤에 앞으로 가져온다 — 패널은 탭이 보일 때 떠서 자기 탭의 기록부터 읽는다.
      await bringToFront(tab)
    })
  }

  function openTab({
    roomId,
    url,
  }: RoomOpenTabRequest): Promise<RoomOpenTabResponse | null> {
    if (providerOf(url) === null) {
      return Promise.resolve({ error: 'invalid-url' })
    }
    return enqueue(async () => {
      const pairs = await readPairs()
      const pairedTabId = tabOf(pairs.byTab, roomId)
      const pairedTab = pairedTabId === null ? null : await readTab(pairedTabId)
      // 짝 탭이 없으면 열지 않는다 — 패널이 그 탭에 붙어 있어, 탭이 없으면 요청할 패널도 없다.
      if (pairedTab?.id === undefined) return null
      await bringToFront(pairedTab, url)
      const handoff = pairs.handoffs[pairedTab.id]
      if (handoff?.needsTab) {
        await writePairs({
          handoffs: {
            ...pairs.handoffs,
            [pairedTab.id]: { ...handoff, needsTab: false },
          },
        })
      }
      return { tabId: pairedTab.id }
    })
  }

  function currentRoom({ tabId }: RoomCurrentRequest): Promise<string | null> {
    return enqueue(async () => (await readPairs()).byTab[tabId] ?? null)
  }

  function roomTab(roomId: string): Promise<RoomTabResponse> {
    return enqueue(async () => {
      const tabId = tabOf((await readPairs()).byTab, roomId)
      return tabId === null ? null : { tabId }
    })
  }

  function forget(roomId: string): Promise<void> {
    return enqueue(async () => {
      const pairs = await readPairs()
      const byTab = without(pairs.byTab, (_, value) => value !== roomId)
      const handoffs = without(
        pairs.handoffs,
        (_, handoff) => handoff.roomId !== roomId,
      )
      await writePairs({
        byTab:
          Object.keys(byTab).length < Object.keys(pairs.byTab).length
            ? byTab
            : undefined,
        handoffs:
          Object.keys(handoffs).length < Object.keys(pairs.handoffs).length
            ? handoffs
            : undefined,
      })
    })
  }

  /** 보낸 탭 OTT의 코드 식에 맞는 회차 코드만 그 OTT 재생 화면으로 되돌린다(SPEC-FDH-409-extension §2.4). */
  function revert(
    tabId: number,
    provider: Provider,
    videoId: string,
  ): Promise<void> {
    if (!isVideoIdOf(provider, videoId)) return Promise.resolve()
    return enqueue(async () => {
      const pairs = await readPairs()
      if (!pairs.byTab[tabId]) return
      const last = pairs.reverts[tabId]
      const now = Date.now()
      const isRepeat =
        last?.videoId === videoId && now - last.at < REVERT_DEDUP_MS
      if (isRepeat) return
      // 활성 탭은 바꾸지 않는다 — 보던 화면에서 회차만 원래대로 돌아온다.
      await browser.tabs.update(tabId, { url: watchUrlOf(provider, videoId) })
      await writePairs({
        reverts: { ...pairs.reverts, [tabId]: { videoId, at: now } },
      })
    })
  }

  const handleMessage = (
    message: unknown,
    sender: Browser.runtime.MessageSender,
    sendResponse: (response?: unknown) => void,
  ): true | undefined => {
    const parsed = roomRequestSchema.safeParse(message)
    if (!parsed.success) return undefined
    const request = parsed.data
    if (request.type === 'tab/revert') {
      const from = ottTabScriptOf(sender)
      if (from !== null) {
        void revert(from.tabId, from.provider, request.videoId).catch(() => {})
      }
      return undefined
    }
    if (!isExtensionPage(sender)) return undefined
    const respond = (work: Promise<unknown>, fallback: unknown) => {
      void work.then(sendResponse, () => sendResponse(fallback))
      return true as const
    }
    switch (request.type) {
      case 'room/forget':
        void forget(request.roomId).catch(() => {})
        return undefined
      case 'room/open-tab':
        return respond(openTab(request), null)
      case 'room/current':
        return respond(currentRoom(request), null)
      case 'room/tab':
        return respond(roomTab(request.roomId), null)
    }
  }

  const handleTabRemoved = (tabId: number) => {
    void enqueue(async () => {
      const pairs = await readPairs()
      const key = String(tabId)
      await writePairs({
        byTab:
          key in pairs.byTab
            ? without(pairs.byTab, (k) => k !== key)
            : undefined,
        handoffs:
          key in pairs.handoffs
            ? without(pairs.handoffs, (k) => k !== key)
            : undefined,
        reverts:
          key in pairs.reverts
            ? without(pairs.reverts, (k) => k !== key)
            : undefined,
      })
    }).catch(() => {})
  }

  /** 프리렌더 등으로 탭이 바뀌면 짝과 되돌림 기록을 새 탭 ID로 옮긴다. */
  const handleTabReplaced = (addedTabId: number, removedTabId: number) => {
    void enqueue(async () => {
      const pairs = await readPairs()
      const removed = String(removedTabId)
      const roomId = pairs.byTab[removed]
      const handoff = pairs.handoffs[removed]
      const revertEntry = pairs.reverts[removed]
      await writePairs({
        byTab: roomId
          ? {
              ...without(pairs.byTab, (k) => k !== removed),
              [addedTabId]: roomId,
            }
          : undefined,
        handoffs: handoff
          ? {
              ...without(pairs.handoffs, (k) => k !== removed),
              [addedTabId]: handoff,
            }
          : undefined,
        reverts: revertEntry
          ? {
              ...without(pairs.reverts, (k) => k !== removed),
              [addedTabId]: revertEntry,
            }
          : undefined,
      })
    }).catch(() => {})
  }

  browser.runtime.onMessage.addListener(handleMessage)
  browser.tabs.onRemoved.addListener(handleTabRemoved)
  browser.tabs.onReplaced.addListener(handleTabReplaced)

  return {
    handOff,
    stop() {
      browser.runtime.onMessage.removeListener(handleMessage)
      browser.tabs.onRemoved.removeListener(handleTabRemoved)
      browser.tabs.onReplaced.removeListener(handleTabReplaced)
    },
  }
}
