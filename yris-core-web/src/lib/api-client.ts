import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { readAccessTokenClaims } from '@/lib/cowatch/jwt'
import { noTrackHeaders } from '@/lib/no-track'
import { requestReconsent } from '@/lib/reconsent-gate'
import { clearSessionHint, markSessionHint } from '@/lib/session-hint'
import {
  rememberVisitorId,
  VISITOR_ID_HEADER,
  visitorIdHeaders,
} from '@/lib/visitor-id'
import {
  ERROR_TYPES,
  problemDetailSchema,
  type PendingPolicy,
  type ProblemDetail,
} from '@/schemas/problem-detail'
import {
  guestStartSchema,
  guestTokenResponseSchema,
  refreshResponseSchema,
} from '@/schemas/auth'
import { useAuthStore } from '@/stores/auth-store'
import { useGuestSessionStore } from '@/stores/guest-session-store'

/**
 * 공용 fetch 래퍼 (SPEC-FDH-28-auth-fe §3.5 · `context/auth.md` FE 공통 규칙).
 *
 * **소유는 이 슬라이스, 소비는 전 슬라이스**다. 페이지 코드는 토큰도 재시도 정책도 만지지 않는다 —
 * 401 복구·403 재동의 게이트가 호출부마다 흩어지면 「refresh 묶음은 동시에 하나」가 구조적으로
 * 성립하지 않는다.
 *
 * 그 한 묶음 안에서 재발급 요청은 **최대 2건**이다(SPEC-FDH-234-web-refresh · SD-7). 첫 응답이
 * 401 `refresh-rejected`일 때만 짧게 기다린 뒤 1회 다시 보낸다 — 확장이 같은 쿠키로 몇 ms 먼저
 * 재발급해 웹이 진 경우라면, 그사이 브라우저에 저장된 새 쿠키로 다시 보내면 통과한다.
 *
 * 같이보기가 요청 대상(`target`)과 브라우저 캐시 모드(`cache`)를
 * 가산했다 — cowatch 요청은 cowatch 주소로 쿠키 없이 나가고, 토큰 재발급은 늘 core로 간다.
 *
 * 같이보기 비회원: cowatch 인증 요청은 회원 토큰이 없으면 비회원 토큰을 싣는다. 비회원 토큰은 만료 30초
 * 전부터 쓰기 전에 다시 받고, 401이면 회원 재발급 대신 비회원 쿠키로 다시 받아 1회 재시도한다.
 */

// 비어 있으면 같은 오리진으로 상대 요청. 테스트에서는 vite.config의 `test.env`가 채운다.
export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ''

/** 서버가 준 오류를 그대로 들고 다니는 예외 — 화면 분기는 `type` 슬러그만 본다(§3.4). */
export class ApiError extends Error {
  readonly problem: ProblemDetail
  readonly status: number
  /**
   * 응답의 `Retry-After`가 0 이상 정수(초)면 그 값, 날짜 형식이거나 없으면 null
   * (SPEC-FDH-112-web §3.4). 재시도 간격을 서버가 정하는 429·503이 쓴다.
   */
  readonly retryAfterSeconds: number | null

  constructor(
    problem: ProblemDetail,
    status: number,
    retryAfterSeconds: number | null = null,
  ) {
    // `detail`은 표시하지 않는다(§3.4 — 표시 문구는 §9의 i18n 값이다). 로그·스택에만 쓴다.
    super(problem.detail ?? `${problem.type} (HTTP ${status})`)
    this.name = 'ApiError'
    this.problem = problem
    this.status = status
    this.retryAfterSeconds = retryAfterSeconds
  }

  get type(): string {
    return this.problem.type
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError
}

interface ApiRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: unknown
  /** 인증 요청인가 — `Authorization` 부착과 401·403 자동 복구가 여기에 달려 있다. */
  auth?: boolean
  /** 같이보기 비회원 토큰을 싣지 않는다 — 회원 토큰만 받는 cowatch 경로(티어표)가 쓴다. */
  memberOnly?: boolean
  searchParams?: Record<string, string>
  /** 요청마다 더 싣는 헤더 — 비회원 방문자 번호처럼 토큰이 아닌 식별 헤더가 쓴다. */
  headers?: Record<string, string>
  signal?: AbortSignal
  /**
   * 요청 대상 서비스 — 기본 core. cowatch는 별도 호스트라 베이스 URL이 다르고, 인증 쿠키가
   * 없는 서비스라 `credentials`를 싣지 않는다.
   */
  target?: 'core' | 'cowatch'
  /** 브라우저 HTTP 캐시 모드 — 서버가 캐시 헤더를 주는 목록을 매번 재검증할 때 쓴다. */
  cache?: RequestCache
}

