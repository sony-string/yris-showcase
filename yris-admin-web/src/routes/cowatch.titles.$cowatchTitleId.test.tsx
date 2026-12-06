import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { formatTimestamp } from '@/lib/format-timestamp'
import {
  installTestNetflixExtension,
  resetTestNetflixExtension,
} from '@/test/fake-netflix-extension'
import type { TestNetflixExtension } from '@/test/fake-netflix-extension'
import { renderAppWithSession } from '@/test/test-utils'
import {
  detachAllNetflix,
  problem,
  recordCowatchRequests,
  renderTitle,
  stepLink,
  stepper,
} from './-cowatch-titles/test-support'

/**
 * 같이보기 작품 화면 공통 — 진입·404·단계·실패 배너·쓰기 대기와 캐시
 * (SPEC-FDH-230-web §4 케이스 30~33·35~42·38b).
 *
 * 넷플릭스 다시 수집은 어드민 확장이 모은 뒤 서버에 올린다 — 테스트용 가짜 확장을 꽂는다.
 */

const recorder = recordCowatchRequests()
let fake: TestNetflixExtension

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
  fake = installTestNetflixExtension()
})

afterEach(() => resetTestNetflixExtension())

/** 넷플릭스 설정 조회 말고 넷플릭스·Wikidata를 건드리는 요청. */
function netflixOrWikidataRequests() {
  return recorder.requests.filter(
    (request) =>
      /netflix|wikidata/.test(request.url.pathname) &&
      !request.url.pathname.endsWith('/netflix-config'),
  )
}

/** 확장 확인이 끝나 「넷플릭스 다시 수집」이 켜질 때까지. */
async function waitForRefreshReady() {
  await waitFor(() =>
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeEnabled(),
  )
}

describe('진입', () => {
  it('케이스 30 — 번호가 아닌 주소는 요청 없이 404 화면이다', async () => {
    await renderAppWithSession({ initialPath: '/cowatch/titles/abc' })

    expect(
      await screen.findByRole('heading', { name: '페이지를 찾을 수 없습니다' }),
    ).toBeInTheDocument()
    expect(
      recorder.requests.filter((request) =>
        request.url.pathname.includes('/v1/cowatch-titles'),
      ),
    ).toHaveLength(0)
  })

  it('케이스 31 — 없는 작품이면 목록으로 기록 없이 옮기고 배너를 한 번 보인다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/cowatch/titles/999',
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles'),
    )
    expect(
      await screen.findByText('같이보기 작품을 찾을 수 없다'),
    ).toBeInTheDocument()
    expect(router.history.canGoBack()).toBe(false)
  })

  it('케이스 31 — 새로 읽은 목록에는 그 배너가 없다', async () => {
    await renderAppWithSession({ initialPath: '/cowatch/titles' })

    await screen.findByRole('table', { name: '같이보기 작품 목록' })
    expect(
      screen.queryByText('같이보기 작품을 찾을 수 없다'),
    ).not.toBeInTheDocument()
  })

  it.each(['9', 'x'])('케이스 32 — ?step=%s 는 ① 단계다', async (step) => {
    await renderTitle(`/cowatch/titles/12?step=${step}`, '장송의 프리렌')

    expect(
      screen.getByRole('region', { name: '① TMDB 회차' }),
    ).toBeInTheDocument()
  })

  it('케이스 41 — ① 진입은 로더의 작품 조회 한 번·로더 밖 넷플릭스 설정 한 번뿐이고 Wikidata·확장 연결·TMDB 배경은 없다', async () => {
    await renderTitle('/cowatch/titles/12?step=1', '장송의 프리렌')

    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles/netflix-config')).toHaveLength(1),
    )
    expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(1)
    expect(netflixOrWikidataRequests()).toHaveLength(0)
    expect(recorder.to('/tmdb-backdrops')).toHaveLength(0)
    expect(recorder.images()).toHaveLength(0)
    expect(fake.hellos()).toBe(0)
    expect(fake.jobs).toHaveLength(0)
  })
})

describe('단계', () => {
  it('케이스 33 — 링크가 0개여도 스테퍼 ④와 「③단계로」가 모두 옮겨 준다', async () => {
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/15?step=2',
      '약사의 혼잣말',
    )

    await user.click(screen.getByRole('link', { name: '③단계로' }))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 3 }),
    )

    await user.click(stepLink(/④ 검토·공개/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 4 }),
    )
    expect(
      await screen.findByRole('region', { name: '④ 검토하고 저장' }),
    ).toBeInTheDocument()
  })

  it('케이스 35 — 마지막 수집이 실패했으면 머리에 단계·사유·시각과 그대로인 것을 보인다', async () => {
    await renderTitle('/cowatch/titles/9?step=1', '리틀 위치 아카데미아')

    // 넷플릭스 실패는 옛 `lastError`(TMDB만)가 아니라 넷플릭스 상태 행에 있다(SPEC-FDH-409-admin §3.3).
    const at =
      cowatchTitleMockResponse(9).ottStatus.find(
        (row) => row.provider === 'NETFLIX',
      )?.lastError?.at ?? ''
    expect(
      screen.getByText(
        `마지막 수집 실패 · 넷플릭스 · 넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다 · ${formatTimestamp(at)}`,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('링크·러닝타임·연결·공개는 그대로다'),
    ).toBeInTheDocument()
  })
})

