import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { env } from '@/lib/env'
import { isExtensionPage } from '@/lib/extension-sender'
import { readAccessTokenClaims } from '@/lib/jwt'
import { noTrackHeaders } from '@/lib/no-track'
import { VISITOR_HEADER, getVisitorId } from '@/lib/visitor-id'
import type {
  Account,
  IdentifiedState,
  UnavailableState,
} from '@/schemas/account'
import {
  problemSchema,
  refreshResponseSchema,
  storedAuthSchema,
  type StoredAuth,
} from '@/schemas/auth'
import {
  getTokenRequestSchema,
  type GetTokenResponse,
} from '@/schemas/messages'

/**
 * 백그라운드 전용 토큰 관리(SPEC-FDH-234-ext-shell §2 「토큰 받기」·「쿠키 감시」 · LD-1 · SD-7).
 *
 * AT 재발급은 서비스 워커 한 곳에서만 하고(확장 안 동시 1건, ARCH §4 불변식), 결과는
 * `chrome.storage.session`의 `auth`·`account`로 알린다. 패널은 `auth/get-token`으로 받는다.
 *
 * 신원은 쿠키로 정한다 — 회원 쿠키 `yris_rt`가 있으면 회원(`POST /auth/refresh`), 없거나 거절되면
 * 비회원 쿠키 `yris_grt`로 비회원(`POST /auth/guest`, 본문 없음), 둘 다 없으면 로그아웃이다.
 * 비회원은 웹이 나이 확인을 받고 만든다. 확장은 쿠키가 있을 때 같은 비회원으로 다시 받기만 한다.
 */

/** 만료 여유 — 이만큼 넘게 남은 AT는 서버를 부르지 않고 준다. */
export const EXPIRY_MARGIN_MS = 30_000
/** 401 `refresh-rejected` 뒤 쿠키를 다시 보는 대기(SD-7 경합 재확인). */
export const RACE_RECHECK_MS = 300
/** 재발급 응답 제한 — 넘으면 요청을 취소하고 연결 실패로 본다. */
export const REFRESH_TIMEOUT_MS = 10_000
/** 로그인 쿠키. 읽는 주소는 `<core>/auth/refresh`(쿠키 `Path=/auth`). */
export const RT_COOKIE = 'yris_rt'
/** 비회원 쿠키. 읽는 주소는 `<core>/auth/guest`(쿠키 `Path=/auth`). */
export const GUEST_COOKIE = 'yris_grt'
/**
 * 한 번의 재발급에서 쿠키가 바뀌어 다시 판정하는 횟수 상한. 쿠키 알림마다 다시 보내므로 바깥에서 쿠키가
 * 쉬지 않고 바뀌어도 서비스 워커가 끝없이 돌지 않게 막는다. 넘기면 연결 실패로 두고 「다시 시도」를 기다린다.
 */
const MAX_ROUNDS = 3

const AUTH_KEY = 'auth'
const ACCOUNT_KEY = 'account'

type RefreshOutcome =
  | { kind: 'ok'; accessToken: string; uid: string; expiresAt: number }
  | { kind: 'rejected' }
  | { kind: 'reconsent' }
  | { kind: 'unreachable'; detail: string }

/** 쿠키로 정한 신원 하나로 토큰을 받아 본 결과. 쿠키가 둘 다 없으면 `identity`가 `null`이다. */
type Attempt =
  { identity: IdentifiedState; outcome: RefreshOutcome } | { identity: null }

function refreshUrl(): string {
  return `${env.coreApiBaseUrl}/auth/refresh`
}

function guestUrl(): string {
  return `${env.coreApiBaseUrl}/auth/guest`
}

async function readCookie(url: string, name: string): Promise<string | null> {
  const cookie = await browser.cookies.get({ url, name })
  return cookie?.value ?? null
}

function readRtCookie(): Promise<string | null> {
  return readCookie(refreshUrl(), RT_COOKIE)
}

function readGuestCookie(): Promise<string | null> {
  return readCookie(guestUrl(), GUEST_COOKIE)
}

/** core 주소 `url`로 가는 `name` 쿠키인가 — 도메인 쿠키(`.yris.live`)도 받는다. */
function isCoreCookie(
  cookie: Browser.cookies.Cookie,
  name: string,
  url: string,
): boolean {
  if (cookie.name !== name) return false
  const { hostname, pathname } = new URL(url)
  const domain = cookie.domain.replace(/^\./, '')
  const domainMatches = hostname === domain || hostname.endsWith(`.${domain}`)
  return domainMatches && pathname.startsWith(cookie.path)
}

