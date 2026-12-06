import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  accountSchema,
  type Account,
  type AccountState,
  type UnavailableState,
} from '@/schemas/account'

/**
 * 계정 상태 신호(SPEC-FDH-234-ext-shell §2 「계정 신호와 패널 화면」 · §3.3 · ARCH §5.3).
 *
 * 값은 백그라운드가 쓰는 `chrome.storage.session`의 `account`이고, 패널은 읽고 구독만 한다(LD-1).
 * 변경 이벤트를 한 곳에서 받아 `useAccount`·`subscribeAccount`·`onAccountChange`에 나눠 준다.
 */

const ACCOUNT_KEY = 'account'

/** 회원도 비회원도 아닌 상태에서 토큰·API를 부르면 던진다. 네트워크 요청은 나가지 않았다. */
export class AccountUnavailableError extends Error {
  readonly state: UnavailableState

  constructor(state: UnavailableState) {
    super(`계정 상태가 ${state}라 요청하지 않았습니다.`)
    this.name = 'AccountUnavailableError'
    this.state = state
  }
}

function parseAccount(value: unknown): Account | null {
  const parsed = accountSchema.safeParse(value)
  return parsed.success ? parsed.data : null
}

/** 저장된 계정 상태. 크롬을 막 켜 아직 판정 전이면 `null`이다. */
export async function readAccount(): Promise<Account | null> {
  const stored = await browser.storage.session.get(ACCOUNT_KEY)
  return parseAccount(stored[ACCOUNT_KEY])
}

/** `useAccount`가 주는 값 — 첫 값을 읽기 전(또는 판정 전)은 `checking`. */
export interface AccountView {
  state: AccountState | 'checking'
  uid: string | null
}

type AccountListener = (account: Account) => void

/**
 * 계정 바뀜의 성격. `keepsPair`는 같은 사람의 회원 ↔ 비회원 바뀜(웹 로그인·로그아웃)이라 넷플릭스 탭과
 * 방의 짝을 둔다는 뜻이다 — 웹에서 다시 참여해 넘겨받으면 같은 탭에 이어진다. 회원 번호가 바뀌었거나
 * 회원 ↔ 회원·비회원 ↔ 비회원이면 거짓이다.
 */
export interface AccountChange {
  keepsPair: boolean
}

type AccountChangeListener = (
  next: { uid: string },
  prev: { uid: string },
  change: AccountChange,
) => void

const CHECKING: AccountView = { state: 'checking', uid: null }

let started = false
let current: Account | null = null
let view: AccountView = CHECKING
/**
 * 이 패널이 직전에 본 회원·비회원 — 로그아웃을 거쳐도 남는다(SPEC §2, 케이스 44·45). 회원과 비회원은
 * 서버에서 다른 사람이라 회원 ↔ 비회원도 계정 바뀜이다.
 */
let lastIdentity: { uid: string; state: AccountState } | null = null
/** 이 패널이 마지막으로 본 회원 번호 — 비회원을 거쳐 다른 회원이 됐는지 가른다. */
let lastMemberUid: string | null = null
const accountListeners = new Set<AccountListener>()
const changeListeners = new Set<AccountChangeListener>()
const viewListeners = new Set<() => void>()

function apply(next: Account): void {
  current = next
  view = { state: next.state, uid: next.uid }
  if (next.uid !== null) {
    const prev = lastIdentity
    lastIdentity = { uid: next.uid, state: next.state }
    const memberChanged =
      next.state === 'signed-in' &&
      lastMemberUid !== null &&
      lastMemberUid !== next.uid
    if (next.state === 'signed-in') lastMemberUid = next.uid
    if (prev !== null && prev.uid !== next.uid) {
      // 다른 계정(회원 ↔ 비회원 포함)이 됐다 — 구독자를 부른 뒤 연 방 목록을 비운다(같은 계정이면 둔다, SD-7).
      const change = { keepsPair: prev.state !== next.state && !memberChanged }
      for (const listener of [...changeListeners]) {
        listener({ uid: next.uid }, { uid: prev.uid }, change)
      }
      useOpenRoomsStore.getState().clear()
    }
  }
  for (const listener of [...accountListeners]) listener(next)
  for (const listener of [...viewListeners]) listener()
}

function handleStorageChanged(changes: {
  [key: string]: Browser.storage.StorageChange
}): void {
  const change = changes[ACCOUNT_KEY]
  if (!change) return
  const next = parseAccount(change.newValue)
  // 같은 값으로 다시 쓰여도(크롬은 보통 알리지 않음) 두 번 알리지 않는다.
  if (!next || (next.state === current?.state && next.uid === current.uid))
    return
  apply(next)
}

/** 처음 쓰일 때 저장소 구독을 건다. 패널 하나에 한 번이다. */
function ensureStarted(): void {
  if (started) return
  started = true
  browser.storage.session.onChanged.addListener(handleStorageChanged)
  void readAccount().then((account) => {
    // 첫 읽기가 끝나기 전에 변경 이벤트가 먼저 왔으면 그 값이 더 새롭다.
    if (account && current === null) apply(account)
  })
}

/** 계정 상태를 구독한다. 이미 아는 값이 있으면 곧바로 한 번 부른다. */
export function subscribeAccount(listener: AccountListener): () => void {
  ensureStarted()
  accountListeners.add(listener)
  if (current) listener(current)
  return () => accountListeners.delete(listener)
}

/**
 * 회원·비회원 `uid`가 이 패널이 직전에 본 `uid`와 다를 때 1회 부른다(회원 ↔ 비회원 포함). 골격은
 * 구독자를 부른 뒤 연 방 목록을 비운다. 같은 계정으로 다시 로그인하면 부르지 않는다. 세 번째 인자는
 * 짝을 둘지(`AccountChange`)다.
 */
export function onAccountChange(listener: AccountChangeListener): () => void {
  ensureStarted()
  changeListeners.add(listener)
  return () => changeListeners.delete(listener)
}

/** `useSyncExternalStore`용 — `hooks/use-account.ts`가 쓴다. */
export function subscribeAccountView(listener: () => void): () => void {
  ensureStarted()
  viewListeners.add(listener)
  return () => viewListeners.delete(listener)
}

export function getAccountView(): AccountView {
  return view
}

/** 시험용 — 모듈 상태와 구독을 처음으로 되돌린다. */
export function resetAccountSignal(): void {
  if (started) {
    browser.storage.session.onChanged.removeListener(handleStorageChanged)
  }
  started = false
  current = null
  view = CHECKING
  lastIdentity = null
  lastMemberUid = null
  accountListeners.clear()
  changeListeners.clear()
  viewListeners.clear()
}