/** 네트워크 단절·CORS 실패처럼 **응답 자체가 없는** 경우의 합성 봉투(§3.4 마지막 행). */
function networkProblem(): ProblemDetail {
  return {
    type: 'network-error',
    title: 'Network Error',
    status: 0,
    detail: '서버에 연결하지 못했습니다.',
  }
}

async function send(
  path: string,
  options: ApiRequestOptions,
): Promise<Response> {
  const query = options.searchParams
    ? `?${new URLSearchParams(options.searchParams)}`
    : ''
  const isCowatch = options.target === 'cowatch'
  const baseUrl = isCowatch ? COWATCH_API_BASE_URL : API_BASE_URL
  const headers: Record<string, string> = {
    // 유럽 경제 지역·영국·스위스 시간대면 세 서버 모든 요청에 기록 거부를 표시한다 — 이 함수를 지나지 않는
    // 요청이 없어 한 곳에서 덮인다(OAuth 시작은 브라우저 이동이라 싣지 못한다).
    ...noTrackHeaders(),
    // 같이보기 서버에는 방문자 번호 쿠키가 닿지 않는다 — 회원 요청에만 사본을 싣는다. 공개 조회(로비·작품)는
    // 이용 기록 대상이 아니라 싣지 않는다. 호출자가 준 헤더가 이긴다.
    ...(isCowatch && options.auth ? visitorIdHeaders() : {}),
    ...options.headers,
  }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json'
  if (options.auth) {
    // 회원 토큰이 늘 먼저다. 비회원 토큰은 같이보기 요청에만 싣는다 — core는 비회원을 받지 않는다.
    const accessToken =
      useAuthStore.getState().accessToken ??
      (isCowatch && !options.memberOnly
        ? useGuestSessionStore.getState().accessToken
        : null)
    // 토큰이 없으면 헤더를 **아예 붙이지 않는다** — `Bearer null`을 보내면 서버가 형식 오류로
    // 400을 낼 수 있고, 그러면 401 복구 경로가 안 돈다.
    if (accessToken) headers.Authorization = `Bearer ${accessToken}`
  }

  let response: Response
  try {
    response = await fetch(`${baseUrl}${path}${query}`, {
      method: options.method ?? 'GET',
      headers,
      // RT·티켓 쿠키는 httpOnly라 FE가 만질 수 없다 — 동반 전송만 켠다. cowatch에는 인증 쿠키가
      // 없고 CORS도 자격 증명 없이 열려 있어 싣지 않는다.
      credentials: isCowatch ? 'omit' : 'include',
      cache: options.cache,
      body:
        options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    })
  } catch {
    throw new ApiError(networkProblem(), 0)
  }
  // core-api는 `/v1` 응답마다 방문자 번호를 싣는다(ARCH-FDH-12 §5.6) — 쿠키의 사본으로 적어 둔다.
  // 같이보기 응답의 번호는 적지 않는다 — 사본의 출처는 core-api 하나다.
  if (!isCowatch) rememberVisitorId(response.headers.get(VISITOR_ID_HEADER))
  return response
}

/** 오류 본문 파싱 실패가 흐름을 끊지 않게 한다 — 상태 코드만으로도 §3.4 분기가 선다. */
async function readProblem(response: Response): Promise<ProblemDetail> {
  const fallback: ProblemDetail = {
    type: 'about:blank',
    title: response.statusText || 'Error',
    status: response.status,
    detail: `요청이 실패했습니다 (HTTP ${response.status})`,
  }
  try {
    const parsed = problemDetailSchema.safeParse(await response.json())
    return parsed.success ? parsed.data : fallback
  } catch {
    return fallback
  }
}

/**
 * `Retry-After` 초 값 — 정수 초만 받는다. HTTP 날짜 형식은 null로 둔다(호출부가 자기 간격표로
 * 떨어진다). 헤더는 서버가 CORS로 노출해야 읽힌다(SPEC-FDH-112-api §2.9).
 */
function readRetryAfter(response: Response): number | null {
  const value = response.headers.get('Retry-After')?.trim()
  return value !== undefined && /^\d+$/.test(value) ? Number(value) : null
}

