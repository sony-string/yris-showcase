import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import {
  AccountUnavailableError,
  onAccountChange,
  subscribeAccount,
} from '@/lib/account'
import { apiFetch } from '@/lib/api-fetch'
import { closeRoom } from '@/lib/handoff/ext-room'
import { getRejoinWait, setRejoinWait } from '@/lib/handoff/rejoin-wait'
import { closeLoginTabAfterRejoin } from '@/lib/handoff/web-lobby'
import { providerOf } from '@/lib/ott/providers'
import { hasPlayed, playerChannel } from '@/lib/player-channel'
import { readPanelTabId } from '@/lib/tab-panel'
import { hasIdentity, type Account } from '@/schemas/account'
import { problemSchema } from '@/schemas/auth'
import { roomCurrentResponseSchema } from '@/schemas/messages'
import { participationsSchema, roomEntrySchema } from '@/schemas/room-entry'
import {
  ROOMS_HANDOFFS_KEY,
  roomsHandoffsSchema,
  type TabHandoff,
} from '@/schemas/room-pairs'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'

/**
 * 패널 방 고르기와 멱등 입장(SPEC-FDH-234-ext-handoff §2 「패널 방 고르기」·「멱등 입장」 · §5 ·
 * LD-4 · LD-14 · SD-7 · SD-13 · SD-14).
 *
 * 패널은 탭 하나에 붙어 있고(`lib/tab-panel.ts`) 고를 방은 그 탭과 짝지은 방 하나다. 짝이 없으면
 * P00이다.
 *
 * 고르는 때는 셋이다 — 패널이 열려 `account` 첫 값을 읽을 때, 계정이 회원·비회원으로 바뀌었는데 보이는
 * 방에 스냅샷이 없을 때(계정이 바뀌면 골격이 목록을 비우므로 이 경우다), 이 탭 `rooms.handoffs`의
 * `at`이 마지막으로 처리한 값과 다르거나 패널 첫 읽기 때 방금(`HANDOFF_FRESH_MS`) 쓴 값일 때(넘김).
 * 새 고르기는 앞 요청을 취소하고 가장 최근 결과만 반영한다(ARCH §7). 목록·화면은 골격 저장소
 * 동작과 ext-room `closeRoom`으로만 바꾼다.
 */

/** 입장·참여 목록 응답 제한(ext-shell 재발급 제한과 같음). */
export const JOIN_TIMEOUT_MS = 10_000

/**
 * 패널이 처음 읽은 이 탭 `handoffs.at`이 이 시간 안이면 방금 온 넘김으로 본다. 백그라운드는
 * 짝 기록을 쓴 뒤 탭을 앞으로 가져오고 패널은 탭이 보일 때 뜬다 — 기록이 패널의 첫 읽기보다 먼저
 * 끝나 변경 이벤트가 오지 않으므로 「다른 `at`」으로는 넘김을 알 수 없다. 크롬이 패널 열기를 받는
 * 클릭 활성화(5초, SD-10)에 패널이 뜨는 시간을 더해도 넉넉하도록 입장 제한과 같은 10초로 둔다.
 */
export const HANDOFF_FRESH_MS = 10_000

function isFreshHandoff(at: number): boolean {
  return Date.now() - at <= HANDOFF_FRESH_MS
}

/**
 * `handoff` = 넘겨받은 방을 참여 목록 확인 없이 고름(§5.1 ①). `identity` = 회원 ↔ 비회원으로 바뀐 뒤
 * 다시 고름 — 새 신원의 참여 목록에 보던 방이 없어도 짝을 잊지 않는다. 웹에서 다시 참여해 넘겨받을 때
 * 새 탭이 아니라 이 탭에 이어지게 하려는 것이다.
 */
type PickKind = 'normal' | 'handoff' | 'identity'

/** 고르기 요청이 겹치면 넘김 > 신원 바뀜 > 보통 순으로 남긴다. */
const PICK_PRIORITY: Record<PickKind, number> = {
  normal: 0,
  identity: 1,
  handoff: 2,
}

interface RoomPicker {
  retry(): void
}

let activePicker: RoomPicker | null = null

/** 「다시 시도」(입장 오류) — 마지막 고르기를 같은 방식으로 다시 한다. */
export function retryRoomPick(): void {
  activePicker?.retry()
}

const store = () => useOpenRoomsStore.getState()

