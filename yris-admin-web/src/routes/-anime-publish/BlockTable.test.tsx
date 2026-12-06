import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 경계 블록 표·지표·업로드 목록 (SPEC-FDH-146-publish-web 케이스 8~18).
 *
 * 여기서 보는 것은 **화면이 응답을 그대로 그리는가**다 — 다시 정렬하지 않고, 다시 세지 않고,
 * 상태 어휘를 옮기지 않는가.
 */

const SHOWCASE = '/anime/21/publish'

const table = () => screen.getByRole('table', { name: '경계 블록 목록' })
const uploadArea = () => screen.getByRole('region', { name: '업로드 대상' })

/** 그 블록 행 하나 — 행마다 같은 이름의 pill이 서므로 행으로 좁혀야 뜻이 갈린다. */
function blockRow(label: string) {
  return within(table()).getByRole('row', { name: new RegExp(label) })
}

describe('<BlockTable />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  it('승인·게시 두 상태의 행만 뜬다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    const rows = within(table()).getAllByRole('row')
    // 머리행 1 + 본문 8 — `draft`·`validated`·`hidden`은 이 표에 오지 않는다(SD-9).
    expect(rows).toHaveLength(9)
    expect(within(table()).getByText('회차별 요약')).toBeInTheDocument()
  })

  it('상태 pill은 계약값을 그대로 적는다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    // 검수 상태 머신의 어휘라 한글로 옮기면 블록 뷰 탭과 어긋난다(§2 표 5-1항).
    expect(within(blockRow('회차별 요약')).getByText('approved')).toBeVisible()
    expect(within(blockRow('시즌별 요약')).getByText('published')).toBeVisible()
  })

  it('신호가 있는 행에 신호 pill이 붙는다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(within(blockRow('회차별 요약')).getByText('2 신호')).toBeVisible()
    expect(within(blockRow('단서 정리')).getByText('1 신호')).toBeVisible()
  })

  it('신호가 0이면 신호 pill을 그리지 않는다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(within(blockRow('전투 기록')).queryByText(/신호/)).toBeNull()
  })

  it('한 번도 게시된 적 없는 행은 현재 게시본 칸이 비어 있다', async () => {
    await renderAppWithSession({ initialPath: '/anime/36/publish' })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(within(blockRow('회차별 요약')).getByText('—')).toBeVisible()
  })

  it('승인 0건인 경계는 승인 전 안내가 뜨고 게시 버튼이 잠긴다', async () => {
    await renderAppWithSession({ initialPath: `${SHOWCASE}?boundary=7` })

    // 표 자리와 실행 줄 둘 다 이 문장을 쓴다 — SPEC이 두 자리에 같은 문안을 못 박았다.
    expect(
      await screen.findAllByText('이 경계는 아직 승인 전입니다.'),
    ).toHaveLength(2)
    expect(
      screen.getByText(
        '블록 뷰 탭에서 검수·승인하면 여기에 게시 대상으로 나타납니다.',
      ),
    ).toBeVisible()
    expect(screen.getByRole('button', { name: '이 회차 게시' })).toBeDisabled()
  })

  it('지표 3종을 응답 값 그대로 그린다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    // 화면이 다시 세지 않는다 — 표 8행·목록 3건과 무관하게 응답의 20/10/6이다(§3.3 1항).
    expect(screen.getByText('20')).toBeVisible()
    expect(screen.getByText('10')).toBeVisible()
    expect(screen.getByText('6')).toBeVisible()
  })

  it('지표에 언어 축을 적어 목록 건수와의 차이를 드러낸다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    // 이 표기가 없으면 「대기 6인데 목록은 3건」이 화면 결함으로 읽힌다(§2 표 9-1항).
    expect(screen.getAllByText('ko·en 합산')).toHaveLength(3)
    expect(within(uploadArea()).getAllByRole('listitem')).toHaveLength(3)
  })

  it('격리 제외는 건수와 사유를 목록 아래에 적는다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(
      within(uploadArea()).getByText(
        '격리 마커가 붙은 뷰 1건(oversize_400kb)은 승격 큐에서 자동 제외됩니다. 목록에 없어도 정상입니다.',
      ),
    ).toBeVisible()
  })

  it('격리 안내는 선택 언어로 좁혀 그리지 않는다', async () => {
    // 반대 언어만 격리된 경우다 — 좁혀 그리면 그 제외 사실이 화면에서 사라진다(FR-5 위반).
    server.use(
      http.get('*/v1/anime/:animeId/publish', ({ request }) => {
        const lang = new URL(request.url).searchParams.get('lang') ?? 'ko'
        return HttpResponse.json({
          meta: {
            publishedAt: '2026-08-08T05:20:00Z',
            loadedEpisodeCount: 12,
          },
          boundary: { selected: 12, max: 12, episodeId: 2112 },
          episodeVisibility: 'opened',
          metrics: { generatedViews: 4, published: 2, pending: 2 },
          rows: [
            {
              blockType: 'episode-summary',
              status: 'approved',
              signalCount: 0,
              currentPublished: null,
            },
          ],
          pendingItems: [
            { viewKey: `21:12:${lang}:episode-summary`, version: 1 },
          ],
          // 값 자체가 양 언어다 — ko를 보고 있어도 그대로 실린다(§2 표 14항).
          excludedIsolated: { count: 1, reasons: ['oversize_400kb'] },
        })
      }),
    )

    await renderAppWithSession({ initialPath: `${SHOWCASE}?lang=ko` })

    expect(
      await within(uploadArea()).findByText(/격리 마커가 붙은 뷰 1건/),
    ).toBeVisible()
  })

  it('업로드할 대기가 없으면 목록 자리에 빈 상태가 뜬다', async () => {
    await renderAppWithSession({ initialPath: '/anime/35/publish' })

    expect(
      await screen.findByText('이 경계에 업로드할 대기가 없습니다.'),
    ).toBeInTheDocument()
  })
})
