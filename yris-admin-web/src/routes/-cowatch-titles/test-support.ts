import { screen, waitFor, within } from '@testing-library/react'
import { expect } from 'vitest'
import { HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { patchCowatchTitleMock } from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 같이보기 작품 화면 통합 테스트의 공용 도구 — 나간 요청 기록·렌더·출발 상태 바꾸기.
 *
 * 요청 기록은 파일마다 `recordCowatchRequests()`를 한 번 부른다(모듈 스코프). 넷플릭스 요청 수를
 * 케이스로 단언하므로(web §4 머리말) 경로·메서드·본문을 함께 남긴다. TMDB 이미지 CDN 요청도 센다.
 */

export interface RecordedRequest {
  method: string
  url: URL
  body?: unknown
  /**
   * multipart `file` 파트의 형식(`Content-Type`). 파일 이름은 싣지 않는다 — 테스트 환경(jsdom의
   * `File`을 Node `fetch`가 보냄)에서는 이름이 `blob`으로 바뀌어 나간다(실측).
   */
  fileType?: string
}

/** multipart 본문에서 `file` 파트의 형식만 읽는다. */
async function multipartFileType(request: Request) {
  const text = await request
    .clone()
    .text()
    .catch(() => '')
  return /name="file"[^\r\n]*\r\nContent-Type: ([^\r\n]+)/.exec(text)?.[1]
}

/** TMDB 이미지 CDN — 고르기 창·기본 포스터가 원본을 받는 곳(SD-34). 이 요청도 센다. */
export const TMDB_IMAGE_HOST = 'image.tmdb.org'

export function recordCowatchRequests() {
  const requests: RecordedRequest[] = []
  server.events.on('request:start', async ({ request }) => {
    const url = new URL(request.url)
    if (!url.pathname.includes('/v1/') && url.hostname !== TMDB_IMAGE_HOST) {
      return
    }
    const contentType = request.headers.get('content-type') ?? ''
    const isJson = contentType.includes('application/json')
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
      fileType: contentType.includes('multipart/form-data')
        ? await multipartFileType(request)
        : undefined,
    })
  })

  return {
    requests,
    clear: () => {
      requests.length = 0
    },
    /** TMDB 이미지 CDN에서 받은 원본·썸네일 주소. */
    images: () =>
      requests
        .filter((request) => request.url.hostname === TMDB_IMAGE_HOST)
        .map((request) => request.url.href),
    /** 경로 끝이 `suffix`와 같은 요청. 쿼리는 보지 않는다. */
    to: (suffix: string, method = 'GET') =>
      requests.filter(
        (request) =>
          request.method === method && request.url.pathname.endsWith(suffix),
      ),
  }
}

export function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', ...extra },
    { status },
  )
}

/**
 * 작품 화면을 띄우고 머리가 설 때까지 기다린다 — h1은 「같이보기 회차 수집」(시안)이고 작품 이름은
 * 빵부스러기에 있으므로, 둘 다 선 뒤에 돌려준다.
 */
export async function renderTitle(path: string, name: string) {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', { level: 1, name: '같이보기 회차 수집' })
  await waitFor(() =>
    expect(
      within(screen.getByRole('navigation', { name: '빵부스러기' })).getByText(
        name,
      ),
    ).toBeInTheDocument(),
  )
  return rendered
}

export function stepper() {
  return screen.getByRole('navigation', { name: '단계' })
}

/** 스테퍼 링크 — 정규식의 동그라미 숫자(①~④)로 칸을 고른다(칸 이름은 시안 문구로 바뀌었다). */
export function stepLink(name: RegExp) {
  const mark = /[①②③④]/.exec(name.source)?.[0]
  return within(stepper()).getByRole('link', {
    name: mark === undefined ? name : new RegExp(`^${mark}`),
  })
}

/** 넷플릭스를 떼어 낸 상태 — 링크·출처·사라짐이 전부 빈 작품. */
export function detachAllNetflix(cowatchTitleId: number) {
  patchCowatchTitleMock(cowatchTitleId, (title) => {
    title.netflixTitles = []
    for (const episode of title.episodes) {
      episode.netflixVideoId = null
      episode.netflixTitleId = null
      episode.linkSource = null
      episode.goneVideoId = null
    }
  })
}

/** 한 쪽 안의 행에서 통산 번호 칸(첫 칸)이 `number`인 행. */
export function rowByNumber(table: HTMLElement, number: number | string) {
  const row = within(table)
    .getAllByRole('row')
    .find(
      (candidate) =>
        within(candidate).queryAllByRole('cell')[0]?.textContent ===
        String(number),
    )
  if (!row) throw new Error(`행이 없다: ${number}`)
  return row
}
