import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 경계 블록 게시 실행 (SPEC-FDH-146-publish-web 케이스 28~40).
 *
 * 이 파일의 중심은 하나다 — **부분 실패도 200이라 상태 코드로 가르지 않는다**(SD-4). 그
 * 사실을 놓치면 화면이 「성공했습니다」를 띄운 채 절반이 안 나간 상태로 끝난다.
 */

const SHOWCASE = '/anime/21/publish'
const ALL_PUBLISHED = '/anime/35/publish'

function recordRequests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    seen.push(`${request.method} ${url.pathname}`)
  })
  return seen
}

/** 6건 중 2건이 실패한 응답 — HTTP는 200이다. */
function partialFailure() {
  return http.post('*/v1/anime/:animeId/publish/boundaries/:boundary', () =>
    HttpResponse.json({
      published: [
        '21:12:ko:episode-summary',
        '21:12:ko:character-graph',
        '21:12:en:episode-summary',
        '21:12:en:character-graph',
      ],
      failed: [
        { viewKey: '21:12:ko:clue-board', reason: 'marking-rejected' },
        { viewKey: '21:12:en:clue-board', reason: 'upload-failed' },
      ],
      publishedCeiling: 12,
    }),
  )
}

async function openConfirm(user: ReturnType<typeof userEvent.setup>) {
  await screen.findByRole('table', { name: '경계 블록 목록' })
  await user.click(screen.getByRole('button', { name: '이 회차 게시' }))
}

