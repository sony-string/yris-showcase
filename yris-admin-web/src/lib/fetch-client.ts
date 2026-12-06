import type { ZodType } from 'zod'
import { problemDetailSchema } from '@/schemas/auth'
import { endSession } from './session-end'

/**
 * 공용 fetch 래퍼 (SPEC-FDH-133-auth-fe §3.6).
 *
 * ⚠ **후속 어드민 스토리의 공용 진입점**이다 — 자기 요청을 얹을 때는 아래
 * `SESSION_END_EXEMPT_PATHS`만 확인하면 된다.
 */

/** 베이스 URL은 이것 하나다 — 다른 HTTP 클라이언트를 두지 않는다(`conventions.md` §5). */
const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ''

/**
 * 401을 세션 종료로 처리하지 **않는** 두 요청.
 *
 * - `POST /auth/login` — 로그인 실패 401이 그대로 리다이렉트 루프가 된다.
 * - `GET /auth/session` — 이 401은 가드가 라우터 리다이렉트로 처리해야 원 경로가 보존된다.
 *   래퍼가 먼저 이동시키면 경합해 search param이 사라진다.
 */
const SESSION_END_EXEMPT_PATHS = ['/auth/login', '/auth/session']

/**
 * 서버가 낸 실패. 분기의 유일한 기준은 `type` 슬러그다 — HTTP 상태·`detail`을 보지 않는다.
 * 본문이 없거나 JSON이 아니거나 `type`이 없으면 `type`은 `null`이다(폴백 행으로 떨어진다).
 */
export class ApiError extends Error {
  readonly status: number
  readonly type: string | null
  /**
   * ProblemDetail 본문 전체 — **확장 필드를 읽는 유일한 통로**다.
   *
   * 분기는 여전히 `type` 하나로 한다. 그래도 본문을 들고 있는 것은 회수 경로를 주는 실패가
   * 있기 때문이다: `registration-contract-rejected`는 이미 발급된 작품 식별자를 `animeId`로
   * 실어 보내고, 화면은 그 값으로 삭제·편집 진입을 제안한다(ARCH-FDH-135 §5).
   */
  readonly body: Record<string, unknown> | null

  constructor(
    status: number,
    type: string | null,
    body: Record<string, unknown> | null = null,
  ) {
    super(`요청이 실패했습니다 (HTTP ${status})`)
    this.name = 'ApiError'
    this.status = status
    this.type = type
    this.body = body
  }
}

interface RequestInitOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: unknown
  signal?: AbortSignal
}

async function readProblem(
  response: Response,
): Promise<{ type: string | null; body: Record<string, unknown> | null }> {
  try {
    const parsed = problemDetailSchema.safeParse(await response.json())
    return parsed.success
      ? { type: parsed.data.type, body: parsed.data }
      : { type: null, body: null }
  } catch {
    // 본문이 비었거나 JSON이 아니다. 슬러그를 얻지 못한 실패로 다룬다(SPEC §3.3).
    return { type: null, body: null }
  }
}

/**
 * 멀티파트 본문은 **직렬화도 헤더 부착도 하지 않는다**.
 *
 * `FormData`를 `JSON.stringify`에 태우면 본문이 `"[object FormData]"` 문자열로 뭉개지고,
 * `Content-Type`을 직접 붙이면 **boundary가 빠져** 서버가 파트를 못 읽는다 — boundary를 채운
 * 헤더는 브라우저가 만든다. 두 실수 모두 증상이 «서버가 `file` 파트를 못 찾음»
 * (`400 missing-required-field`)으로만 나와 진단이 느리다(SPEC-FDH-135-form §6).
 */
function isMultipart(body: unknown): body is FormData {
  return typeof FormData !== 'undefined' && body instanceof FormData
}

/**
 * JSON 본문에만 형식 헤더를 붙인다.
 *
 * 본문이 없는 `POST /auth/logout`에도 붙는 것은 그 엔드포인트가 `application/json`만 받기
 * 때문이다 — 없으면 415다. `DELETE`는 본문을 받지 않으므로 붙일 것이 없다.
 */
function contentTypeHeader(
  method: string,
  body: unknown,
  multipart: boolean,
): Record<string, string> | undefined {
  if (multipart) return undefined
  const carriesJson = body !== undefined || method === 'POST'
  return carriesJson ? { 'Content-Type': 'application/json' } : undefined
}

async function performRequest(
  path: string,
  { method = 'GET', body, signal }: RequestInitOptions,
): Promise<Response> {
  const multipart = isMultipart(body)
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method,
    // 세션 식별자가 httpOnly 쿠키라 이 옵션이 곧 인증이다(ARCH §6 D-3).
    credentials: 'include',
    headers: contentTypeHeader(method, body, multipart),
    body:
      body === undefined ? undefined : multipart ? body : JSON.stringify(body),
    signal,
  })

  if (response.ok) return response

  const { type, body: problem } = await readProblem(response)

  if (response.status === 401 && !SESSION_END_EXEMPT_PATHS.includes(path)) {
    void endSession()
  }

  throw new ApiError(response.status, type, problem)
}

/** 응답 본문을 스키마로 검증해 돌려준다. 모든 응답이 `parse()`를 지난다(`conventions.md` §5). */
export async function apiRequest<T>(
  path: string,
  options: RequestInitOptions & { schema: ZodType<T> },
): Promise<T> {
  const response = await performRequest(path, options)
  return options.schema.parse(await response.json())
}

/** 본문 없는 응답(로그아웃 200)을 받는 요청. 성공 여부만 의미가 있다. */
export async function apiSend(
  path: string,
  options: RequestInitOptions = {},
): Promise<void> {
  await performRequest(path, options)
}
