import { beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetRevealMocks } from '@/mocks/reveal-handlers'
import { WORKSPACE_TABS } from '@/lib/workspace-tabs'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 공개 회차 탭 — 탭·목록·줄 칸·종류 전환·검색·주소 복원·직접 고침·다시 확인·영역 격리
 * (SPEC 케이스 1~7·29·30 일부). 수정 칸의 편집·저장은 형제 파일이 진다.
 */

const TAB_PATH = '/anime/12/reveals'

function summary(
  groupKey: string,
  overrides: Partial<RevealGroupSummary> = {},
): RevealGroupSummary {
  return {
    groupRef: btoa(groupKey).replace(/=+$/, ''),
    groupKey,
    kind: 'person',
    nameKo: null,
    nameEn: null,
    surfaceCount: 1,
    maskedCount: 0,
    firstAppearance: 1,
    revealStart: 1,
    revealUniform: true,
    laterThanFirst: false,
    pinned: false,
    lastHumanActor: null,
    lastHumanAt: null,
    recheck: false,
    recheckNote: null,
    maskPending: false,
    ...overrides,
  }
}

function listResponse(items: RevealGroupSummary[]) {
  return http.get('*/v1/anime/:animeId/name-reveals', () =>
    HttpResponse.json({
      page: { items, page: 1, size: 20, totalCount: items.length },
      kindCounts: { person: items.length, abilityBattle: 0 },
    }),
  )
}

const table = () => screen.findByRole('table', { name: '공개 회차 목록' })
const rowOf = (name: RegExp) => screen.getByRole('row', { name })