function readHandoff(value: unknown, tabId: number): TabHandoff | null {
  const parsed = roomsHandoffsSchema.safeParse(value ?? {})
  return parsed.success ? (parsed.data[String(tabId)] ?? null) : null
}

async function readTabHandoff(tabId: number): Promise<TabHandoff | null> {
  const stored = await browser.storage.session.get(ROOMS_HANDOFFS_KEY)
  return readHandoff(stored[ROOMS_HANDOFFS_KEY], tabId)
}

/** LD-4 — 이 탭과 짝지은 방. 묻지 못하면 없음으로 본다. */
async function currentRoomOf(tabId: number): Promise<string | null> {
  try {
    const response: unknown = await browser.runtime.sendMessage({
      type: 'room/current',
      tabId,
    })
    const parsed = roomCurrentResponseSchema.safeParse(response ?? null)
    return parsed.success ? parsed.data : null
  } catch {
    return null
  }
}

function forgetRoom(roomId: string): void {
  void Promise.resolve(
    browser.runtime.sendMessage({ type: 'room/forget', roomId }),
  ).catch(() => {})
}

/** 앞선 고르기가 취소되거나 10초가 지나면 끊는다. */
async function within<T>(
  parent: AbortSignal,
  work: (signal: AbortSignal) => Promise<T>,
): Promise<T> {
  const controller = new AbortController()
  const abort = () => controller.abort()
  parent.addEventListener('abort', abort)
  const timer = setTimeout(abort, JOIN_TIMEOUT_MS)
  try {
    return await work(controller.signal)
  } finally {
    clearTimeout(timer)
    parent.removeEventListener('abort', abort)
  }
}

async function readBody(response: Response): Promise<unknown> {
  try {
    return JSON.parse(await response.text())
  } catch {
    return null
  }
}

async function fetchParticipations(signal: AbortSignal): Promise<string[]> {
  return within(signal, async (limited) => {
    const response = await apiFetch('cowatch', '/v1/participations', {
      signal: limited,
    })
    if (response.status !== 200) {
      throw new Error(`참여 목록을 받지 못했다 (HTTP ${response.status})`)
    }
    const body = participationsSchema.parse(await readBody(response))
    return body.items.map((item) => item.roomId)
  })
}

async function requestJoin(
  roomId: string,
  signal: AbortSignal,
): Promise<{ status: number; body: unknown }> {
  return within(signal, async (limited) => {
    // 확장은 joinCode를 싣지 않는다 — 이미 참여자라 코드 없이 통과한다(계약 4-2·4-3).
    const response = await apiFetch(
      'cowatch',
      `/v1/rooms/${encodeURIComponent(roomId)}/join`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: '{}',
        signal: limited,
      },
    )
    return { status: response.status, body: await readBody(response) }
  })
}

function problemType(body: unknown): string | null {
  const parsed = problemSchema.safeParse(body)
  return parsed.success ? parsed.data.type : null
}

/**
 * 패널이 열려 있는 동안 방 고르기를 띄운다(`useRoomPicker`가 부른다). 돌려준 함수로 걷는다.
 */