/** 실패 응답을 예외로 — 오류 본문과 `Retry-After`를 함께 싣는다. */
async function failure(response: Response): Promise<ApiError> {
  return new ApiError(
    await readProblem(response),
    response.status,
    readRetryAfter(response),
  )
}

async function readBody(response: Response): Promise<unknown> {
  if (response.status === 204) return undefined
  // 본문 없는 200 이 있다 — 돌려줄 값이 없는 성공이다(문의 접수). `json()` 을 바로 부르면
  // 빈 본문에서 파싱 예외가 나고, 그 예외는 호출부에 성공이 아니라 네트워크 실패로 보인다.
  const text = await response.text()
  return text === '' ? undefined : (JSON.parse(text) as unknown)
}

export type RefreshOutcome =
  | { status: 'renewed' }
  | { status: 'rejected' }
  | { status: 'reconsent'; pendingPolicies: PendingPolicy[] }

let inflightRefresh: Promise<RefreshOutcome> | null = null

/** 재발급 거절 뒤 다시 보내기까지의 대기(SPEC-FDH-234-web-refresh §2 · SD-7). */
export const REFRESH_RETRY_DELAY_MS = 300

/** 지금 쓰는 대기 — 테스트만 바꾼다(`setup.ts`가 0으로 둔다). 개발 서버·e2e는 300 그대로다. */
let refreshRetryDelayMs = REFRESH_RETRY_DELAY_MS

/**
 * 기다리는 재시도 — 기다리는 동안에만 값이 있다. 대기가 끝나거나 끊기면 곧바로 비우므로,
 * 기다리는 재시도가 없을 때 받은 취소는 다음 재발급에 남지 않는다(케이스 14).
 */
let pendingRetry: {
  timer: ReturnType<typeof setTimeout>
  resolve: (shouldRetry: boolean) => void
} | null = null

/**
 * `POST /auth/refresh` — 부팅과 401 복구가 **같은 함수를 쓴다**(ARCH §9 ① — 콜백 분기 ⓐ와
 * 재방문 부팅을 구분하지 않는다).
 *
 * 동시에 여러 요청이 401을 맞아도 refresh 묶음은 하나만 돈다(§3.5 · 케이스 37). 재시도를
 * 기다리는 동안 불린 호출도 새 요청 없이 같은 결과를 받는다(SPEC-FDH-234-web-refresh §2).
 */
export function refreshSession(): Promise<RefreshOutcome> {
  inflightRefresh ??= runRefresh().finally(() => {
    inflightRefresh = null
  })
  return inflightRefresh
}

/** 재발급 한 건의 결과 — 본문까지 읽어 둔다. 재시도 여부와 처리가 상태와 `type`을 함께 본다. */
type RefreshReply =
  | { kind: 'issued'; accessToken: string }
  | { kind: 'failed'; status: number; problem: ProblemDetail }
  | { kind: 'unreachable' }

async function runRefresh(): Promise<RefreshOutcome> {
  // 로그인 흔적을 지울지 가르는 기준 시각 — 이 뒤에 다른 탭이 남긴 흔적은 지우지 않는다
  // (SPEC-FDH-234-web-refresh §3.3 · FDH-234 SD-33).
  const startedAt = Date.now()
  const first = await postRefresh()
  if (!isRefreshRejected(first)) return settleRefresh(first)

  // 확장과의 경합일 수 있다 — 웹은 httpOnly 쿠키가 바뀌었는지 볼 수 없어 거절이면 늘 1회 다시
  // 보낸다(ARCH §7 웹 재시도의 대가). 기다리는 동안 스토어는 그대로 둔다: 부팅이면 미확정,
  // 로그인 중이면 옛 AT다 — 여기서 비우면 헤더가 비로그인으로 한 번 깜빡인다.
  const shouldRetry = await waitForRefreshRetry()
  if (!shouldRetry) {
    // 로그아웃·탈퇴가 대기를 끊었다 — 다시 보내지 않고 거절로 끝낸다.
    useAuthStore.getState().clear()
    return { status: 'rejected' }
  }
  // 세 번째는 없다 — 다시 보낸 요청이 또 거절이면 아래 처리가 비로그인으로 확정한다.
  const second = await postRefresh()
  // 두 번 모두 401 `refresh-rejected`면 이 브라우저의 세션은 끝났다 — 흔적과 프로필 캐시를 지워
  // 다음 부팅이 재발급을 보내지 않게 한다(FDH-234 SD-33). 5xx·무응답은 일시 장애일 수 있어 둔다.
  // 흔적은 이 응답을 받은 지금 다시 읽는다 — 대기 동안 다른 탭이 쓴 값을 봐야 한다.
  if (isRefreshRejected(second)) clearSessionHint(startedAt)
  return settleRefresh(second)
}

