import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetPublishMocks } from '@/mocks/publish-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품·회차 공개 축 (SPEC-FDH-146-publish-web 케이스 41~54).
 *
 * 두 축이 **서로 전파하지 않는다**(SD-6)는 것이 이 파일이 지키는 사실이다 — 그래서 작품
 * 토글은 공개 축만 다시 읽고, 회차 토글은 두 입구가 같은 캐시 3벌을 무효화한다(SD-10).
 */

const SHOWCASE = '/anime/21/publish'
/** 목록 강조가 UPDATE로 켜진 채 시작하는 작품이다. */
const ALL_PUBLISHED = '/anime/35/publish'
const LONG_RUN = '/anime/36/publish'
const TITLE_MISSING = '/anime/37/publish'

function recordRequests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    seen.push(`${request.method} ${url.pathname}`)
  })
  return seen
}

const visibilityPanel = () =>
  screen.getByRole('region', { name: '작품·회차 공개 상태' })

const listBadgeOption = (name: string) =>
  within(screen.getByRole('radiogroup', { name: '목록 강조' })).getByRole(
    'radio',
    { name },
  )

describe('<VisibilityPanel />', () => {
  beforeEach(() => {
    resetPublishMocks()
  })

  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('게시 자리에 회차 공개 chip과 가리기 버튼이 함께 뜬다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    expect(screen.getByText('공개 중')).toBeVisible()
    expect(
      screen.getByRole('button', { name: '이 회차 가리기' }),
    ).toBeInTheDocument()
  })

  it('게시 자리에서 회차를 가리면 회차 식별자로 요청이 나간다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))
    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))

    // 통산 번호(12)가 아니라 `episodeId`(2112)로 지목한다(ARCH §5.1).
    await waitFor(() => {
      expect(seen).toContain('PUT /v1/anime/21/episodes/2112/visibility')
    })
  })

  it('회차를 여닫으면 공개 축·게시 축·회차 목록 셋을 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))
    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))

    // 게시 자리와 목록이 같은 값의 두 입구다(SD-10) — 한쪽으로 바꿔도 셋 다 낡는다.
    await waitFor(() => {
      expect(seen).toContain('GET /v1/anime/21/visibility')
      expect(seen).toContain('GET /v1/anime/21/publish')
      expect(seen).toContain('GET /v1/anime/21/episodes')
    })
  })

  it('여는 방향은 확인 없이 바로 나간다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: `${SHOWCASE}?boundary=7` })
    await screen.findByRole('button', { name: '이 회차 공개' })

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '이 회차 공개' }))

    // 보이는 것이 늘 뿐이라 되돌릴 손해가 없다 — 닫는 방향만 확인을 받는다(§2 회차 5-1항).
    await waitFor(() => {
      expect(seen).toContain('PUT /v1/anime/21/episodes/2107/visibility')
    })
    expect(screen.queryByRole('button', { name: '게시 실행' })).toBeNull()
  })

  it('게시 중인데 회차가 가려져 있으면 두 축이 별개임을 한 줄로 적는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('table', { name: '경계 블록 목록' })

    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))
    await user.click(screen.getByRole('button', { name: '이 회차 가리기' }))

    expect(
      await screen.findByText(
        '블록은 게시 중이지만 12화는 가려져 있습니다 — 게시 축과 공개 축은 별개입니다.',
      ),
    ).toBeInTheDocument()
  })

  it('게시 상태 pill과 공개 chip이 서로 다른 자리에 선다', async () => {
    await renderAppWithSession({ initialPath: SHOWCASE })
    const table = await screen.findByRole('table', { name: '경계 블록 목록' })

    // 상태 pill은 표 안(게시 축), 공개 chip은 표 밖(공개 축)이다 — 합치면 SD-10 대가①이 실현된다.
    expect(within(table).getAllByText('published').length).toBeGreaterThan(0)
    expect(within(table).queryByText('공개 중')).toBeNull()
    expect(screen.getByText('공개 중')).toBeInTheDocument()
  })

  it('작품 숨기기를 누르면 그 행 안에 확인 줄과 사라질 건수 경고가 뜬다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByText('작품 공개')

    await user.click(screen.getByRole('button', { name: '작품 숨기기' }))

    expect(
      within(visibilityPanel()).getByText(
        '사용자 화면에서 이 작품을 내립니다.',
      ),
    ).toBeVisible()
    // 그 수는 **작품 전체** `published` 수다 — 경계의 10이 아니라 43이다(ARCH §4.1).
    expect(
      screen.getByText(
        '게시된 가이드 43건이 즉시 사라집니다. DynamoDB 아이템과 회차 개별 상태는 그대로 보존되며, 다시 열면 복귀합니다.',
      ),
    ).toBeVisible()
  })

  it('숨김을 확정하면 버튼이 작품 다시 공개로 바뀐다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByText('작품 공개')

    await user.click(screen.getByRole('button', { name: '작품 숨기기' }))
    await user.click(
      within(visibilityPanel()).getByRole('button', { name: '작품 숨기기' }),
    )

    expect(
      await screen.findByRole('button', { name: '작품 다시 공개' }),
    ).toBeInTheDocument()
  })

  it('작품 토글은 회차 목록과 게시 축을 무효화하지 않는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByText('작품 공개')

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '작품 숨기기' }))
    await user.click(
      within(visibilityPanel()).getByRole('button', { name: '작품 숨기기' }),
    )
    await screen.findByRole('button', { name: '작품 다시 공개' })

    // 두 축이 서로 전파하지 않아 바뀔 값이 없다(FR-17 · SD-6) — 넣으면 코드가 거짓말을 한다.
    expect(seen).toContain('GET /v1/anime/21/visibility')
    expect(seen).not.toContain('GET /v1/anime/21/episodes')
    expect(seen).not.toContain('GET /v1/anime/21/publish')
  })

  it('회차가 많으면 페이지 컨트롤로 뒤쪽 회차에 닿는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: LONG_RUN })
    await screen.findByRole('button', { name: '1화 가리기' })

    // 200화가 한 화면에 펼쳐지지 않는다 — 한 쪽은 20화다.
    expect(screen.queryByRole('button', { name: '21화 가리기' })).toBeNull()

    await user.click(
      within(
        screen.getByRole('navigation', { name: '회차 공개 상태 페이지' }),
      ).getByRole('button', { name: '2페이지' }),
    )

    expect(
      await screen.findByRole('button', { name: '21화 가리기' }),
    ).toBeInTheDocument()
  })

  it('목록에서 회차 하나를 누르면 그 회차만 뒤집히고 작품 상태는 그대로다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('button', { name: '7화 공개' })

    await user.click(screen.getByRole('button', { name: '7화 공개' }))

    expect(
      await screen.findByRole('button', { name: '7화 가리기' }),
    ).toBeInTheDocument()
    // 한 축의 조작이 다른 축을 바꾸지 않는다(SC-6).
    expect(
      screen.getByRole('button', { name: '작품 숨기기' }),
    ).toBeInTheDocument()
  })

  it('응답이 오기 전에는 목록의 상태 pill이 바뀌지 않는다', async () => {
    const user = userEvent.setup()
    let release: () => void = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    // 이 대역은 서버 상태를 바꾸지 않는다 — 화면이 «응답만 보고» 미리 뒤집는지가 관심사다.
    server.use(
      http.put(
        '*/v1/anime/:animeId/episodes/:episodeId/visibility',
        async () => {
          await held
          return new HttpResponse(null, { status: 200 })
        },
      ),
    )

    await renderAppWithSession({ initialPath: SHOWCASE })
    await user.click(await screen.findByRole('button', { name: '7화 공개' }))

    // 낙관적 갱신을 두지 않는다 — 두 입구가 캐시 3벌을 건드려 손으로 맞출 곳이 셋이 된다.
    expect(screen.getByRole('button', { name: '7화 공개' })).toBeDisabled()
    expect(screen.queryByRole('button', { name: '7화 가리기' })).toBeNull()

    const seen = recordRequests()
    release()

    // 성공 뒤 화면을 바꾸는 것은 재조회 하나다 — 서버가 그대로면 pill도 그대로다.
    await waitFor(() => {
      expect(seen).toContain('GET /v1/anime/21/episodes')
    })
    expect(screen.queryByRole('button', { name: '7화 가리기' })).toBeNull()
  })

  /** SPEC-FDH-371-admin-web 케이스 11 — 통산 회차가 주인이고 보이는 번호는 옆에 붙는다. */
  it('목록의 줄은 통산 회차로 부르고 사용자에게 보이는 번호를 옆에 붙인다', async () => {
    await renderAppWithSession({ initialPath: LONG_RUN })
    const row = await screen.findByRole('button', { name: '1화 가리기' })

    // 이 화면의 회차 축은 통산 하나다(`glossary.md`) — 접근 이름은 통산 회차로만 부른다.
    expect(await within(row).findByText('S1 · 1화')).toBeInTheDocument()
    expect(row).not.toHaveTextContent('시즌')
  })

  /** 케이스 67·70 — 거절은 그 행에 적고, 서버가 아무것도 바꾸지 않았으니 다시 읽지 않는다. */
  it('영어 제목이 빈 작품을 공개하면 그 행에 경고하고 상태와 버튼은 그대로다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TITLE_MISSING })
    await screen.findByText('작품 공개')

    const seen = recordRequests()
    await user.click(screen.getByRole('button', { name: '작품 다시 공개' }))

    expect(
      await within(visibilityPanel()).findByText(
        '영어 작품 제목이 비어 있어 공개할 수 없습니다. 작품 관리 화면에서 제목을 채운 뒤 다시 공개해 주세요.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '작품 다시 공개' }),
    ).toBeInTheDocument()
    expect(seen).toContain('PUT /v1/anime/37/visibility')
    expect(seen).not.toContain('GET /v1/anime/37/visibility')
  })

  /** 케이스 68·69 — 언어 이름은 확장 필드에서 오고, 깨졌으면 언어 없이 적는다. */
  it.each([
    [['ko', 'en'], '한국어·영어 작품 제목이 비어 있어 공개할 수 없습니다.'],
    [undefined, '작품 제목이 비어 있어 공개할 수 없습니다.'],
    [['jp'], '작품 제목이 비어 있어 공개할 수 없습니다.'],
  ])('missingLanguages %j → «%s»', async (missingLanguages, expected) => {
    server.use(
      http.put('*/v1/anime/:animeId/visibility', () =>
        HttpResponse.json(
          {
            type: 'anime-title-missing',
            title: 'anime-title-missing',
            status: 409,
            detail: 'anime 37 cannot be opened: title missing',
            missingLanguages,
          },
          { status: 409 },
        ),
      ),
    )
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TITLE_MISSING })
    await screen.findByText('작품 공개')

    await user.click(screen.getByRole('button', { name: '작품 다시 공개' }))

    const warning = await within(visibilityPanel()).findByText((text) =>
      text.startsWith(expected),
    )
    expect(warning).toHaveTextContent(
      `${expected} 작품 관리 화면에서 제목을 채운 뒤 다시 공개해 주세요.`,
    )
  })

  it('목록 강조는 서버에 저장된 값이 선택돼 보인다', async () => {
    await renderAppWithSession({ initialPath: ALL_PUBLISHED })
    await screen.findByRole('radiogroup', { name: '목록 강조' })

    expect(listBadgeOption('UPDATE')).toBeChecked()
    expect(listBadgeOption('없음')).not.toBeChecked()
    expect(listBadgeOption('NEW')).not.toBeChecked()
  })

  it.each([
    { initialPath: SHOWCASE, click: 'NEW', sent: 'new' },
    { initialPath: ALL_PUBLISHED, click: '없음', sent: null },
  ])(
    '목록 강조 $click 칸을 누르면 확인 없이 listBadge $sent 를 보낸다',
    async ({ initialPath, click, sent }) => {
      const bodies: unknown[] = []
      server.use(
        http.put('*/v1/anime/:animeId/list-badge', async ({ request }) => {
          const body = (await request.json()) as { listBadge: unknown }
          bodies.push(body)
          return HttpResponse.json({ listBadge: body.listBadge })
        }),
      )
      const user = userEvent.setup()
      await renderAppWithSession({ initialPath })
      await screen.findByRole('radiogroup', { name: '목록 강조' })

      await user.click(listBadgeOption(click))

      // 끄기도 키를 빼지 않고 `null`로 싣는다 — 키가 없으면 서버가 거절한다.
      await waitFor(() => {
        expect(bodies).toStrictEqual([{ listBadge: sent }])
      })
    },
  )

  it('목록 강조를 저장하면 다시 읽은 값으로 선택이 바뀐다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('radiogroup', { name: '목록 강조' })
    expect(listBadgeOption('없음')).toBeChecked()

    const seen = recordRequests()
    await user.click(listBadgeOption('NEW'))

    // 잠금이 풀린 뒤의 선택은 저장 중 표시가 아니라 재조회한 서버 값이다.
    await waitFor(() => {
      expect(listBadgeOption('NEW')).not.toHaveAttribute('aria-disabled')
    })
    expect(listBadgeOption('NEW')).toBeChecked()
    expect(seen).toContain('PUT /v1/anime/21/list-badge')
    expect(seen).toContain('GET /v1/anime/21/visibility')
  })

  it('목록 강조를 저장하면 공개 축만 다시 읽는다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('radiogroup', { name: '목록 강조' })

    const seen = recordRequests()
    await user.click(listBadgeOption('UPDATE'))
    await waitFor(() => {
      expect(seen).toContain('GET /v1/anime/21/visibility')
    })

    // 강조는 게시 축·회차 목록에 실리지 않는다 — 바뀔 값이 없는 곳은 읽지 않는다.
    expect(seen).not.toContain('GET /v1/anime/21/publish')
    expect(seen).not.toContain('GET /v1/anime/21/episodes')
  })

  it('목록 강조 저장이 실패하면 문구를 띄우고 서버 값으로 돌아간다', async () => {
    server.use(
      http.put('*/v1/anime/:animeId/list-badge', () =>
        HttpResponse.json(
          {
            type: 'anime-not-found',
            title: 'anime-not-found',
            status: 404,
            detail: 'no such anime',
          },
          { status: 404 },
        ),
      ),
    )
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('radiogroup', { name: '목록 강조' })

    await user.click(listBadgeOption('NEW'))

    expect(
      await within(visibilityPanel()).findByRole('alert'),
    ).toHaveTextContent('작품을 찾을 수 없습니다.')
    expect(listBadgeOption('없음')).toBeChecked()
    expect(listBadgeOption('NEW')).not.toBeChecked()
  })

  it('목록 강조를 저장하는 동안에는 다른 칸을 누를 수 없다', async () => {
    let release: () => void = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    let putCount = 0
    server.use(
      http.put('*/v1/anime/:animeId/list-badge', async () => {
        putCount += 1
        await held
        return HttpResponse.json({ listBadge: 'new' })
      }),
    )
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('radiogroup', { name: '목록 강조' })

    await user.click(listBadgeOption('NEW'))

    expect(
      screen.getByRole('radiogroup', { name: '목록 강조' }),
    ).toHaveAttribute('aria-disabled', 'true')
    expect(listBadgeOption('NEW')).toBeChecked()
    await user.click(listBadgeOption('UPDATE'))
    expect(putCount).toBe(1)

    release()
    await waitFor(() => {
      expect(
        screen.getByRole('radiogroup', { name: '목록 강조' }),
      ).not.toHaveAttribute('aria-disabled')
    })
  })

  it('목록 강조 칸이 빠진 옛 응답이면 없음이 선택돼 보인다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/visibility', () =>
        HttpResponse.json({ status: 'opened', publishedViewCount: 43 }),
      ),
    )
    await renderAppWithSession({ initialPath: SHOWCASE })
    await screen.findByRole('radiogroup', { name: '목록 강조' })

    expect(listBadgeOption('없음')).toBeChecked()
    // 응답이 깨진 것으로 다루지 않는다 — 작품 공개 행도 그대로 선다.
    expect(
      screen.getByRole('button', { name: '작품 숨기기' }),
    ).toBeInTheDocument()
  })
})
