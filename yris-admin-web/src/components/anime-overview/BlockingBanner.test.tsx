import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 차단 배너 — 신호 2종 노출·0건 숨김 (SPEC 케이스 1·2).
 *
 * 배너는 개요 탭 안에서만 존재하므로 화면째 띄워 검증한다.
 */

const blockingArea = () => screen.getByRole('region', { name: '차단 신호' })

function signalsResponse(mapping: number, absence: number) {
  return HttpResponse.json({
    subtitleMappingUnresolvedCount: mapping,
    subtitleAbsenceUnconfirmedCount: absence,
  })
}

describe('<BlockingBanner />', () => {
  it('차단 신호 2종의 건수와 매핑 확정 탭 동선을 함께 그린다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/blocking-signals', () =>
        signalsResponse(21, 3),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '차단 신호' }),
    ).toHaveTextContent('자막 매핑 미해소 21건')
    expect(blockingArea()).toHaveTextContent('자막 부재 미확정 3건')
    expect(
      within(blockingArea()).getByRole('link', {
        name: '매핑 확정 탭에서 확인하기 →',
      }),
    ).toHaveAttribute('href', '/anime/23/subtitles')
  })

  it('두 신호가 모두 0건이면 배너를 그리지 않는다', async () => {
    let requestCount = 0
    server.use(
      http.get('*/v1/anime/:animeId/blocking-signals', () => {
        requestCount += 1
        return signalsResponse(0, 0)
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    // 다른 영역이 그려진 시점이면 배너 조회도 끝나 있다 — 다섯 조회가 함께 나간다.
    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toBeInTheDocument()
    await waitFor(() => expect(requestCount).toBe(1))
    expect(
      screen.queryByRole('region', { name: '차단 신호' }),
    ).not.toBeInTheDocument()
  })

  it('차단 신호 조회만 실패하면 그 영역만 오류·재시도로 바뀐다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/blocking-signals',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '차단 신호' }),
    ).toHaveTextContent('불러오지 못했습니다')
    expect(
      within(blockingArea()).getByRole('button', {
        name: '차단 신호 다시 시도',
      }),
    ).toBeInTheDocument()
    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toBeInTheDocument()
  })
})