async function postRefresh(): Promise<RefreshReply> {
  let response: Response
  try {
    // `/auth/*`에는 방문자 번호 쿠키가 닿지 않는다 — 사본을 실어 이용 기록이 같은 번호로 잇게 한다.
    // 다시 보내는 재발급도 이 함수라 같은 번호가 실린다.
    response = await send('/auth/refresh', {
      method: 'POST',
      headers: visitorIdHeaders(),
    })
  } catch {
    return { kind: 'unreachable' }
  }

  if (response.ok) {
    const { accessToken } = refreshResponseSchema.parse(await response.json())
    return { kind: 'issued', accessToken }
  }
  return {
    kind: 'failed',
    status: response.status,
    problem: await readProblem(response),
  }
}

/** 다시 보낼 거절인가 — 본문이 깨져 `about:blank`가 된 401은 여기 들지 않는다(§3.2). */
function isRefreshRejected(reply: RefreshReply): boolean {
  return (
    reply.kind === 'failed' &&
    reply.status === 401 &&
    reply.problem.type === ERROR_TYPES.refreshRejected
  )
}

/** 응답별 처리(SPEC-FDH-234-web-refresh §3.2) — 첫 요청과 다시 보낸 요청이 같은 분기를 탄다. */
function settleRefresh(reply: RefreshReply): RefreshOutcome {
  // 응답 자체가 없으면 세션 판정을 바꾸지 않는다 — 일시 단절로 로그인을 풀지 않는다.
  if (reply.kind === 'unreachable') return { status: 'rejected' }

  if (reply.kind === 'issued') {
    useAuthStore.getState().setAccessToken(reply.accessToken)
    // 다음 부팅도 재발급을 보내도록 흔적을 남긴다(FDH-234 SD-33).
    markSessionHint()
    return { status: 'renewed' }
  }

  // 실패한 refresh는 예외 없이 비로그인으로 확정한다 — 재동의 경로도 아직 세션이 아니다.
  useAuthStore.getState().clear()
  if (
    reply.status === 403 &&
    reply.problem.type === ERROR_TYPES.reconsentRequired
  ) {
    // 세션은 아직 아니지만 RT 쿠키는 살아 있다 — 동의하지 않고 닫은 뒤 새로고침해도 부팅이 다시
    // 재발급을 보내 재동의 창을 열어야 한다(FDH-234 SD-33).
    markSessionHint()
    return {
      status: 'reconsent',
      pendingPolicies: reply.problem.pendingPolicies ?? [],
    }
  }
  return { status: 'rejected' }
}

/**
 * 재시도 대기. 다 기다리면 `true`, 로그아웃·탈퇴가 끊으면 곧바로 `false`다.
 *
 * 대기가 0이면 타이머를 걸지 않는다 — 테스트 기본값이라, 다른 테스트가 켜 둔 가짜 시계에
 * 부팅 재발급이 묶이지 않게 한다(케이스 18).
 */
function waitForRefreshRetry(): Promise<boolean> {
  if (refreshRetryDelayMs <= 0) return Promise.resolve(true)
  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      pendingRetry = null
      resolve(true)
    }, refreshRetryDelayMs)
    pendingRetry = { timer, resolve }
  })
}

/**
 * 기다리는 재시도를 보내지 않게 한다 — 로그아웃·탈퇴의 첫 줄이 부른다(SD-7). 지운 쿠키로
 * 다시 보내 봐야 거절이고, 그사이 확장이 받은 새 쿠키로 통과하면 방금 끝낸 세션이 되살아난다.
 *
 * 기다리는 재시도가 없으면 아무 일도 하지 않는다. 이미 나간 요청의 응답도 건드리지 않는다.
 */
export function cancelRefreshRetry(): void {
  if (!pendingRetry) return
  const { timer, resolve } = pendingRetry
  pendingRetry = null
  clearTimeout(timer)
  resolve(false)
}

/** 테스트 전용 — 재시도 대기를 바꾼다. `setup.ts`가 테스트마다 0으로 두고, 0.3초를 재는 케이스만 되돌린다. */
export function setRefreshRetryDelayForTest(ms: number): void {
  refreshRetryDelayMs = ms
}

