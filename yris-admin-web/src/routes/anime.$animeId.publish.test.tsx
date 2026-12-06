import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품 게시 탭 — 진입 3콜·검색 파라미터·영역 격리 (SPEC-FDH-146-publish-web 케이스 1~7·59~63·66).
 *
 * 표·메타·실행·공개 축은 영역별 파일이 진다. 이 파일이 보는 것은 **탭이 소유한 것**뿐이다 —
 * 어떤 요청이 언제 나가는가, 그리고 한 영역이 접혀도 나머지가 서는가.
 */

const SHOWCASE = '/anime/21/publish'

/** 나간 요청을 그대로 적는다 — 「무엇이 나갔나」와 「나가지 않았나」를 같은 자로 잰다. */
function recordRequests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    seen.push(`${request.method} ${url.pathname}${url.search}`)
  })
  return seen
}

function publishRequests(seen: string[]) {
  return seen.filter((line) => line.includes('/publish'))
}

describe('<AnimePublishPage />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('진입하면 게시 축·공개 축·회차 목록이 각각 나간다', async () => {
    const seen = recordRequests()

    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    await waitFor(() => {
      expect(seen.some((line) => line.includes('/21/publish'))).toBe(true)
      expect(seen.some((line) => line.includes('/21/visibility'))).toBe(true)
      expect(seen.some((line) => line.includes('/21/episodes?page=1'))).toBe(
        true,
      )
    })
  })

  it('주소에 경계·언어가 없으면 두 파라미터 없이 요청한다', async () => {
    const seen = recordRequests()

    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    // 화면이 `ko`·`max`를 대신 채워 보내지 않는다 — 기본값을 정하는 것은 서버다(§3.1 3항).
    expect(publishRequests(seen)).toContain('GET /v1/anime/21/publish')
  })

  it('경계를 바꾸면 주소가 그 경계가 되고 게시 축만 다시 나간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    const seen = recordRequests()
    await user.click(screen.getByRole('combobox', { name: '게시 경계' }))
    await user.click(await screen.findByRole('option', { name: '6화 경계' }))

    await waitFor(() => {
      expect(publishRequests(seen)).toContain(
        'GET /v1/anime/21/publish?boundary=6',
      )
    })
    // 메모리 히스토리라 주소는 라우터가 들고 있다 — 검색 파라미터가 곧 화면의 축이다.
    expect(router.state.location.searchStr).toBe('?boundary=6')
    // 재조회 지도 — 경계 전환은 게시 축뿐이다. 공개 축·회차 목록은 바뀔 값이 없다.
    expect(seen.some((line) => line.includes('/21/visibility'))).toBe(false)
  })

  it('언어를 바꾸면 표와 업로드 목록이 그 언어로 바뀌고 지표는 그대로다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByText('21:12:ko:episode-summary')

    await user.click(screen.getByRole('radio', { name: 'EN' }))

    expect(await screen.findByText('21:12:en:episode-summary')).toBeVisible()
    // 지표 3종은 양 언어 합산이라 언어를 바꿔도 값이 그대로다(형제 SPEC §2 8항).
    expect(screen.getByText('20')).toBeVisible()
    expect(screen.getByText('6')).toBeVisible()
  })

  it('어휘 밖 언어는 미지정으로 접히고 요청에 실리지 않는다', async () => {
    const seen = recordRequests()

    await renderAppWithSession({ initialPath: `${SHOWCASE}?lang=jp` })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    // `catch`가 어휘 밖 값을 미지정으로 접는다 — 주소를 손으로 고쳐도 화면이 깨지지 않는다.
    expect(publishRequests(seen)).toContain('GET /v1/anime/21/publish')
  })

  it('경계 선택지는 1화부터 적재된 최대 회차까지다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    await user.click(screen.getByRole('combobox', { name: '게시 경계' }))

    expect(
      await screen.findByRole('option', { name: '1화 경계' }),
    ).toBeVisible()
    expect(screen.getByRole('option', { name: '12화 경계' })).toBeVisible()
    expect(screen.queryByRole('option', { name: '13화 경계' })).toBeNull()
  })

  it('적재된 회차가 0건이면 경계 선택이 잠기고 공개 chip과 토글이 없다', async () => {
    await renderAppWithSession({ initialPath: '/anime/34/publish' })

    expect(
      await screen.findByText('아직 적재되지 않았습니다'),
    ).toBeInTheDocument()
    // `disabledMessage`가 붙은 Astryx 트리거는 사유가 초점으로 읽히도록 `aria-disabled`를 쓴다.
    expect(screen.getByRole('combobox', { name: '게시 경계' })).toHaveAttribute(
      'aria-disabled',
      'true',
    )
    expect(screen.queryByText('공개 중')).toBeNull()
    expect(screen.queryByRole('button', { name: '이 회차 가리기' })).toBeNull()
  })

  it('공개 축만 실패하면 그 영역만 접히고 게시 축은 그대로 선다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/visibility',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: SHOWCASE })

    expect(
      await screen.findByRole('button', { name: '작품 공개 상태 다시 시도' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('table', { name: '경계 블록 목록' }),
    ).toBeInTheDocument()
  })

  it('계약 표면 장애는 영역 오류에 그 사유로 뜬다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/publish', () =>
        HttpResponse.json(
          {
            type: 'contract-unavailable',
            title: 'contract-unavailable',
            status: 502,
            detail: 'review queue view is unreachable',
          },
          { status: 502 },
        ),
      ),
    )

    await renderAppWithSession({ initialPath: SHOWCASE })

    expect(
      await screen.findByText(
        '파이프라인 계약을 읽지 못했습니다. 잠시 뒤 다시 시도해 주세요.',
      ),
    ).toBeInTheDocument()
    // 서버 `detail`은 진단용 영문이라 화면에 싣지 않는다(§3.5 4항).
    expect(screen.queryByText(/review queue view/)).toBeNull()
  })

  it('없는 작품이면 작품을 찾을 수 없다고 뜬다', async () => {
    await renderAppWithSession({ initialPath: '/anime/999/publish' })

    expect(
      await screen.findByText('작품을 찾을 수 없습니다.'),
    ).toBeInTheDocument()
  })

  it('슬러그를 얻지 못한 실패는 폴백 문구가 뜨고 화면이 멈추지 않는다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/publish',
        () => new HttpResponse('<html>gateway</html>', { status: 503 }),
      ),
    )

    await renderAppWithSession({ initialPath: SHOWCASE })

    expect(await screen.findByText('처리하지 못했습니다.')).toBeInTheDocument()
    // 공개 축은 같은 화면에서 그대로 선다 — 폴백이 화면을 통째로 갈아 끼우지 않는다.
    expect(screen.getByText('작품 공개')).toBeInTheDocument()
  })

  it('모든 요청이 공용 래퍼를 지나 세션 쿠키를 싣는다', async () => {
    const credentials: RequestCredentials[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.url.includes('/publish'))
        credentials.push(request.credentials)
    })

    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(credentials.length).toBeGreaterThan(0)
    expect(credentials.every((value) => value === 'include')).toBe(true)
  })

  it('탭바에서 작품 게시를 누르면 같은 라우트로 이동하고 탭바가 그대로 선다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/21/overviews' })

    await user.click(await screen.findByRole('link', { name: '작품 게시' }))

    expect(
      await screen.findByRole('table', { name: '경계 블록 목록' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: '작품 워크스페이스 탭' }),
    ).toBeInTheDocument()
  })
})