async function readStoredAuth(): Promise<StoredAuth | null> {
  const stored = await browser.storage.session.get(AUTH_KEY)
  const parsed = storedAuthSchema.safeParse(stored[AUTH_KEY])
  return parsed.success ? parsed.data : null
}

async function readAccountState(): Promise<Account['state'] | null> {
  const stored = await browser.storage.session.get(ACCOUNT_KEY)
  const value = stored[ACCOUNT_KEY] as { state?: unknown } | undefined
  return typeof value?.state === 'string'
    ? (value.state as Account['state'])
    : null
}

/** 회원·비회원 토큰 받기 성공 — `auth`와 `account`를 **한 번의 저장**으로 쓴다(SPEC §5). */
async function writeIdentified(
  state: IdentifiedState,
  outcome: Extract<RefreshOutcome, { kind: 'ok' }>,
): Promise<void> {
  const auth: StoredAuth = {
    accessToken: outcome.accessToken,
    expiresAt: outcome.expiresAt,
  }
  const account: Account = { state, uid: outcome.uid }
  await browser.storage.session.set({
    [AUTH_KEY]: auth,
    [ACCOUNT_KEY]: account,
  })
}

async function writeUnavailable(state: UnavailableState): Promise<void> {
  await browser.storage.session.remove(AUTH_KEY)
  const account: Account = { state, uid: null }
  await browser.storage.session.set({ [ACCOUNT_KEY]: account })
}

function firstLine(text: string): string {
  return text.split(/\r?\n/, 1)[0] ?? ''
}

function problemType(text: string): string | null {
  try {
    const parsed = problemSchema.safeParse(JSON.parse(text))
    return parsed.success ? parsed.data.type : null
  } catch {
    return null
  }
}

/** 번호 읽기를 기다리되, 요청 제한이 먼저 끝나면 번호 없이 간다. */
function visitorIdWithin(signal: AbortSignal): Promise<string | null> {
  return Promise.race([
    getVisitorId(),
    new Promise<null>((resolve) => {
      signal.addEventListener('abort', () => resolve(null), { once: true })
    }),
  ])
}

/**
 * `POST /auth/refresh` 한 번. 10초 안에 본문까지 오지 않으면 취소한다. 방문자 번호와 거부 표시는
 * 사건 기록에만 쓰이는 헤더라, 번호가 없어도 재발급은 그대로 나간다.
 */
function sendRefresh(): Promise<RefreshOutcome> {
  return sendIssue(refreshUrl(), (status, type) => {
    if (status === 401 && type === 'refresh-rejected') return 'rejected'
    if (status === 403 && type === 'reconsent-required') return 'reconsent'
    return null
  })
}

/**
 * `POST /auth/guest` 한 번 — 본문 없이 보내 비회원 쿠키의 같은 비회원으로 받는다. 쿠키가 무효면 서버는
 * 나이 확인을 요구한다(400 `age-confirmation-required`). 확장은 비회원을 새로 만들지 않으므로 이것은
 * 로그아웃과 같다. 제한·헤더는 `POST /auth/refresh`와 같다.
 */
function sendGuest(): Promise<RefreshOutcome> {
  return sendIssue(guestUrl(), (status, type) =>
    status === 400 && type === 'age-confirmation-required' ? 'rejected' : null,
  )
}

/** 토큰 받기 요청 한 번. `classify`는 200이 아닌 응답 가운데 거절·재동의를 가른다. 나머지는 연결 실패다. */
async function sendIssue(
  url: string,
  classify: (
    status: number,
    type: string | null,
  ) => 'rejected' | 'reconsent' | null,
): Promise<RefreshOutcome> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), REFRESH_TIMEOUT_MS)
  try {
    const visitorId = await visitorIdWithin(controller.signal)
    const response = await fetch(url, {
      method: 'POST',
      credentials: 'include',
      headers: {
        ...(visitorId ? { [VISITOR_HEADER]: visitorId } : {}),
        ...noTrackHeaders(),
      },
      signal: controller.signal,
    })
    const receivedAt = Date.now()
    const text = await response.text()
    if (response.status === 200) {
      return readRefreshBody(text, receivedAt)
    }
    const kind = classify(response.status, problemType(text))
    if (kind) return { kind }
    return {
      kind: 'unreachable',
      detail: `${response.status} ${firstLine(text)}`,
    }
  } catch (error) {
    return {
      kind: 'unreachable',
      detail: error instanceof Error ? error.message : String(error),
    }
  } finally {
    clearTimeout(timer)
  }
}

