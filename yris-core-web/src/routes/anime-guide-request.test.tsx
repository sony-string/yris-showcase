import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import { setMockSignedIn } from '@/mocks/handlers'
import { setMockGuideRequests } from '@/mocks/guide-requests'
import { setMockVisitorCookie } from '@/mocks/visitor'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { STORAGE_KEYS } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'

const VISITOR_ID = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'

function card(animeId: number, title: string) {
  return {
    animeId,
    title,
    coverAssetUrl: `https://cdn.yris.test/covers/${animeId}.jpg`,
    genreCode: null,
    totalEpisodes: null,
    recentView: null,
    hasViewableGuide: false,
  }
}

function givenPreparingAnime() {
  server.use(
    http.get('*/v1/anime', () =>
      HttpResponse.json({
        items: [card(21, '【최애의 아이】'), card(22, '황천의 츠가이')],
      }),
    ),
  )
}

/** 가이드 요청 계열 요청만 기록한다 — 메서드·경로·방문자 헤더. */
function recordGuideRequestCalls() {
  const calls: { method: string; path: string; visitorId: string | null }[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (!url.pathname.includes('guide-requests')) return
    calls.push({
      method: request.method,
      path: url.pathname,
      visitorId: request.headers.get('X-Yris-Visitor-Id'),
    })
  })
  return calls
}

function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

function givenAnonymous() {
  useAuthStore.getState().clear()
}

async function findCard(title: string) {
  const heading = await screen.findByRole('heading', { name: title })
  const article = heading.closest('article')
  if (article === null) throw new Error('카드를 찾지 못했다')
  return within(article)
}