describe('쓰기 대기', () => {
  function holdTmdbRefresh() {
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.post('*/v1/cowatch-titles/:id/tmdb-refresh', async () => {
        await gate
        return undefined
      }),
    )
    return () => release()
  }

  function expectWritesDisabled() {
    for (const name of ['목록 포스터 파일 올리기', '메인 배너 파일 올리기']) {
      expect(screen.getByRole('button', { name })).toBeDisabled()
    }
    for (const link of within(stepper()).getAllByRole('link')) {
      expect(link).not.toHaveAttribute('aria-disabled')
    }
  }

  it('케이스 36 — TMDB 다시 받기 중에는 누른 버튼 옆에 최대 45초를 보이고 이 작품의 쓰기 버튼이 모두 꺼지며 스테퍼는 켜져 있다', async () => {
    const release = holdTmdbRefresh()
    const user = userEvent.setup()
    await renderTitle('/cowatch/titles/12?step=1', '장송의 프리렌')

    await user.click(screen.getByRole('button', { name: 'TMDB 다시 받기' }))

    expect(await screen.findByText('최대 45초')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'TMDB 다시 받기' }),
    ).toBeDisabled()
    expectWritesDisabled()
    act(() => release())
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: 'TMDB 다시 받기' }),
      ).toBeEnabled(),
    )
  })

  it('케이스 36 — 다시 수집 중에는 확장 진행을 회차 수로 보이고 이 작품의 쓰기 버튼이 모두 꺼지며 스테퍼는 켜져 있다', async () => {
    fake.hold('collect')
    const user = userEvent.setup()
    await renderTitle('/cowatch/titles/12?step=2', '장송의 프리렌')
    await waitForRefreshReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    const [job] = fake.jobsOf('collect')
    act(() =>
      job.send({ type: 'progress', stage: 'page', lookups: 0, found: 12 }),
    )

    expect(
      await screen.findByText('넷플릭스에서 모으는 중 · 회차 12개'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
    ).toBeDisabled()
    expect(screen.getByRole('button', { name: '1화 링크 떼기' })).toBeDisabled()
    expect(
      screen.getByRole('button', { name: '넷플릭스 81726714 떼기' }),
    ).toBeDisabled()
    expectWritesDisabled()
    act(() => job.replyDefault())
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
      ).toBeEnabled(),
    )
  })

  it('케이스 37 — 「넷플릭스 다시 수집」을 두 번 눌러도 확장 수집·올리기는 한 번씩이다', async () => {
    fake.hold('collect')
    const user = userEvent.setup()
    await renderTitle('/cowatch/titles/12?step=2', '장송의 프리렌')
    await waitForRefreshReady()
    const button = screen.getByRole('button', { name: '넷플릭스 다시 수집' })

    await user.click(button)
    await user.click(button)
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    act(() => fake.jobsOf('collect')[0].replyDefault())

    await waitFor(() => expect(button).toBeEnabled())
    expect(fake.jobsOf('collect')).toHaveLength(1)
    expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(1)
  })

  it('케이스 38 — 확장이 모으는 중 ③으로 갔다 ②로 돌아와도 작업이 이어지고 요약 줄이 보이며 표가 응답으로 바뀐다', async () => {
    fake.hold('collect')
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/12?step=2',
      '장송의 프리렌',
    )
    await waitForRefreshReady()

    await user.click(screen.getByRole('button', { name: '넷플릭스 다시 수집' }))
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))
    await user.click(stepLink(/③ 우리 회차 연결/))
    await waitFor(() =>
      expect(router.state.location.search).toEqual({ step: 3 }),
    )
    const [job] = fake.jobsOf('collect')
    expect(job.isClosed).toBe(false)
    act(() => job.replyDefault())
    await waitFor(() =>
      expect(recorder.to('/netflix-refresh', 'POST')).toHaveLength(1),
    )
    await user.click(stepLink(/② 넷플릭스 링크/))

    // 목의 다시 수집은 사라진 25화를 되살리고 빈 26화를 채운다 — 표가 응답으로 바뀐 증거다.
    expect(
      await screen.findByText(/^새로 끼움 1 · 사라짐 없음 · 돌아옴 25화/),
    ).toBeInTheDocument()
    expect(screen.getByText('빔 0')).toBeInTheDocument()
  })

  it('케이스 38b — 미리 모으는 중 사이드바로 목록에 가면 포트를 닫고 아무것도 올리지 않는다', async () => {
    detachAllNetflix(12)
    fake.hold('collect')
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/12?step=2',
      '장송의 프리렌',
    )
    await waitFor(() => expect(fake.jobsOf('collect')).toHaveLength(1))

    await user.click(
      within(
        screen.getByRole('navigation', { name: '어드민 전역 메뉴' }),
      ).getByRole('link', { name: /^같이보기 작품/ }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles'),
    )

    const [job] = fake.jobsOf('collect')
    await waitFor(() => expect(job.isClosed).toBe(true))
    act(() => job.replyDefault())
    expect(recorder.to('/netflix-previews', 'POST')).toHaveLength(0)
  })
})