function readRefreshBody(text: string, receivedAt: number): RefreshOutcome {
  const malformed: RefreshOutcome = {
    kind: 'unreachable',
    detail: `200 ${firstLine(text)}`,
  }
  let body: unknown
  try {
    body = JSON.parse(text)
  } catch {
    return malformed
  }
  const parsed = refreshResponseSchema.safeParse(body)
  if (!parsed.success) return malformed
  // JWT 본문 파싱 실패도 응답 모양 다름과 같이 연결 실패다(SPEC §8).
  const claims = readAccessTokenClaims(parsed.data.accessToken)
  if (!claims) return malformed
  return {
    kind: 'ok',
    accessToken: parsed.data.accessToken,
    uid: claims.sub,
    // 서버·로컬 시계 차이를 피해 수명(`exp` − `iat`)만 받아 온 시각에 더한다(케이스 11).
    expiresAt: receivedAt + (claims.exp - claims.iat) * 1000,
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

/** 토큰 관리 하나의 상태 — 서비스 워커가 다시 뜨면 새로 만든다(SPEC §8). */
function createTokenManager() {
  /** 진행 중인 재발급. 확장 안 동시 1건(ARCH §4 불변식). */
  let inFlight: Promise<GetTokenResponse> | null = null
  /** 진행 중인 재발급이 지금 어느 신원으로 받고 있는가 — 쿠키 알림이 그 응답을 낡게 하는지 가른다. */
  let issuing: IdentifiedState | null = null
  /**
   * 진행 중인 재발급의 응답을 낡게 하는 쿠키 변화(로그아웃·비회원으로 받는 중의 로그인·비회원 쿠키
   * 사라짐)마다 늘린다 — 늦게 온 응답을 버리고 지금 쿠키로 다시 판정하는 표식(ARCH §7).
   */
  let cookieEpoch = 0
  /**
   * 마지막으로 끝난 재발급이 반영한 표식 값 — 이보다 뒤의 쿠키 변화(낡음 검사를 지나 저장하는 사이에 온
   * 알림)는 그 재발급이 보지 못했으니 끝난 뒤 한 번 더 받는다.
   */
  let settledEpoch = 0
  /** 자기 재발급이 남긴 쿠키 값 — 이 값의 설정 알림은 무시한다(케이스 30). */
  let selfCookieValue: string | null = null
  /** 자기 비회원 재발급이 남긴 비회원 쿠키 값 — 같은 까닭으로 무시한다. */
  let selfGuestCookieValue: string | null = null

  async function refreshMember(before: string): Promise<RefreshOutcome> {
    let outcome = await sendRefresh()
    if (outcome.kind === 'rejected') {
      // 웹이 몇 ms 앞서 같은 쿠키로 재발급했으면 쿠키가 이미 바뀌어 있다(SD-7). 한 번만 다시 보낸다.
      await sleep(RACE_RECHECK_MS)
      const after = await readRtCookie()
      if (after && after !== before) outcome = await sendRefresh()
    }
    return outcome
  }

  /** 지금 쿠키로 신원을 정해 토큰을 한 번 받아 본다 — 회원 쿠키가 먼저다. */
  async function attempt(): Promise<Attempt> {
    issuing = null
    const rt = await readRtCookie()
    if (rt) {
      issuing = 'signed-in'
      const outcome = await refreshMember(rt)
      // 거절된 회원 쿠키는 로그아웃과 같다 — 비회원 쿠키가 있으면 그 비회원으로 돌아간다.
      if (outcome.kind !== 'rejected') return { identity: 'signed-in', outcome }
    }
    const guest = await readGuestCookie()
    if (!guest) return { identity: null }
    issuing = 'guest'
    return { identity: 'guest', outcome: await sendGuest() }
  }

  /** 응답을 기다리는 사이 그 신원의 쿠키가 사라졌거나 응답을 낡게 하는 쿠키 알림이 왔는가. */
  async function isStale(result: Attempt, epoch: number): Promise<boolean> {
    if (result.identity === 'signed-in') {
      selfCookieValue = await readRtCookie()
      return epoch !== cookieEpoch || !selfCookieValue
    }
    if (result.identity === 'guest') {
      selfGuestCookieValue = await readGuestCookie()
      return epoch !== cookieEpoch || !selfGuestCookieValue
    }
    return epoch !== cookieEpoch
  }

  async function refresh(): Promise<GetTokenResponse> {
    try {
      for (let round = 1; ; round++) {
        const epoch = cookieEpoch
        const result = await attempt()
        if (!(await isStale(result, epoch))) {
          settledEpoch = epoch
          return await applyResult(result)
        }
        // 응답이 오기 전에 로그인·로그아웃됐다 — 늦게 온 응답으로 신원을 덮어쓰지 않고(ARCH §7) 지금
        // 쿠키로 다시 받는다. 상한을 넘기면 쿠키가 남아 있어도 판정을 멈추고 연결 실패로 둔다 — 기다리던
        // 다시 판정도 걷는다.
        if (round >= MAX_ROUNDS) {
          settledEpoch = cookieEpoch
          console.warn('[yris] 재발급 실패: 받는 사이 쿠키가 계속 바뀌었습니다')
          await writeUnavailable('unreachable')
          return { state: 'unreachable' }
        }
      }
    } finally {
      issuing = null
    }
  }

  async function applyResult(result: Attempt): Promise<GetTokenResponse> {
    if (result.identity === null) {
      await writeUnavailable('signed-out')
      return { state: 'signed-out' }
    }
    const { identity, outcome } = result
    switch (outcome.kind) {
      case 'ok':
        await writeIdentified(identity, outcome)
        return { accessToken: outcome.accessToken }
      case 'rejected':
        await writeUnavailable('signed-out')
        return { state: 'signed-out' }
      case 'reconsent':
        await writeUnavailable('reconsent-required')
        return { state: 'reconsent-required' }
      case 'unreachable':
        // 서버 거절과 네트워크 오류의 구분은 개발자 기록에만 남긴다(ARCH §3).
        console.warn(`[yris] 재발급 실패: ${outcome.detail}`)
        await writeUnavailable('unreachable')
        return { state: 'unreachable' }
    }
  }

  /** 저장된 AT와 상관없이 다시 받는다. 진행 중이면 같은 결과를 함께 받는다. */
  function renew(): Promise<GetTokenResponse> {
    inFlight ??= refresh()
      .catch((error: unknown) => {
        console.warn('[yris] 재발급 처리 오류', error)
        return writeUnavailable('unreachable').then((): GetTokenResponse => ({
          state: 'unreachable',
        }))
      })
      .finally(() => {
        inFlight = null
      })
    return inFlight
  }

  /**
   * 쿠키가 바뀌어 신원을 다시 판정한다. 진행 중인 재발급이 있으면 그 응답을 낡게 하고, 그 재발급이 이
   * 변화를 보지 못한 채 끝나면 끝난 뒤 한 번 더 받는다.
   */
  function reresolve(): Promise<GetTokenResponse> {
    const needed = ++cookieEpoch
    if (!inFlight) return renew()
    return inFlight.then((response) =>
      settledEpoch >= needed ? response : renew(),
    )
  }

  /** 저장된 AT를 주거나, 필요하면 재발급한다. 진행 중이면 같은 결과를 함께 받는다. */
  async function getToken(rejected?: string): Promise<GetTokenResponse> {
    const auth = await readStoredAuth()
    const isFresh =
      auth !== null && auth.expiresAt - Date.now() > EXPIRY_MARGIN_MS
    const isRejected = rejected !== undefined && auth?.accessToken === rejected
    if (auth && isFresh && !isRejected) return { accessToken: auth.accessToken }
    return renew()
  }

  async function handleRtChange(
    info: Browser.cookies.CookieChangeInfo,
  ): Promise<void> {
    if (info.removed) {
      // 회전(재발급)은 지우고 바로 새로 심는 `overwrite`다 — 로그아웃이 아니다(케이스 27).
      if (info.cause === 'overwrite') return
      // 로그아웃 — 비회원 쿠키가 있으면 같은 비회원으로, 없으면 로그아웃으로 다시 판정한다. 회원 AT는
      // 곧바로 버린다 — 다시 판정하는 사이 패널이 회원 AT를 받지 않고 그 결과를 기다린다.
      const pending = reresolve()
      await browser.storage.session.remove(AUTH_KEY)
      await pending
      return
    }
    // 자기 재발급이 심은 값, 또는 진행 중인 회원 재발급과 겹친 값은 무시한다 — 재동의 필요에서도
    // core-api는 쿠키를 새로 심어서, 무시하지 않으면 재발급이 끝없이 이어진다(SPEC §2).
    if (issuing === 'signed-in' || info.cookie.value === selfCookieValue) return
    if (inFlight) {
      // 비회원으로 받는 중에 웹에서 로그인했다 — 그 응답을 버리고 회원으로 다시 받는다.
      await reresolve()
      return
    }
    const state = await readAccountState()
    if (
      state === 'signed-out' ||
      state === 'reconsent-required' ||
      state === 'guest'
    ) {
      // 웹에서 로그인·동의하면 패널이 그 상태로 바뀌는 근거(US-5 AC6·AC7). 비회원도 회원이 된다.
      await renew()
    }
  }

  async function handleGuestChange(
    info: Browser.cookies.CookieChangeInfo,
  ): Promise<void> {
    if (info.removed) {
      if (info.cause === 'overwrite') return
      if (inFlight) {
        // 비회원으로 받는 중에 비회원 쿠키가 사라졌다 — 그 응답을 버리고 다시 판정한다.
        if (issuing !== 'signed-in') await reresolve()
        return
      }
      if ((await readAccountState()) === 'guest') await reresolve()
      return
    }
    // 자기 재발급이 심은 값과 진행 중인 재발급과 겹친 값은 무시한다(회원 쿠키와 같은 까닭).
    if (inFlight || info.cookie.value === selfGuestCookieValue) return
    // 웹에서 비회원으로 참여하면 로그아웃이던 패널이 그 비회원이 된다. 회원이면 회원이 먼저다.
    if ((await readAccountState()) === 'signed-out') await renew()
  }

  async function handleCookieChange(
    info: Browser.cookies.CookieChangeInfo,
  ): Promise<void> {
    if (isCoreCookie(info.cookie, RT_COOKIE, refreshUrl())) {
      await handleRtChange(info)
    } else if (isCoreCookie(info.cookie, GUEST_COOKIE, guestUrl())) {
      await handleGuestChange(info)
    }
  }

  return { getToken, handleCookieChange }
}

type TokenManager = ReturnType<typeof createTokenManager>

/** 서비스 워커에 띄운 토큰 관리 하나 — 백그라운드 안의 다른 일도 이것으로 토큰을 받는다. */
let backgroundManager: TokenManager | null = null

/**
 * 백그라운드 안에서 토큰을 받는다. 관리를 하나 더 만들면 재발급이 겹치므로 띄운 것을 함께 쓴다.
 * 아직 띄우지 않았으면 `unreachable`이다.
 */
export function getBackgroundToken(): Promise<GetTokenResponse> {
  if (!backgroundManager) return Promise.resolve({ state: 'unreachable' })
  return backgroundManager.getToken()
}

/**
 * 토큰 관리를 띄운다 — 쿠키 감시와 `auth/get-token` 처리기를 건다. 돌려준 함수로 걷는다.
 *
 * 처리기는 확장 페이지가 보낸 요청에만 답한다. 넷플릭스 탭 스크립트는 토큰을 받지 않는다(LD-1).
 */
export function startTokenManager(): () => void {
  const manager = createTokenManager()
  backgroundManager = manager

  const handleCookieChanged = (info: Browser.cookies.CookieChangeInfo) => {
    void manager.handleCookieChange(info)
  }

  const handleMessage = (
    message: unknown,
    sender: Browser.runtime.MessageSender,
    sendResponse: (response: GetTokenResponse) => void,
  ): true | undefined => {
    const request = getTokenRequestSchema.safeParse(message)
    if (!request.success || !isExtensionPage(sender)) return undefined
    void manager.getToken(request.data.rejected).then(sendResponse)
    return true
  }

  browser.cookies.onChanged.addListener(handleCookieChanged)
  browser.runtime.onMessage.addListener(handleMessage)
  return () => {
    if (backgroundManager === manager) backgroundManager = null
    browser.cookies.onChanged.removeListener(handleCookieChanged)
    browser.runtime.onMessage.removeListener(handleMessage)
  }
}