describe('<PublishActionBar />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('이 회차 게시를 누르면 모달 없이 하단에 확인 줄이 뜬다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)

    expect(screen.getByRole('button', { name: '게시 실행' })).toBeVisible()
    expect(screen.getByRole('button', { name: '취소' })).toBeVisible()
    // 이 화면의 모달은 판 대조 하나뿐이다(ARCH §3).
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('확인 줄이 떠 있는 동안 표의 상태와 현재 게시본이 그대로다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    const seen = recordRequests()
    await openConfirm(user)

    const table = screen.getByRole('table', { name: '경계 블록 목록' })
    expect(within(table).getAllByText('approved')).toHaveLength(3)
    expect(seen.some((line) => line.includes('/publish/boundaries'))).toBe(
      false,
    )
  })

  it('영향 범위는 블록 수와 뷰 수를 각각 응답에서 가져온다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)

    // 3은 업로드 목록의 길이, 6은 지표다 — 한쪽에서 다른 쪽을 도출하지 않는다(§2 블록 4항).
    expect(
      screen.getByText(
        '3개 블록(뷰 6건)을 DynamoDB에 올리고 published로 마킹합니다.',
      ),
    ).toBeVisible()
  })

  it('취소를 누르면 확인 줄이 닫히고 요청이 나가지 않는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    const seen = recordRequests()
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '취소' }))

    expect(screen.queryByRole('button', { name: '게시 실행' })).toBeNull()
    expect(seen.some((line) => line.includes('/publish/boundaries'))).toBe(
      false,
    )
  })

  it('대기가 0건이면 전부 게시된 상태로 적고 게시 버튼을 잠근다', async () => {
    await renderAppWithSession({ initialPath: ALL_PUBLISHED })

    expect(
      await screen.findByText('이 경계는 전부 게시된 상태입니다.'),
    ).toBeInTheDocument()
    // 시안이 활성으로 그린 자리를 FR-9로 되돌린 것이다(§6.7 ④) — 시안이 고쳐져도 이쪽이 정본이다.
    expect(screen.getByRole('button', { name: '이 회차 게시' })).toBeDisabled()
  })

  it('전부 성공하면 성공 문구가 뜨고 게시 축과 회차 목록을 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    const seen = recordRequests()
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    expect(
      await screen.findByText(
        '6건을 게시했습니다. 게시 상한 회차는 12화입니다.',
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(seen).toContain('GET /v1/anime/21/publish')
      expect(seen).toContain('GET /v1/anime/21/episodes')
    })
  })

  it('부분 실패도 200이라 상태 코드가 아니라 실패 목록으로 가른다', async () => {
    const user = userEvent.setup()
    server.use(partialFailure())
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    // 200인데도 성공 문구가 아니라 실패 표시로 간다.
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.queryByText(/4건을 게시했습니다/)).toBeNull()
  })

  it('부분 실패는 실패 건수와 사유를 적고 성공분이 남는다는 사실을 함께 적는다', async () => {
    const user = userEvent.setup()
    server.use(partialFailure())
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    expect(
      await screen.findByText(
        '2건을 게시하지 못했습니다. 성공한 4건은 게시된 채 남습니다.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '재시도' })).toBeVisible()
  })

  it('실패 사유는 서버 코드가 아니라 화면 문구로 뜬다', async () => {
    const user = userEvent.setup()
    server.use(partialFailure())
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    expect(
      await screen.findByText(
        '21:12:ko:clue-board — 업로드 뒤 published 마킹이 거부됐습니다',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText(/marking-rejected/)).toBeNull()
  })

  it('재시도는 같은 경계 게시를 그대로 다시 호출한다', async () => {
    const user = userEvent.setup()
    server.use(partialFailure())
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))
    await screen.findByRole('button', { name: '재시도' })

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '재시도' }))

    // 실패분만 골라 보내는 수단이 계약에 없고 두 쓰기가 다 멱등이라 재호출이 곧 재시도다.
    await waitFor(() => {
      expect(seen).toContain('POST /v1/anime/21/publish/boundaries/12')
    })
  })

  it('상한 반영이 실패하면 그 사실을 알리고 숫자를 짓지 않는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/anime/:animeId/publish/boundaries/:boundary', () =>
        HttpResponse.json({
          published: ['21:12:ko:episode-summary'],
          failed: [{ viewKey: '21:meta', reason: 'ceiling-upload-failed' }],
          publishedCeiling: null,
        }),
      ),
    )
    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    expect(
      await screen.findByText(
        '게시 상한 회차를 반영하지 못했습니다. 상한 아이템만 다시 올려야 합니다.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByText(/게시 상한 회차는 .*화입니다/)).toBeNull()
  })

  it('실패한 뒤에도 게시 축과 회차 목록을 다시 읽는다', async () => {
    const user = userEvent.setup()
    server.use(partialFailure())
    await renderAppWithSession({ initialPath: SHOWCASE })
    const seen = recordRequests()
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))
    await screen.findByRole('button', { name: '재시도' })

    // 성공분이 표에 반영돼야 한다 — 실패가 섞였다고 재조회를 건너뛰지 않는다(§2 블록 19항).
    await waitFor(() => {
      expect(seen).toContain('GET /v1/anime/21/publish')
      expect(seen).toContain('GET /v1/anime/21/episodes')
    })
  })

  it('실행 중에는 진행률을 그리지 않고 버튼만 잠근다', async () => {
    const user = userEvent.setup()
    let release: () => void = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.post(
        '*/v1/anime/:animeId/publish/boundaries/:boundary',
        async () => {
          await held
          return HttpResponse.json({
            published: [],
            failed: [],
            publishedCeiling: 12,
          })
        },
      ),
    )

    await renderAppWithSession({ initialPath: SHOWCASE })
    await openConfirm(user)
    await user.click(screen.getByRole('button', { name: '게시 실행' }))

    // 요청 하나가 끝까지 도는 동기 실행이라 화면이 중간을 모른다(ARCH §6 D-1).
    expect(await screen.findByText('게시하는 중입니다…')).toBeInTheDocument()
    expect(screen.queryByRole('progressbar')).toBeNull()
    expect(screen.queryByText(/창을 닫아도/)).toBeNull()

    release()
    await screen.findByText(/게시했습니다/)
  })
})
