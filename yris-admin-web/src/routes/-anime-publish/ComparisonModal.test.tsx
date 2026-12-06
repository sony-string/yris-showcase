import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 판 대조 모달 (SPEC-FDH-146-publish-web 케이스 55~58).
 *
 * 읽기 전용이라는 것이 이 모달의 전부다(SD-8) — 판 선택·되돌리기 수단이 없고, 어떤 경로로
 * 닫아도 아무 쿼리를 무효화하지 않는다.
 */

const SHOWCASE = '/anime/21/publish'

function recordRequests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    seen.push(`${request.method} ${url.pathname}`)
  })
  return seen
}

async function openComparison(
  user: ReturnType<typeof userEvent.setup>,
  blockLabel = '단서 정리',
) {
  await screen.findByRole('table', { name: '경계 블록 목록' })
  await user.click(screen.getByRole('button', { name: `${blockLabel} 비교` }))
  return screen.findByRole('dialog')
}

describe('<ComparisonModal />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('비교를 누르면 좌우가 사용자 웹 렌더러로 그려진다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    // 회차 요약은 게시본 v2 · 활성 v3이라 좌우 문면이 실제로 갈린다.
    await openComparison(user, '회차별 요약')

    const current = await screen.findByRole('region', { name: '현재 게시본' })
    const active = screen.getByRole('region', { name: '내보낼 활성 판' })

    // JSON이 아니라 사용자가 볼 화면이다 — 시놉시스 문단과 전개 비트 제목이 그대로 선다.
    expect(
      within(current).getByText(
        '하늘 기록소의 문이 열리고, 관측대는 사라진 항로의 좌표를 되찾기 위해 마지막 신호를 추적한다.',
      ),
    ).toBeVisible()
    expect(
      within(current).getByRole('heading', { name: '기록소 개방' }),
    ).toBeVisible()
    expect(within(current).queryByText(/"beats":/)).toBeNull()

    // 판이 다르면 문면도 다르다 — 대조가 볼 것이 그 차이다.
    expect(
      within(active).getByText(
        '봉인돼 있던 하늘 기록소가 열리자, 관측대는 지워진 항로의 좌표를 되찾으려 마지막 신호를 좇기 시작한다.',
      ),
    ).toBeVisible()
  })

  it('블록마다 그 종류의 렌더러로 그린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openComparison(user, '능력 정리')

    // 능력 정리는 표다 — 열 이름과 셀이 표 시맨틱으로 선다(사용자 웹 `AbilityTableBlock`).
    const active = await screen.findByRole('region', { name: '내보낼 활성 판' })
    const table = within(active).getByRole('table')

    expect(
      within(table).getByRole('columnheader', { name: '능력' }),
    ).toBeVisible()
    expect(within(table).getByRole('cell', { name: '항로 감지' })).toBeVisible()
  })

  /** 봉투 안의 알맹이가 그 블록 스키마와 어긋난 판. */
  function serveComparison(payload: unknown) {
    server.use(
      http.get('*/v1/anime/:animeId/publish/comparison', () =>
        HttpResponse.json({
          blockType: 'episode-summary',
          current: null,
          active: { version: 7, payload },
        }),
      ),
    )
  }

  it('봉투 안의 view가 블록 계약과 어긋나면 사유와 원문을 대신 보여 준다', async () => {
    const user = userEvent.setup()
    // 사용자 웹은 이럴 때 블록을 숨기지만, 어드민은 무엇이 어긋났는지를 봐야 한다.
    serveComparison({
      view: { synopsis: '요약', beats: '배열이 아님' },
      fillerOverlay: null,
    })

    await renderAppWithSession({ initialPath: SHOWCASE })
    await openComparison(user)
    const active = await screen.findByRole('region', { name: '내보낼 활성 판' })

    expect(
      within(active).getByText(
        '이 판의 payload가 블록 계약과 어긋나 미리보기를 그릴 수 없습니다 — 아래 원문으로 확인해 주세요.',
      ),
    ).toBeVisible()
    // 숨기지 않는다 — 원문이 남아야 어디가 어긋났는지 짚을 수 있다.
    expect(within(active).getByText(/배열이 아님/)).toBeVisible()
  })

  it('봉투에 view가 없으면 같은 자리에서 원문으로 떨어진다', async () => {
    const user = userEvent.setup()
    /*
     * `view` 없는 게시본은 **올라가면 안 되는 payload**다 — 서빙에서 core-api가 예외를
     * 던진다(`GuideViewRepository.toBlock`). 어드민은 게시 전에 그것을 볼 수 있어야 한다.
     */
    serveComparison({ fillerOverlay: { view: { synopsis: '오버레이만' } } })

    await renderAppWithSession({ initialPath: SHOWCASE })
    await openComparison(user)
    const active = await screen.findByRole('region', { name: '내보낼 활성 판' })

    expect(
      within(active).getByText(
        '이 판의 payload가 블록 계약과 어긋나 미리보기를 그릴 수 없습니다 — 아래 원문으로 확인해 주세요.',
      ),
    ).toBeVisible()
    expect(within(active).getByText(/오버레이만/)).toBeVisible()
  })

  it('한 번도 게시된 적 없는 블록은 왼쪽이 비어 있음으로 뜬다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: '/anime/36/publish' })
    await openComparison(user, '회차별 요약')

    const current = await screen.findByRole('region', { name: '현재 게시본' })

    expect(
      within(current).getByText('한 번도 게시된 적이 없습니다.'),
    ).toBeVisible()
  })

  it('닫아도 아무 쿼리가 무효화되지 않는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openComparison(user)
    await screen.findByRole('region', { name: '현재 게시본' })

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '닫기' }))

    // 재조회 지도 — 판 비교는 「없음」이다. 닫기가 조회를 일으키면 그 지도가 깨진다.
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(seen).toStrictEqual([])
  })

  it('모달 안에 판 선택과 되돌리기 수단이 없다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    const dialog = await openComparison(user, '인물 관계도')
    await screen.findByRole('region', { name: '현재 게시본' })

    /*
     * 판(버전) 축은 블록 뷰 탭 소유다(SD-8) — 여기 조작 수단을 두면 축이 둘로 갈린다.
     *
     * 「버튼이 닫기 하나뿐」으로 재지 않는다 — 미리보기가 사용자 웹 렌더러라 블록 자체가
     * 조작을 가질 수 있다(관계도의 확대·전체화면). 재야 하는 것은 **판을 바꾸는 수단**이다.
     */
    const controls = within(dialog)
      .getAllByRole('button')
      .map((button) => button.getAttribute('aria-label') ?? button.textContent)
    expect(controls).not.toContain('되돌리기')
    expect(controls.filter((name) => name?.includes('판'))).toStrictEqual([])
    expect(
      within(dialog).getByText('판 선택·되돌리기는 이 화면에 없습니다'),
    ).toBeVisible()
  })
})