describe('<AnimeRevealsPage /> 탭과 목록', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('글로서리 다음 탭 「공개 회차」 하나만 활성이고 머리에 가림 설명을 보인다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const labels = WORKSPACE_TABS.map((tab) => tab.label)
    const tabBar = screen.getByRole('navigation', {
      name: '작품 워크스페이스 탭',
    })
    expect(labels.indexOf('공개 회차')).toBe(labels.indexOf('글로서리') + 1)
    expect(labels).toHaveLength(14)
    expect(
      within(tabBar).getByRole('link', { name: '공개 회차' }),
    ).toHaveAttribute('aria-current', 'page')
    for (const label of labels.filter((other) => other !== '공개 회차')) {
      expect(
        within(tabBar).getByRole('link', { name: label }),
      ).not.toHaveAttribute('aria-current')
    }
    expect(
      await screen.findByText(
        '이 회차 전까지 가이드·챗봇에서 이름을 가립니다.',
      ),
    ).toBeInTheDocument()
  })

  it('서버가 준 순서 그대로 20개를 그리고 건수 줄과 쪽 번호를 둔다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })

    const rows = within(await table())
      .getAllByRole('row')
      .slice(1)
    expect(rows).toHaveLength(20)
    expect(
      rows
        .slice(0, 3)
        .map((row) => within(row).getAllByRole('cell')[0].textContent),
    ).toStrictEqual([
      '롤로노아 조로Roronoa Zoro · 표기 4개',
      '코비Koby · 표기 2개',
      '나미Nami · 표기 2개',
    ])
    expect(
      screen.getByText(
        '1–20 / 26 · 가림 많은 순 → 첫 등장보다 늦음 → 나머지 · 같은 순위는 가나다순',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '직접 고친 값은 다음 잡이 덮지 않습니다 · 「↺ 자동값으로」로 되돌립니다',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '1페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )

    await user.click(screen.getByRole('button', { name: '2페이지' }))

    expect(await screen.findByText(/^21–26 \/ 26 · /)).toBeInTheDocument()
    expect({ ...router.state.location.search }).toStrictEqual({
      kind: 'person',
      q: '',
      page: 2,
    })
    expect(router.history.canGoBack()).toBe(true)
  })

  it('줄마다 가림·반영 대기·첫 등장 없음·끝까지 가림·표기마다 다름·능력 칩을 그린다', async () => {
    server.use(
      listResponse([
        summary('character:zoro', {
          nameKo: '롤로노아 조로',
          nameEn: 'Roronoa Zoro',
          surfaceCount: 4,
          maskedCount: 12,
          maskPending: true,
          revealStart: 3,
          revealUniform: false,
        }),
        summary('character:koby', {
          nameKo: null,
          nameEn: 'Koby',
          firstAppearance: null,
          revealStart: null,
        }),
        summary('ability:haki', {
          kind: 'ability',
          nameKo: '패기',
          nameEn: 'Haki',
          surfaceCount: 2,
          maskedCount: 3,
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const zoro = rowOf(/롤로노아 조로/)
    expect(
      within(zoro).getByText('Roronoa Zoro · 표기 4개'),
    ).toBeInTheDocument()
    expect(within(zoro).getByText('12곳 · 반영 대기')).toBeInTheDocument()
    expect(within(zoro).getByText('3화')).toBeInTheDocument()
    expect(within(zoro).getByText('표기마다 다름')).toBeInTheDocument()

    const koby = rowOf(/Koby/)
    expect(within(koby).getByText('표기 1개')).toBeInTheDocument()
    expect(within(koby).getAllByText('—')).toHaveLength(2)
    expect(within(koby).getByText('끝까지 가림(미정)')).toBeInTheDocument()
    expect(within(koby).queryByText('표기마다 다름')).not.toBeInTheDocument()

    const haki = rowOf(/패기/)
    expect(within(haki).getByText('능력')).toBeInTheDocument()
    expect(within(haki).getByText('3곳')).toBeInTheDocument()
  })

  it('종류를 능력·전투로 바꾸면 주소를 1쪽으로 교체하고 두 칩 수를 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?page=2`,
    })
    await screen.findByText(/^21–26 \/ 26 · /)
    const historyLength = router.history.length

    const kinds = screen.getByRole('group', { name: '종류' })
    expect(
      within(kinds).getByRole('button', { name: '인물 26' }),
    ).toHaveAttribute('aria-pressed', 'true')

    await user.click(within(kinds).getByRole('button', { name: '능력·전투 3' }))

    await waitFor(() => {
      expect({ ...router.state.location.search }).toStrictEqual({
        kind: 'ability-battle',
        q: '',
        page: 1,
      })
    })
    expect(router.history.length).toBe(historyLength)
    expect(
      within(kinds).getByRole('button', { name: '능력·전투 3' }),
    ).toHaveAttribute('aria-pressed', 'true')
    expect(
      await screen.findByRole('row', { name: /삼도류/ }),
    ).toBeInTheDocument()
  })

  it('한글 조합이 끝난 뒤에만 검색어를 주소에 올리고 1쪽으로 돌아간다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?page=2`,
    })
    await screen.findByText(/^21–26 \/ 26 · /)
    const input = screen.getByRole('searchbox', { name: '이름 검색' })

    fireEvent.compositionStart(input)
    fireEvent.change(input, { target: { value: 'ㅈ' } })
    fireEvent.change(input, { target: { value: '조로' } })

    expect(input).toHaveValue('조로')
    expect(router.state.location.search).toHaveProperty('q', '')

    fireEvent.compositionEnd(input, { target: { value: '조로' } })

    await waitFor(() => {
      expect({ ...router.state.location.search }).toStrictEqual({
        kind: 'person',
        q: '조로',
        page: 1,
      })
    })
    expect(await screen.findByText(/^1–1 \/ 1 · /)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '인물 1' })).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '능력·전투 1' }),
    ).toBeInTheDocument()
  })

  it('틀린 주소 값은 기본값으로 접는다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?kind=x&page=0`,
    })

    await table()
    expect({ ...router.state.location.search }).toStrictEqual({
      kind: 'person',
      q: '',
      page: 1,
    })
  })

  it('전체 쪽 수를 넘는 쪽이면 마지막 쪽으로 주소를 교체한다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?page=9`,
    })

    await waitFor(() => {
      expect(router.state.location.search).toHaveProperty('page', 2)
    })
    expect(await screen.findByText(/^21–26 \/ 26 · /)).toBeInTheDocument()
  })

  it('검색어 없이 비면 「가리는 이름이 없습니다」, 검색어로 비면 「조건에 맞는 이름이 없습니다」다', async () => {
    const { unmount } = await renderAppWithSession({
      initialPath: '/anime/77/reveals',
    })
    expect(await screen.findByText('가리는 이름이 없습니다')).toHaveAttribute(
      'role',
      'status',
    )
    unmount()

    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=없는이름` })
    expect(
      await screen.findByText('조건에 맞는 이름이 없습니다'),
    ).toBeInTheDocument()
  })
})

describe('<AnimeRevealsPage /> 직접 고침·다시 확인', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('고정 묶음에 「직접 고침 · 행위자 · 시각」과 「↺ 자동값으로」를 보인다', async () => {
    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=우솝` })

    const usopp = await screen.findByRole('row', { name: /우솝/ })
    expect(
      within(usopp).getByText(
        `직접 고침 · admin-example4 · ${formatShortTimestamp('2026-10-26T05:12:00Z')}`,
      ),
    ).toBeInTheDocument()
    expect(
      within(usopp).getByRole('button', { name: '우솝 자동값으로 되돌리기' }),
    ).toHaveTextContent('↺ 자동값으로')
  })

  it.each([
    ['타시기', '새 표기 Tashigi-chan 추가로 직접 고친 1화가 풀림 — 다시 확인'],
    [
      '스모커',
      '새 표기 White Hunter · 흰 사냥꾼 추가로 직접 고친 끝까지 가림(미정)이 풀림 — 다시 확인',
    ],
  ])(
    '새 표기가 붙어 풀린 묶음 %s에 풀린 값을 넣은 다시 확인 안내를 보인다',
    async (name, text) => {
      await renderAppWithSession({ initialPath: `${TAB_PATH}?q=${name}` })

      const row = await screen.findByRole('row', { name: new RegExp(name) })
      expect(within(row).getByText(text)).toBeInTheDocument()
    },
  )
})

