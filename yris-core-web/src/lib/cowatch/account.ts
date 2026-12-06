import { readAccessTokenClaims } from '@/lib/cowatch/jwt'
import type { Account, AccountState, UnavailableState } from '@/schemas/account'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'

/**
 * 계정 상태 신호 — 확장 `lib/account.ts`와 같은 이름·모양이고, 값은 웹 세션(`useAuthStore`의 토큰)에서
 * 만든다(SPEC-FDH-344-chat-web §3.1). 토큰이 있으면 `signed-in`·`uid`는 토큰의 `sub`, 없으면
 * `signed-out`이다. 부팅 재발급이 끝나기 전은 판정 전(`checking`)이다.
 *
 * 웹: 회원 토큰이 없고 비회원 토큰(`useGuestSessionStore`)이 있으면 `guest`·`uid`는 비회원 토큰의 `sub`다.
 * 회원 토큰이 있으면 늘 회원이다.
 *
 * 세션이 바뀌는 곳은 웹 공용 래퍼(`lib/api-client.ts`)의 재발급·로그아웃이고, 여기는 그 저장소를
 * 구독해 `useAccount`·`subscribeAccount`·`onAccountChange`에 나눠 준다.
 */

/** 회원도 비회원도 아닌 상태에서 토큰·API를 부르면 던진다. 네트워크 요청은 나가지 않았다. */
export class AccountUnavailableError extends Error {
  readonly state: UnavailableState

  constructor(state: UnavailableState) {
    super(`계정 상태가 ${state}라 요청하지 않았습니다.`)
    this.name = 'AccountUnavailableError'
    this.state = state
  }
}

/** 토큰 본문의 `sub` — 없거나 읽지 못하면 `null`. */
function subOf(token: string | null): string | null {
  return token ? (readAccessTokenClaims(token)?.sub ?? null) : null
}

/** 세션 값에서 계정 상태 — 판정 전이면 `null`. 본문을 읽지 못하는 토큰은 로그인이 아니다. */
function accountOf(
  state: { accessToken: string | null; isSessionResolved: boolean },
  guestToken: string | null,
): Account | null {
  if (!state.isSessionResolved) return null
  if (state.accessToken) {
    const uid = subOf(state.accessToken)
    return uid
      ? { state: 'signed-in', uid }
      : { state: 'signed-out', uid: null }
  }
  // 웹: 회원 토큰이 없으면 비회원 토큰을 본다.
  const guestUid = subOf(guestToken)
  return guestUid
    ? { state: 'guest', uid: guestUid }
    : { state: 'signed-out', uid: null }
}

function readSession(): Account | null {
  return accountOf(
    useAuthStore.getState(),
    useGuestSessionStore.getState().accessToken,
  )
}

/** 지금 계정 상태. 부팅 재발급이 끝나기 전이면 `null`이다. */
export async function readAccount(): Promise<Account | null> {
  return readSession()
}

/** `useAccount`가 주는 값 — 판정 전은 `checking`. */
export interface AccountView {
  state: AccountState | 'checking'
  uid: string | null
}

type AccountListener = (account: Account) => void
type AccountChangeListener = (
  next: { uid: string },
  prev: { uid: string },
) => void

const CHECKING: AccountView = { state: 'checking', uid: null }

let stopWatching: (() => void) | null = null
let current: Account | null = null
let view: AccountView = CHECKING
/**
 * 직전에 본 회원·비회원 uid — 로그아웃을 거쳐도 남는다(확장과 같다). 회원과 비회원은 서버에서 다른 사람이라
 * 회원 ↔ 비회원도 계정 바뀜이다.
 */
let lastIdentityUid: string | null = null
const accountListeners = new Set<AccountListener>()
const changeListeners = new Set<AccountChangeListener>()
const viewListeners = new Set<() => void>()

function apply(next: Account): void {
  current = next
  view = { state: next.state, uid: next.uid }
  if (next.uid !== null) {
    const prev = lastIdentityUid
    lastIdentityUid = next.uid
    if (prev !== null && prev !== next.uid) {
      // 다른 계정(회원 ↔ 비회원 포함)이 됐다 — 구독자를 부른 뒤 연 방 목록을 비운다(같은 계정이면 둔다).
      for (const listener of [...changeListeners]) {
        listener({ uid: next.uid }, { uid: prev })
      }
      useOpenRoomsStore.getState().clear()
    }
  }
  for (const listener of [...accountListeners]) listener(next)
  for (const listener of [...viewListeners]) listener()
}

function handleSession(): void {
  const next = readSession()
  // 토큰 갱신처럼 계정이 그대로면 알리지 않는다.
  if (!next || (next.state === current?.state && next.uid === current.uid))
    return
  apply(next)
}

/** 처음 쓰일 때 세션 구독을 건다 — 웹: 회원·비회원 저장소 둘 다. */
function ensureStarted(): void {
  if (stopWatching) return
  const stopMember = useAuthStore.subscribe(handleSession)
  const stopGuest = useGuestSessionStore.subscribe(handleSession)
  stopWatching = () => {
    stopMember()
    stopGuest()
  }
  handleSession()
}

/** 계정 상태를 구독한다. 이미 아는 값이 있으면 곧바로 한 번 부른다. */
export function subscribeAccount(listener: AccountListener): () => void {
  ensureStarted()
  accountListeners.add(listener)
  if (current) listener(current)
  return () => accountListeners.delete(listener)
}

/**
 * 회원·비회원 `uid`가 직전에 본 `uid`와 다를 때 1회 부른다(회원 ↔ 비회원 포함). 같은 계정으로 다시 로그인하면
 * 부르지 않는다.
 */
export function onAccountChange(listener: AccountChangeListener): () => void {
  ensureStarted()
  changeListeners.add(listener)
  return () => changeListeners.delete(listener)
}

/** `useSyncExternalStore`용 — `use-account.ts`가 쓴다. */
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
  stopWatching?.()
  stopWatching = null
  current = null
  view = CHECKING
  lastIdentityUid = null
  accountListeners.clear()
  changeListeners.clear()
  viewListeners.clear()
}
