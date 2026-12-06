import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 메타 적재 상태와 메타 게시 (SPEC-FDH-146-publish-web 케이스 19~27).
 *
 * 요점 둘이다 — **확인 없이 바로 실행하는가**(재실행이 더하기만이라 무해하다), 그리고
 * **메타가 없을 때 블록 게시 요청을 아예 보내지 않는가**(서버 409를 화면 가드로 대신하지 않는다).
 */

const SHOWCASE = '/anime/21/publish'
const NOT_LOADED = '/anime/34/publish'

function recordRequests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    seen.push(`${request.method} ${url.pathname}`)
  })
  return seen
}

/** 메타 게시만 실패시키는 대역 — 409 4종은 화면 가드를 지나온 실패다(§3.5 1항). */
function metaConflict(slug: string) {
  return http.post('*/v1/anime/:animeId/publish/meta', () =>
    HttpResponse.json(
      { type: slug, title: slug, status: 409, detail: 'season 2' },
      { status: 409 },
    ),
  )
}

describe('<MetaStrip />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('한 번도 적재되지 않은 작품은 아직 적재되지 않았다고 적는다', async () => {
    await renderAppWithSession({ initialPath: NOT_LOADED })

    expect(
      await screen.findByText('아직 적재되지 않았습니다'),
    ).toBeInTheDocument()
  })

  it('적재된 작품은 적재 회차와 시각을 적는다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })

    expect(await screen.findByText(/12화까지 적재됨 · /)).toBeInTheDocument()
  })

  it('메타 게시를 누르면 확인 줄 없이 바로 요청이 나간다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '메타 게시' }))

    await waitFor(() => {
      expect(seen).toContain('POST /v1/anime/34/publish/meta')
    })
  })

  it('메타 게시가 성공하면 게시 축을 다시 읽고 증가분을 인라인으로 적는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '메타 게시' }))

    expect(
      await screen.findByText(
        '시즌 1건 · 회차 12건 · 제목 번역 12건을 적재했습니다',
      ),
    ).toBeInTheDocument()
    // 재조회 지도 — 메타 게시는 게시 축 하나다.
    await waitFor(() => {
      expect(
        seen.filter((line) => line === 'GET /v1/anime/34/publish').length,
      ).toBeGreaterThan(0)
    })
  })

  it('늘어난 회차가 없으면 늘어난 것이 없다고 적는다', async () => {
    const user = userEvent.setup()
    // 이미 적재된 작품의 재실행이다 — 시각만 갱신되고 증가분 3종은 0이다(형제 SPEC §2 메타 20항).
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByText(/12화까지 적재됨/)

    await user.click(screen.getByRole('button', { name: '메타 게시' }))

    expect(
      await screen.findByText('늘어난 회차가 없습니다'),
    ).toBeInTheDocument()
  })

  it('메타가 없으면 이 회차 게시가 잠기고 사유가 함께 뜬다', async () => {
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    expect(screen.getByRole('button', { name: '이 회차 게시' })).toBeDisabled()
    expect(
      screen.getByText('메타를 먼저 올려야 블록을 게시할 수 있습니다.'),
    ).toBeVisible()
  })

  it('메타가 없는 작품에서는 블록 게시 요청이 나가지 않는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    const seen = recordRequests()
    // 잠긴 버튼을 눌러도 아무 일이 없어야 한다 — 서버 409를 화면 가드로 대신하지 않는다.
    await user.click(screen.getByRole('button', { name: '이 회차 게시' }))

    expect(seen.some((line) => line.includes('/publish/boundaries'))).toBe(
      false,
    )
  })

  it('시즌 정합 검사가 실패하면 메타 줄에 그 사유가 뜬다', async () => {
    const user = userEvent.setup()
    server.use(metaConflict('season-axis-unresolved'))
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    await user.click(screen.getByRole('button', { name: '메타 게시' }))

    expect(
      await screen.findByText(
        '시즌 정보가 맞지 않아 적재하지 못했습니다. 파이프라인 시즌 축을 확인해 주세요.',
      ),
    ).toBeInTheDocument()
    // `detail`은 진단용 영문이라 문구에 붙이지 않는다(§3.5 4항).
    expect(screen.queryByText(/season 2/)).toBeNull()
  })

  it('통산 번호가 어긋나면 메타 줄에 그 사유가 뜬다', async () => {
    const user = userEvent.setup()
    server.use(metaConflict('absolute-number-conflict'))
    await renderAppWithSession({ initialPath: NOT_LOADED })
    await screen.findByText('아직 적재되지 않았습니다')

    await user.click(screen.getByRole('button', { name: '메타 게시' }))

    expect(
      await screen.findByText(
        '통산 회차 번호가 저장된 값과 어긋나 적재하지 못했습니다.',
      ),
    ).toBeInTheDocument()
  })
})
