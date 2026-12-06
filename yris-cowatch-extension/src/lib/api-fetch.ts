import { readAccount, AccountUnavailableError } from '@/lib/account'
import { getAccessToken } from '@/lib/auth/get-access-token'
import { env } from '@/lib/env'
import { readAccessTokenClaims } from '@/lib/jwt'
import { noTrackHeaders } from '@/lib/no-track'
import { VISITOR_HEADER, getVisitorId } from '@/lib/visitor-id'
import { hasIdentity, type Account } from '@/schemas/account'

/**
 * 공통 요청 함수(SPEC-FDH-234-ext-shell §2 「공통 요청 함수」 · ARCH §5.3).
 *
 * - `target` 주소에 `Authorization: Bearer <AT>`를 붙이고 **쿠키 없이**(`credentials: 'omit'`) 보낸다
 * - cowatch 요청과 챗봇 요청(core 주소 `/v1/chat/*`)에는 방문자 번호(`X-Yris-Visitor-Id`)를 싣는다.
 *   core-api의 나머지 `/v1` 요청(회차 목록·독서 기록)에는 싣지 않는다
 * - 시간대가 거부 목록이면 모든 요청에 `X-Yris-No-Track: 1`을 싣는다
 * - 응답은 `Response` 그대로 준다. 상태 코드 해석은 부르는 쪽 몫이다
 * - 401이면 `getAccessToken({rejected})`로 새 AT를 받아 1회 다시 보낸다. 또 401이면 그대로 준다
 * - 회원도 비회원도 아니면 요청 없이 `AccountUnavailableError`를 던진다
 * - 비회원 토큰은 cowatch만 받는다(core·챗봇은 서명 키가 달라 모르는 토큰으로 본다) — 비회원의 core 요청은
 *   `Authorization` 없이 로그인하지 않은 요청으로 보내고 401이어도 다시 보내지 않는다. 챗봇은 그렇게 방문자
 *   번호로 방문자 한도를 탄다. 회원 전용 API(방 만들기·차단)는 부르는 쪽이 비회원에게 부르지 않는다
 */

/** 401 뒤 같은 `init`으로 다시 보내므로 다시 읽을 수 있는 본문만 받는다(스트림 금지). */
export type ApiFetchInit = Omit<RequestInit, 'body' | 'headers'> & {
  body?: string | FormData | Blob | null
  headers?: { 'Content-Type'?: string }
}

const BASE_URLS = {
  core: () => env.coreApiBaseUrl,
  cowatch: () => env.cowatchApiBaseUrl,
} as const

/**
 * 붙이는 헤더는 `Authorization`, 부르는 쪽의 `Content-Type`, 그리고 `extra`(방문자 번호·거부 표시)다.
 * 서버 허용 헤더 — core-api `common/config/WebMvcConfig.java`, chatbot-api
 * `app/episode_recall/api/middleware.py`, cowatch-api `common/web/WebConfig.java`. 확장 페이지는 host
 * 권한이 있는 주소에 CORS 검사를 받지 않아, 이 목록은 웹을 위한 것이다.
 */
function send(
  url: string,
  accessToken: string | null,
  init: ApiFetchInit,
  extra: Record<string, string>,
): Promise<Response> {
  const headers: Record<string, string> = {
    ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
    ...extra,
  }
  const contentType = init.headers?.['Content-Type']
  if (contentType) headers['Content-Type'] = contentType
  return fetch(url, { ...init, headers, credentials: 'omit' })
}

/**
 * 실을 토큰. 비회원이면 core에는 싣지 않는다(`null`). 받는 사이 비회원이 될 수 있어(값이 아직 없던 크롬
 * 재시작 직후 — 케이스 70, 회원 쿠키가 거절되거나 지워져 비회원 쿠키로 받음) core는 받은 토큰의 `kind`와
 * 계정 상태를 다시 본다. `rejected`는 401을 받은 AT다.
 */
async function tokenFor(
  target: 'core' | 'cowatch',
  account: Account | null,
  rejected?: string,
): Promise<string | null> {
  if (target === 'core' && account?.state === 'guest') return null
  const accessToken = await getAccessToken(rejected ? { rejected } : undefined)
  if (target !== 'core') return accessToken
  // 받은 토큰 자체가 비회원 토큰이면(받는 사이 계정이 바뀌어도) 싣지 않는다 — 본문의 `kind`만 읽는다.
  if (readAccessTokenClaims(accessToken)?.kind === 'GUEST') return null
  if ((await readAccount())?.state === 'guest') return null
  return accessToken
}

/** 방문자 번호를 싣는 요청인가 — cowatch 전부와 챗봇 경로. */
function carriesVisitorId(target: 'core' | 'cowatch', path: string): boolean {
  return target === 'cowatch' || path.startsWith('/v1/chat/')
}

export async function apiFetch(
  target: 'core' | 'cowatch',
  path: string,
  init: ApiFetchInit = {},
): Promise<Response> {
  const account = await readAccount()
  if (account && !hasIdentity(account.state)) {
    throw new AccountUnavailableError(account.state)
  }
  const [accessToken, visitorId] = await Promise.all([
    tokenFor(target, account),
    carriesVisitorId(target, path) ? getVisitorId() : Promise.resolve(null),
  ])
  // 번호와 거부 표시는 여기서 한 번 정해 401 뒤 다시 보낼 때도 그대로 쓴다.
  const extra: Record<string, string> = {
    ...(visitorId ? { [VISITOR_HEADER]: visitorId } : {}),
    ...noTrackHeaders(),
  }
  const url = `${BASE_URLS[target]()}${path}`
  const response = await send(url, accessToken, init, extra)
  if (response.status !== 401 || accessToken === null) return response

  const renewed = await tokenFor(target, account, accessToken)
  return send(url, renewed, init, extra)
}