describe('AnimePage 가이드 요청', () => {
  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('비회원은 페이지에 들어오는 것만으로 방문자 번호를 만들지 않고 요청 상태도 묻지 않는다', async () => {
    givenAnonymous()
    givenPreparingAnime()
    const calls = recordGuideRequestCalls()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')
    expect(
      await oshi.findByRole('button', { name: '가이드 요청', pressed: false }),
    ).toBeEnabled()
    expect(window.localStorage.getItem(STORAGE_KEYS.visitorId)).toBeNull()
    expect(calls).toStrictEqual([])
  })

  it('케이스 63 ① — 번호 없는 비회원의 첫 클릭은 헤더 없이 나가고, core 응답의 번호를 저장해 다음 가이드 요청에만 싣는다', async () => {
    givenAnonymous()
    givenPreparingAnime()
    const calls = recordGuideRequestCalls()
    const listHeaders: (string | null)[] = []
    server.events.on('request:start', ({ request }) => {
      if (new URL(request.url).pathname === '/v1/anime') {
        listHeaders.push(request.headers.get('X-Yris-Visitor-Id'))
      }
    })
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')

    await user.click(await oshi.findByRole('button', { name: '가이드 요청' }))
    expect(
      await oshi.findByRole('button', { name: '요청함', pressed: true }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: 'PUT',
        path: '/v1/visitors/guide-requests/21',
        visitorId: null,
      }),
    )
    // 목 core-api가 정한 번호를 응답 헤더로 받아 적었다
    const visitorId = window.localStorage.getItem(STORAGE_KEYS.visitorId)
    expect(visitorId).toMatch(/^[0-9a-f-]{36}$/)

    await user.click(oshi.getByRole('button', { name: '요청함' }))
    expect(
      await oshi.findByRole('button', { name: '가이드 요청', pressed: false }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: 'DELETE',
        path: '/v1/visitors/guide-requests/21',
        visitorId,
      }),
    )
    // 작품 목록 GET에는 싣지 않는다 — 실으면 비로그인 GET마다 CORS 사전 요청이 붙는다
    expect(listHeaders.length).toBeGreaterThan(0)
    expect(listHeaders.every((header) => header === null)).toBe(true)
  })

  it('회원은 서버의 요청 상태를 보고, 요청한 작품을 다시 누르면 취소한다', async () => {
    givenSignedIn()
    setMockGuideRequests([21])
    givenPreparingAnime()
    const calls = recordGuideRequestCalls()
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')

    await user.click(await oshi.findByRole('button', { name: '요청함' }))
    expect(
      await oshi.findByRole('button', { name: '가이드 요청', pressed: false }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: 'DELETE',
        path: '/v1/guide-requests/21',
        visitorId: null,
      }),
    )
  })

  it('요청이 오가는 동안 그 작품 버튼만 잠긴다', async () => {
    givenSignedIn()
    givenPreparingAnime()
    server.use(
      http.put('*/v1/guide-requests/:animeId', async () => {
        await delay('infinite')
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')
    const tsugai = await findCard('황천의 츠가이')

    await user.click(await oshi.findByRole('button', { name: '가이드 요청' }))
    expect(await oshi.findByRole('button', { name: '요청함' })).toHaveAttribute(
      'aria-disabled',
      'true',
    )
    expect(
      tsugai.getByRole('button', { name: '가이드 요청' }),
    ).not.toHaveAttribute('aria-disabled')
  })

  it('요청이 429로 막히면 버튼을 되돌리고 스낵바로 알리며, 「다시 시도」가 같은 요청을 다시 보낸다', async () => {
    givenSignedIn()
    givenPreparingAnime()
    server.use(
      http.put(
        '*/v1/guide-requests/:animeId',
        () =>
          HttpResponse.json(
            {
              type: 'rate-limited',
              title: 'rate-limited',
              status: 429,
              detail: 'mock',
              instance: '/mock',
            },
            { status: 429 },
          ),
        { once: true },
      ),
    )
    const calls = recordGuideRequestCalls()
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')

    await user.click(await oshi.findByRole('button', { name: '가이드 요청' }))
    expect(
      await screen.findByText('【최애의 아이】 요청을 저장하지 못했어요'),
    ).toBeInTheDocument()
    expect(
      oshi.getByRole('button', { name: '가이드 요청', pressed: false }),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '다시 시도' }))
    expect(
      await oshi.findByRole('button', { name: '요청함', pressed: true }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(
        calls.filter(
          (call) =>
            call.method === 'PUT' && call.path === '/v1/guide-requests/21',
        ),
      ).toHaveLength(2),
    )
    expect(
      screen.queryByText('【최애의 아이】 요청을 저장하지 못했어요'),
    ).not.toBeInTheDocument()
  })

  it('취소 저장에 실패하면 「요청함」으로 되돌리고 취소 실패 문구를 띄운다', async () => {
    givenSignedIn()
    setMockGuideRequests([21])
    givenPreparingAnime()
    server.use(
      http.delete(
        '*/v1/guide-requests/:animeId',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    const user = userEvent.setup()
    await renderApp({ initialPath: '/anime' })
    const oshi = await findCard('【최애의 아이】')

    await user.click(await oshi.findByRole('button', { name: '요청함' }))
    expect(
      await screen.findByText('【최애의 아이】 요청 취소를 저장하지 못했어요'),
    ).toBeInTheDocument()
    expect(
      oshi.getByRole('button', { name: '요청함', pressed: true }),
    ).toBeInTheDocument()
  })

  it('케이스 63 ② — 번호가 있는 채로 로그인하면 회원 가이드 요청 조회에 번호를 싣고, core가 옮긴 결과를 받는다', async () => {
    window.localStorage.setItem(STORAGE_KEYS.visitorId, VISITOR_ID)
    setMockGuideRequests([], { [VISITOR_ID]: [22] })
    givenSignedIn()
    givenPreparingAnime()
    const calls = recordGuideRequestCalls()
    await renderApp({ initialPath: '/anime' })
    const tsugai = await findCard('황천의 츠가이')

    expect(
      await tsugai.findByRole('button', { name: '요청함', pressed: true }),
    ).toBeInTheDocument()
    expect(calls).toContainEqual({
      method: 'GET',
      path: '/v1/guide-requests',
      visitorId: VISITOR_ID,
    })
    // 옮기기는 core-api 몫이다 — FE는 따로 부르지 않고 번호도 지우지 않는다
    expect(calls.some((call) => call.method === 'POST')).toBe(false)
    expect(window.localStorage.getItem(STORAGE_KEYS.visitorId)).toBe(VISITOR_ID)
  })

  it('케이스 65 ① — 쿠키가 다른 번호로 먼저 생겨도 저장소의 예전 번호로 남긴 요청이 다음 가이드 요청에서 넘어와 「요청함」으로 보인다', async () => {
    const NEW_VISITOR_ID = '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d'
    // 배포 전 FE가 만든 번호(OLD)로 남긴 요청 · 쿠키는 다른 번호(NEW)로 먼저 발급됐다
    window.localStorage.setItem(STORAGE_KEYS.visitorId, VISITOR_ID)
    setMockGuideRequests([], { [VISITOR_ID]: [22] })
    setMockVisitorCookie(NEW_VISITOR_ID)
    givenAnonymous()
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json(
          { items: [card(21, '【최애의 아이】'), card(22, '황천의 츠가이')] },
          { headers: { 'X-Yris-Visitor-Id': NEW_VISITOR_ID } },
        ),
      ),
    )
    const calls = recordGuideRequestCalls()
    await renderApp({ initialPath: '/anime' })
    const tsugai = await findCard('황천의 츠가이')

    expect(
      await tsugai.findByRole('button', { name: '요청함', pressed: true }),
    ).toBeInTheDocument()
    expect(calls).toContainEqual({
      method: 'GET',
      path: '/v1/visitors/guide-requests',
      visitorId: VISITOR_ID,
    })
    await waitFor(() =>
      expect(window.localStorage.getItem(STORAGE_KEYS.visitorId)).toBe(
        NEW_VISITOR_ID,
      ),
    )
    await waitFor(() =>
      expect(
        window.localStorage.getItem(STORAGE_KEYS.previousVisitorId),
      ).toBeNull(),
    )
  })
})