/**
 * 비회원 토큰 받기의 결과 — `issued` 받음 · `age-required` 비회원 쿠키가 없거나 무효라 「만 14세 이상이에요」
 * 확인부터 · `failed` 그 밖(네트워크·5xx·429·응답 모양).
 */
export type GuestOutcome = 'issued' | 'age-required' | 'failed'

/** 만료가 이만큼 안으로 남은 비회원 토큰은 쓰기 전에 다시 받는다. */
export const GUEST_EXPIRY_MARGIN_MS = 30_000

let inflightGuestRenewal: Promise<GuestOutcome> | null = null

/**
 * 이 탭에서 비회원 쿠키가 없다고 확인했다 — 확인 화면 없이 들어가는 길(`ensureGuestSession`)이 다시 묻지 않는다.
 * 라우터가 한 번 들어올 때 `beforeLoad`를 여러 번 돌려서, 쿠키 없는 방문자마다 400이 여러 건 쌓이지 않게 한다.
 * 비회원 토큰을 받으면 지운다.
 */
let isGuestCookieMissing = false

/**
 * 비회원 쿠키로 비회원 토큰을 다시 받는다(`POST /auth/guest`, 본문 없음) — 쿠키가 살아 있으면 같은 비회원이고
 * 쿠키 만료가 다시 14일로 늘어난다. 쿠키가 없거나 무효면 `age-required`이고 들고 있던 비회원 토큰을 버린다.
 *
 * 동시에 여러 곳이 불러도 요청은 하나만 나간다.
 */
export function renewGuestSession(): Promise<GuestOutcome> {
  inflightGuestRenewal ??= postGuest(undefined).finally(() => {
    inflightGuestRenewal = null
  })
  return inflightGuestRenewal
}

/**
 * 「만 14세 이상이에요」를 확인한 사람의 비회원 토큰 — 쿠키가 없으면 새 비회원이 되고, 이미 있으면 서버가 같은
 * 비회원으로 준다.
 */
export function startGuestSession(): Promise<GuestOutcome> {
  return postGuest(guestStartSchema.parse({ ageConfirmed: true }))
}

async function postGuest(
  body: { ageConfirmed: true } | undefined,
): Promise<GuestOutcome> {
  let response: Response
  try {
    // 비회원 쿠키는 httpOnly라 FE가 만질 수 없다 — core 요청이라 쿠키를 동반 전송한다.
    response = await send('/auth/guest', { method: 'POST', body })
  } catch {
    return 'failed'
  }
  if (response.ok) {
    const parsed = guestTokenResponseSchema.safeParse(
      await response.json().catch(() => null),
    )
    if (!parsed.success) return 'failed'
    isGuestCookieMissing = false
    useGuestSessionStore.getState().setAccessToken(parsed.data.accessToken)
    return 'issued'
  }
  const problem = await readProblem(response)
  if (
    response.status === 400 &&
    problem.type === ERROR_TYPES.ageConfirmationRequired
  ) {
    isGuestCookieMissing = true
    useGuestSessionStore.getState().clear()
    return 'age-required'
  }
  return 'failed'
}

/** 비회원 토큰이 곧 만료되는가 — 본문을 읽지 못하면 만료로 본다. */
export function isGuestTokenExpiring(token: string): boolean {
  const claims = readAccessTokenClaims(token)
  return (
    claims === null || claims.exp * 1000 - Date.now() < GUEST_EXPIRY_MARGIN_MS
  )
}

/**
 * 같이보기 비회원 신원을 세운다 — 들고 있는 비회원 토큰이 쓸 만하면 요청 없이 `issued`, 아니면 비회원 쿠키로
 * 다시 받는다(확인 화면 없이 비회원으로 들어가는 길). 쿠키가 없으면 `age-required`이고, 이 탭에서 이미 없다고
 * 확인했으면 다시 묻지 않는다.
 */
export function ensureGuestSession(): Promise<GuestOutcome> {
  const token = useGuestSessionStore.getState().accessToken
  if (token !== null && !isGuestTokenExpiring(token)) {
    return Promise.resolve('issued')
  }
  if (isGuestCookieMissing) return Promise.resolve('age-required')
  return renewGuestSession()
}

/** 이 요청이 비회원 토큰을 싣는가 — 같이보기 인증 요청이고 회원 토큰이 없을 때다. */
function sendsGuestToken(options: ApiRequestOptions): boolean {
  return (
    options.auth === true &&
    options.target === 'cowatch' &&
    options.memberOnly !== true &&
    useAuthStore.getState().accessToken === null &&
    useGuestSessionStore.getState().accessToken !== null
  )
}