export function startRoomPicker(): () => void {
  let stopped = false
  const tabId = readPanelTabId()
  let initialized = false
  /**
   * 마지막으로 처리한 이 탭 `handoffs.at`. 패널을 열 때 있던 값은 `HANDOFF_FRESH_MS` 안일 때만
   * 넘김이다 — 오래된 기록은 툴바로 다시 연 패널일 뿐이다.
   */
  let lastProcessedAt: number | null = null
  /** 첫 읽기가 끝나기 전에 온 `at`. */
  let earlyAt: number | null = null
  let account: Account | null = null
  let pending: PickKind | null = 'normal'
  let lastKind: PickKind = 'normal'
  let generation = 0
  let controller: AbortController | null = null

  function requestPick(kind: PickKind): void {
    pending =
      pending !== null && PICK_PRIORITY[pending] > PICK_PRIORITY[kind]
        ? pending
        : kind
    runPending()
  }

  function runPending(): void {
    if (stopped || !initialized) return
    if (account === null || pending === null) return
    const kind = pending
    pending = null
    lastKind = kind
    void pick(kind, account)
  }

  /**
   * `fromTabId`는 이 입장이 넘김일 때 `open-room`을 보낸 웹 탭이다 — 들어가는 데 성공하면 그 탭이 비회원
   * 안내의 「로그인」으로 연 탭인지 보고 닫는다(입장이 실패하면 안내를 봐야 해서 그대로 둔다).
   */
  async function join(
    roomId: string,
    needsTab: boolean,
    signal: AbortSignal,
    isStale: () => boolean,
    fromTabId?: number,
  ): Promise<void> {
    let result: { status: number; body: unknown }
    try {
      result = await requestJoin(roomId, signal)
    } catch (error) {
      if (isStale()) return
      // 계정이 끊겼다 — 오류 화면 없이 방을 목록에 두고 계정 상태 화면(P24·P25·P26)을 따른다.
      if (error instanceof AccountUnavailableError) return
      store().setEntryResult('entry-error')
      return
    }
    if (isStale()) return

    if (result.status === 200) {
      const entry = roomEntrySchema.safeParse(result.body)
      if (!entry.success) {
        store().setEntryResult('entry-error')
        return
      }
      store().setSnapshot(roomId, entry.data)
      const ottUrl = entry.data.sync?.ott.url
      // 생성 직후 넘김(웹이 주소를 몰랐음) — 빈 채로 열린 탭을 입장 응답의 주소로 옮긴다(ARCH §5.1).
      if (needsTab && ottUrl != null && providerOf(ottUrl) !== null)
        playerChannel.openTab(roomId, ottUrl)
      void closeLoginTabAfterRejoin(roomId, fromTabId, tabId)
      return
    }

    const type = problemType(result.body)
    if (result.status === 403 && type === 'kicked') {
      closeRoom(roomId, 'kicked')
      return
    }
    const isEnded =
      (result.status === 404 && type === 'room-not-found') ||
      (result.status === 409 && type === 'room-ended')
    if (isEnded) {
      closeRoom(roomId, 'ended')
      store().setEntryResult('entry-ended')
      return
    }
    store().setEntryResult('entry-error')
  }

  async function pick(kind: PickKind, pickedAccount: Account): Promise<void> {
    const pickGeneration = ++generation
    controller?.abort()
    const current = new AbortController()
    controller = current
    const isStale = () => stopped || pickGeneration !== generation
    store().setEntryResult(null)
    // 다시 참여를 기다리는 표시는 방을 보이게 되거나 기다리지 않기로 정할 때만 걷는다 — 고르는 동안 걷으면
    // 소개 화면이 잠깐 보인다.
    let keepsWaiting = false

    try {
      // 탭에 붙지 않은 패널(주소에 탭이 없음)은 고를 방이 없다.
      const handoff = tabId === null ? null : await readTabHandoff(tabId)
      if (isStale()) return
      // 회원·비회원이면 참여 목록을 보고 입장한다. 그 밖이면 짝만 보고 계정 상태 화면을 따른다.
      let identified = hasIdentity(pickedAccount.state)
      let roomId: string | null =
        kind === 'handoff' ? (handoff?.roomId ?? null) : null

      if (roomId === null && tabId !== null) {
        roomId = await currentRoomOf(tabId)
        if (isStale()) return
        if (roomId !== null && identified) {
          try {
            const participating = await fetchParticipations(current.signal)
            if (isStale()) return
            // 참여 목록에 없는 방은 짝에서 잊는다(§2). 회원 ↔ 비회원으로 바뀐 뒤면 짝을 두고
            // 웹에서 다시 참여하기를 기다린다.
            if (!participating.includes(roomId)) {
              if (kind === 'identity') {
                // 이유는 고르는 지금의 계정으로 — 바뀌는 사이 연결 실패가 끼어도 흔들리지 않는다.
                const waiting = getRejoinWait()
                const known = waiting?.roomId === roomId ? waiting : null
                setRejoinWait({
                  reason:
                    pickedAccount.state === 'signed-in' ? 'login' : 'logout',
                  roomId,
                  title: known?.title ?? null,
                  played: known?.played ?? false,
                })
                keepsWaiting = true
              } else forgetRoom(roomId)
              roomId = null
            }
          } catch (error) {
            if (isStale()) return
            if (!(error instanceof AccountUnavailableError)) {
              store().setEntryResult('entry-error')
              return
            }
            // 판정 사이 계정이 끊겼다 — 로그인이 아닐 때처럼 짝만 본다.
            identified = false
          }
        }
      }

      if (!keepsWaiting) setRejoinWait(null)
      if (roomId === null) {
        store().markPicked()
        return
      }
      store().show(roomId)
      store().markPicked()
      if (!identified) return
      // 넘겨받은 방의 탭이 주소를 기다리는 중이면 입장 응답의 주소로 옮긴다.
      const needsTab = handoff?.roomId === roomId && handoff.needsTab
      const fromTabId =
        kind === 'handoff' && handoff?.roomId === roomId
          ? handoff.fromTabId
          : undefined
      await join(roomId, needsTab, current.signal, isStale, fromTabId)
    } catch (error) {
      if (isStale()) return
      console.warn('[yris] 방 고르기 실패', error)
      store().setEntryResult('entry-error')
    }
  }

  const handleStorageChanged = (changes: {
    [key: string]: Browser.storage.StorageChange
  }) => {
    const change = changes[ROOMS_HANDOFFS_KEY]
    if (!change || tabId === null) return
    const next = readHandoff(change.newValue, tabId)
    if (!next) return
    if (!initialized) {
      earlyAt = next.at
      return
    }
    // `needsTab`만 바뀐 쓰기(같은 `at`)는 넘김이 아니다.
    if (next.at === lastProcessedAt) return
    lastProcessedAt = next.at
    requestPick('handoff')
  }

  // 계정 신호는 바뀜 알림을 목록 비우기 · 계정 알림보다 먼저 보낸다. 짝을 남기는 바뀜(같은 사람의 회원 ↔
  // 비회원)이면 목록이 비기 전에 보이던 방(없으면 이미 기다리던 방)으로 기다림을 곧바로 건다 — 새 신원의 참여
  // 목록을 확인할 때까지는 이유 없이(로딩) 둬 소개 화면이 먼저 깜빡이지 않게 한다. 그 방의 통로가 아직 살아
  // 있어 영상을 찾았는지도 지금 읽는다. 짝을 두지 않는 바뀜이면 기다림을 걷는다.
  const offAccountChange = onAccountChange((_next, _prev, { keepsPair }) => {
    if (!keepsPair) {
      setRejoinWait(null)
      return
    }
    const visible = store().rooms[0]
    const waiting = getRejoinWait()
    if (visible) {
      setRejoinWait({
        reason: null,
        roomId: visible.roomId,
        title: visible.snapshot?.title ?? null,
        played: hasPlayed(visible.roomId),
      })
    } else if (waiting) {
      setRejoinWait({ ...waiting, reason: null })
    }
  })

  const unsubscribeAccount = subscribeAccount((next) => {
    const previous = account
    account = next
    if (previous === null) {
      runPending()
      return
    }
    // 회원·비회원 uid가 생기거나 바뀌었다(로그아웃 상태 uid는 `null`). 회원 ↔ 비회원도 다른 계정이라
    // 골격이 목록을 비우고, 새 신원의 참여 목록으로 다시 고른다.
    const becameIdentified = next.uid !== null && previous.uid !== next.uid
    // 기다림이 걸려 있으면(짝을 남기는 바뀜, 또는 연결 실패를 거쳐 같은 계정으로 돌아옴) 짝을 그대로 두고
    // 다시 고른다.
    // 같은 계정이 다시 로그인했고 보던 방에 스냅샷이 있으면 그 방을 둔다(SD-7).
    if (becameIdentified && !store().rooms[0]?.snapshot)
      requestPick(getRejoinWait() !== null ? 'identity' : 'normal')
  })

  void (async () => {
    browser.storage.session.onChanged.addListener(handleStorageChanged)
    const initial = tabId === null ? null : await readTabHandoff(tabId)
    if (stopped) return
    lastProcessedAt = initial?.at ?? null
    initialized = true
    if (earlyAt !== null && earlyAt !== lastProcessedAt) {
      // 첫 읽기와 겹쳐 쓰인 넘김 — 읽은 값보다 새 `at`이 변경 이벤트로 먼저 왔다.
      lastProcessedAt = earlyAt
      pending = 'handoff'
    } else if (initial && isFreshHandoff(initial.at)) {
      // 기록이 패널의 첫 읽기보다 먼저 끝났다 — 변경 이벤트로는 알 수 없는 넘김.
      pending = 'handoff'
    }
    runPending()
  })()

  const picker: RoomPicker = {
    retry: () => requestPick(lastKind),
  }
  activePicker = picker

  return () => {
    stopped = true
    generation++
    controller?.abort()
    setRejoinWait(null)
    offAccountChange()
    unsubscribeAccount()
    browser.storage.session.onChanged.removeListener(handleStorageChanged)
    if (activePicker === picker) activePicker = null
  }
}
