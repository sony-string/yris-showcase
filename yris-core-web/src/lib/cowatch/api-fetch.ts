import { apiStream, isApiError } from '@/lib/api-client'

/**
 * 확장 `lib/api-fetch.ts`와 같은 이름·모양의 공통 요청 함수(SPEC-FDH-344-chat-web §3.1 · ARCH §5.2).
 *
 * 웹 요청 함수 `apiStream`을 부른다 — 인증 헤더·방문자 번호·기록 거부 표시·쿠키 없음·401 뒤 재발급
 * 1회가 웹 공용 래퍼와 같고, 본문을 읽지 않은 `Response`를 그대로 준다. 실패로 던진 `ApiError`는 같은
 * 상태 코드와 문제 본문의 `Response`로 바꿔 돌려주고(상태 코드 해석은 부르는 쪽 몫), 응답이 없는
 * 네트워크 실패는 그대로 던진다.
 */

/** 확장과 같은 모양 — 본문은 JSON 문자열만 쓴다. */
export type ApiFetchInit = {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  body?: string | null
  headers?: { 'Content-Type'?: string }
  signal?: AbortSignal
}

export async function apiFetch(
  target: 'core' | 'cowatch',
  path: string,
  init: ApiFetchInit = {},
): Promise<Response> {
  try {
    return await apiStream(path, {
      target,
      method: init.method,
      // 웹 래퍼가 본문을 다시 JSON으로 싣는다.
      body: init.body == null ? undefined : (JSON.parse(init.body) as unknown),
      signal: init.signal,
    })
  } catch (error) {
    if (!isApiError(error) || error.status === 0) throw error
    return new Response(JSON.stringify(error.problem), {
      status: error.status,
      headers: { 'Content-Type': 'application/problem+json' },
    })
  }
}