/**
 * 요청 한 번 + 자동 복구. 성공(2xx)이면 **본문을 읽지 않은** 응답을, 실패면 {@link ApiError}를 낸다.
 *
 * 자동 복구는 **각 경로 1회**다 — 재시도한 요청이 또 401·403이면 그대로 던진다. 이 상한이
 * 없으면 서버가 계속 401을 주는 동안 무한 재시도가 돈다(케이스 38).
 */
async function sendWithRecovery(
  path: string,
  options: ApiRequestOptions,
): Promise<Response> {
  const asGuest = sendsGuestToken(options)
  const guestToken = useGuestSessionStore.getState().accessToken
  if (asGuest && guestToken !== null && isGuestTokenExpiring(guestToken)) {
    // 실패해도 들고 있던 토큰으로 보낸다 — 401이면 아래에서 한 번 더 받는다.
    await renewGuestSession()
  }
  let response = await send(path, options)
  if (response.ok) return response

  const problem = await readProblem(response)
  const retryAfterSeconds = readRetryAfter(response)
  // 비인증 요청(정책 문서 조회 등)에는 복구를 걸지 않는다 — 401이 날 일이 없고, 걸면 동의
  // 게이트가 자기 자신을 재귀 호출한다.
  if (!options.auth) {
    throw new ApiError(problem, response.status, retryAfterSeconds)
  }

  if (
    asGuest &&
    response.status === 401 &&
    problem.type === ERROR_TYPES.unauthenticated
  ) {
    // 비회원은 회원 재발급이 아니라 비회원 쿠키로 다시 받는다.
    if ((await renewGuestSession()) !== 'issued') {
      throw new ApiError(problem, response.status)
    }
    response = await send(path, options)
  } else if (
    response.status === 401 &&
    problem.type === ERROR_TYPES.unauthenticated
  ) {
    const outcome = await refreshSession()
    if (outcome.status === 'rejected') {
      throw new ApiError(problem, response.status)
    }
    if (outcome.status === 'reconsent') {
      const agreed = await requestReconsent(outcome.pendingPolicies)
      if (!agreed) throw new ApiError(problem, response.status)
    }
    response = await send(path, options)
  } else if (
    response.status === 403 &&
    problem.type === ERROR_TYPES.reconsentRequired
  ) {
    // 원 요청은 여기서 대기한다 — 재동의가 성립하면 아래에서 1회 재시도한다(§3.5 ①②③).
    const agreed = await requestReconsent(problem.pendingPolicies ?? [])
    if (!agreed) throw new ApiError(problem, response.status)
    response = await send(path, options)
  } else {
    throw new ApiError(problem, response.status, retryAfterSeconds)
  }

  if (!response.ok) throw await failure(response)
  return response
}

/** 인증 요청 한 번. 성공이면 파싱된 본문(204는 `undefined`), 실패면 {@link ApiError}를 던진다. */
export async function apiRequest(
  path: string,
  options: ApiRequestOptions = {},
): Promise<unknown> {
  return readBody(await sendWithRecovery(path, options))
}

/**
 * 스트림 응답용 인증 요청 (SPEC-FDH-12-fe-panel §3.2) — 인증 헤더와 401 갱신 1회 재시도는
 * {@link apiRequest}와 같고, **본문을 읽지 않고** 응답을 그대로 돌려준다. 줄 단위로 읽는 것은
 * 호출부(`lib/ndjson.ts`)다. 스트림이 열리기 전의 실패(4xx·5xx·네트워크)는 {@link ApiError}다.
 */
export function apiStream(
  path: string,
  options: Omit<ApiRequestOptions, 'auth'> = {},
): Promise<Response> {
  return sendWithRecovery(path, { ...options, auth: true })
}

/**
 * 테스트 격리용 — 공유 중인 refresh promise와 대기 중인 재시도를 버린다.
 *
 * 대기는 **끝내지 않고 버린다**: 끊어서 끝내면 그 묶음이 스토어를 비우는 일이 다음 테스트의
 * 초기 상태 위에서 돈다.
 */
export function resetApiClient(): void {
  inflightRefresh = null
  inflightGuestRenewal = null
  isGuestCookieMissing = false
  if (pendingRetry) clearTimeout(pendingRetry.timer)
  pendingRetry = null
}