describe('<AnimeRevealsPage /> 영역 격리', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('목록만 실패하면 그 자리에 오류와 다시 시도를 두고 탭바와 머리는 선다', async () => {
    const user = userEvent.setup()
    let failing = true
    server.use(
      http.get('*/v1/anime/:animeId/name-reveals', () =>
        failing
          ? HttpResponse.json(
              { type: 'upstream-unavailable', status: 503 },
              { status: 503 },
            )
          : undefined,
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('불러오지 못했습니다')
    expect(
      screen.getByRole('searchbox', { name: '이름 검색' }),
    ).toBeInTheDocument()

    failing = false
    await user.click(
      within(alert).getByRole('button', { name: '공개 회차 목록 다시 시도' }),
    )
    expect(await table()).toBeInTheDocument()
  })

  it('상세만 실패하면 그 줄 수정 칸에만 오류와 다시 시도를 두고 목록은 그대로다', async () => {
    const user = userEvent.setup()
    let failing = true
    server.use(
      http.get('*/v1/anime/:animeId/name-reveals/:groupRef', () =>
        failing
          ? HttpResponse.json(
              { type: 'contract-unavailable', status: 502 },
              { status: 502 },
            )
          : undefined,
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()
    await user.click(screen.getByRole('button', { name: '나미 수정' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('불러오지 못했습니다')
    expect(screen.getAllByRole('row').length).toBeGreaterThan(20)
    expect(screen.getByRole('button', { name: '코비 수정' })).toBeEnabled()

    failing = false
    await user.click(
      within(alert).getByRole('button', { name: '나미 수정 칸 다시 시도' }),
    )
    expect(
      await screen.findByRole('group', { name: '나미 수정 칸' }),
    ).toBeInTheDocument()
  })
})