describe('결과를 모르는 실패', () => {
  it.each([
    [
      'HTML 504',
      () =>
        new HttpResponse('<html>gateway timeout</html>', {
          status: 504,
          headers: { 'Content-Type': 'text/html' },
        }),
    ],
    ['네트워크 끊김', () => HttpResponse.error()],
    ['응답 parse 실패', () => HttpResponse.json({ result: { nope: true } })],
  ])(
    '케이스 39 — 다시 수집이 %s면 결과를 확인하지 못했다고 하고 작품을 한 번 더 읽는다',
    async (_label, respond) => {
      server.use(
        http.post('*/v1/cowatch-titles/:id/netflix-refresh', () => respond()),
      )
      const user = userEvent.setup()
      await renderTitle('/cowatch/titles/12?step=2', '장송의 프리렌')
      await waitForRefreshReady()
      const before = recorder.to('/v1/cowatch-titles/12').length

      await user.click(
        screen.getByRole('button', { name: '넷플릭스 다시 수집' }),
      )

      expect(
        await screen.findByText('결과를 확인하지 못했다. 작품을 다시 읽었다'),
      ).toBeInTheDocument()
      await waitFor(() =>
        expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(before + 1),
      )
    },
  )

  it('케이스 40 — 쓰는 사이 작품이 지워졌으면(404) 목록으로 옮기고 배너를 보인다', async () => {
    server.use(
      http.put('*/v1/cowatch-titles/:id/episodes/:episodeId/runtime', () =>
        problem(404, 'cowatch-title-not-found'),
      ),
    )
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/12?step=1',
      '장송의 프리렌',
    )

    const input = screen.getByLabelText('1화 저장값(초)')
    await user.clear(input)
    await user.type(input, '1700')
    await user.click(screen.getByRole('button', { name: '1화 러닝타임 저장' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles'),
    )
    expect(
      await screen.findByText('같이보기 작품을 찾을 수 없다'),
    ).toBeInTheDocument()
  })
})

describe('쓰기 뒤 캐시', () => {
  it('케이스 42 — 러닝타임 저장이 성공하면 작품을 다시 읽지 않고 목록·이력은 다시 받는다', async () => {
    const user = userEvent.setup()
    // 이력과 목록을 먼저 한 번씩 받아 둔다 — 캐시가 있어야 무효화 여부가 요청으로 드러난다.
    const { router } = await renderAppWithSession({
      initialPath: '/cowatch/titles/history',
    })
    await screen.findByRole('table', { name: '같이보기 변경 이력' })
    await act(() =>
      router.navigate({ to: '/cowatch/titles', search: { page: 1 } }),
    )
    await screen.findByRole('table', { name: '같이보기 작품 목록' })
    await user.click(
      screen.getByRole('link', { name: '장송의 프리렌 이어서 하기' }),
    )
    await screen.findByRole('heading', { level: 1, name: '같이보기 회차 수집' })
    await within(
      screen.getByRole('navigation', { name: '빵부스러기' }),
    ).findByText('장송의 프리렌')
    const titleReads = recorder.to('/v1/cowatch-titles/12').length

    const input = screen.getByLabelText('1화 저장값(초)')
    await user.clear(input)
    await user.type(input, '1700')
    await user.click(screen.getByRole('button', { name: '1화 러닝타임 저장' }))
    await waitFor(() => expect(recorder.to('/runtime', 'PUT')).toHaveLength(1))
    expect(await screen.findByText('수동')).toBeInTheDocument()
    expect(recorder.to('/v1/cowatch-titles/12')).toHaveLength(titleReads)

    // 목록은 신선도(60초) 안이지만 무효화됐으므로 돌아가면 다시 받는다.
    const listReads = recorder.to('/v1/cowatch-titles').length
    await act(() =>
      router.navigate({ to: '/cowatch/titles', search: { page: 1 } }),
    )
    await waitFor(() =>
      expect(recorder.to('/v1/cowatch-titles').length).toBeGreaterThan(
        listReads,
      ),
    )
    const historyReads = recorder.to('/history').length
    await act(() =>
      router.navigate({ to: '/cowatch/titles/history', search: { page: 1 } }),
    )
    await waitFor(() =>
      expect(recorder.to('/history').length).toBeGreaterThan(historyReads),
    )
  })
})
