import { HttpResponse } from 'msw'
import { screen, within } from '@testing-library/react'
import { server } from '@/mocks/server'

/**
 * 봇 방·봇 계정 화면 통합 테스트 공용 도구 — 나간 요청 기록과 ProblemDetail 응답.
 *
 * 파일마다 `recordBotRequests()`를 한 번 부른다(모듈 스코프). 봇 추가·실행·중지·계정 명령의 **수와 본문**을
 * 케이스로 단언하므로 경로·메서드·본문을 함께 남긴다(SPEC-FDH-307-admin-fe §4 아래 주석). 봇 경로
 * `/v1/cowatch-bots…`와 계정 경로 `/v1/cowatch-bot-accounts…`를 함께 센다(SPEC-FDH-336-admin-fe §7).
 */
export interface RecordedBotRequest {
  method: string
  url: URL
  body?: unknown
}

export function recordBotRequests() {
  const requests: RecordedBotRequest[] = []
  server.events.on('request:start', async ({ request }) => {
    const url = new URL(request.url)
    if (
      !url.pathname.startsWith('/v1/cowatch-bots') &&
      !url.pathname.startsWith('/v1/cowatch-bot-accounts')
    ) {
      return
    }
    const isJson = (request.headers.get('content-type') ?? '').includes(
      'application/json',
    )
    requests.push({
      method: request.method,
      url,
      body:
        request.method !== 'GET' && isJson
          ? await request
              .clone()
              .json()
              .catch(() => undefined)
          : undefined,
    })
  })
  return {
    requests,
    clear: () => {
      requests.length = 0
    },
    /** 경로 끝이 `suffix`와 같은 요청. 쿼리는 보지 않는다. */
    to: (suffix: string, method = 'GET') =>
      requests.filter(
        (request) =>
          request.method === method && request.url.pathname.endsWith(suffix),
      ),
  }
}

/** ProblemDetail — 화면은 `type`과 확장 칸으로만 가른다. */
export function problem(
  status: number,
  type: string,
  extra: Record<string, unknown> = {},
) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', ...extra },
    { status },
  )
}

/** 슬러그 없는 실패(본문이 JSON이 아님). */
export function bareFailure(status: number) {
  return new HttpResponse('upstream exploded', { status })
}

/** 목록 표의 그 봇 행. */
export function botRow(name: string) {
  return within(screen.getByRole('table', { name: '봇 목록' })).getByRole(
    'row',
    { name },
  )
}

/** 목록 표 행 이름(머리 줄 제외). */
export function botRowNames() {
  return within(screen.getByRole('table', { name: '봇 목록' }))
    .getAllByRole('row')
    .slice(1)
    .map((element) => element.getAttribute('aria-label'))
}
