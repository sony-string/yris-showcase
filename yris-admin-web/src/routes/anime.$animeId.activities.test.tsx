import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { formatTimestamp } from '@/lib/format-timestamp'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 활동 기록 — 명령 기록 서브 탭(SPEC-FDH-144-commands §4 케이스 17~27) · 상태 전이 서브 탭
 * (SPEC-FDH-144-transitions §4 케이스 11~16).
 *
 * 기본 목(`mocks/activities-handlers`)이 곧 계약 예시라 대부분의 케이스가 그 위에서 선다 —
 * 작품 21은 명령 47건·전이 312건, 작품 22는 0건이다. 필터·정렬·페이징은 목이 서버 규칙대로 하고,
 * 이 파일이 보는 것은 **화면이 무엇을 요청하고 무엇을 그리는가**다.
 */

const TAB_PATH = '/anime/21/activities'
const COMMANDS_URL = '*/v1/anime/:animeId/activities/commands'
const TRANSITIONS_URL = '*/v1/anime/:animeId/activities/transitions'
const BANNER_TITLE =
  '이 기록은 검수 명령·뷰 상태 전이·공개 회차 변경을 담습니다.'

const commandTable = () => screen.findByRole('table', { name: '명령 목록' })
const transitionTable = () => screen.findByRole('table', { name: '전이 목록' })
const subTabs = () => screen.getByRole('tablist', { name: '활동 기록 서브 탭' })
const rowOf = (name: RegExp) => screen.findByRole('row', { name })

/** 목록 요청의 쿼리스트링을 기록한다 — 응답은 기본 목이 그대로 낸다. */
function captureRequests(url: string = COMMANDS_URL) {
  const seen: URLSearchParams[] = []
  server.use(
    http.get(url, ({ request }) => {
      seen.push(new URL(request.url).searchParams)
      return undefined
    }),
  )
  return { last: () => seen[seen.length - 1], count: () => seen.length }
}

async function openTransitions() {
  await userEvent.click(
    within(subTabs()).getByRole('tab', { name: /상태 전이/ }),
  )
}

function failWith(status: number, type: string) {
  server.use(
    http.get(COMMANDS_URL, () =>
      HttpResponse.json(
        { type, title: type, status, detail: 'diagnostic' },
        { status },
      ),
    ),
  )
}

describe('<AnimeActivitiesPage /> 셸', () => {
  it('진입하면 명령 기록이 선택돼 있고 전이 패널은 없다 — 주소는 /anime/21/activities (케이스 17)', async () => {
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()

    const commandsTab = within(subTabs()).getByRole('tab', {
      name: /명령 기록/,
    })
    expect(commandsTab).toHaveAttribute('aria-selected', 'true')
    expect(commandsTab).toHaveTextContent('47')
    expect(
      within(subTabs()).getByRole('tab', { name: '상태 전이' }),
    ).toHaveAttribute('aria-selected', 'false')
    expect(
      screen.queryByRole('heading', { level: 1, name: '상태 전이' }),
    ).not.toBeInTheDocument()
    expect(router.state.location.pathname).toBe(TAB_PATH)
  })

  it('전환 전엔 전이 요청이 없고, 전환하면 1건 — 표가 갈리고 주소는 그대로, 되돌아온 탭은 처음 상태다 (전이 케이스 11)', async () => {
    const transitions = captureRequests(TRANSITIONS_URL)
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await userEvent.click(screen.getByRole('button', { name: '글로서리' }))
    await screen.findByText(/1–6 \/ 6건/)
    expect(transitions.count()).toBe(0)

    await openTransitions()

    expect(await transitionTable()).toBeInTheDocument()
    await waitFor(() => expect(transitions.count()).toBe(1))
    expect(transitions.last().get('page')).toBe('1')
    expect(transitions.last().get('group')).toBeNull()
    expect(
      screen.queryByRole('table', { name: '명령 목록' }),
    ).not.toBeInTheDocument()
    expect(router.state.location.pathname).toBe(TAB_PATH)

    await userEvent.click(
      within(subTabs()).getByRole('tab', { name: /명령 기록/ }),
    )

    expect(await commandTable()).toBeInTheDocument()
    expect(
      screen.queryByRole('table', { name: '전이 목록' }),
    ).not.toBeInTheDocument()
    // 되돌아온 탭은 처음 상태 — 아까 건 「글로서리」 칩이 풀려 있다.
    expect(screen.getByRole('button', { name: '전체' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
    expect(screen.getByRole('button', { name: '글로서리' })).toHaveAttribute(
      'aria-pressed',
      'false',
    )
    expect(router.state.location.pathname).toBe(TAB_PATH)
  })

  it('칩·이름·기간·페이지 조작은 주소를 바꾸지 않고 요청 쿼리스트링만 바꾼다 (케이스 18)', async () => {
    const requests = captureRequests()
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()

    await userEvent.click(screen.getByRole('button', { name: '2페이지' }))
    await waitFor(() => expect(requests.last().get('page')).toBe('2'))

    await userEvent.click(screen.getByRole('button', { name: '글로서리' }))
    await waitFor(() => expect(requests.last().get('group')).toBe('glossary'))

    await userEvent.type(
      screen.getByRole('searchbox', { name: '어드민' }),
      '민우{Enter}',
    )
    await waitFor(() => expect(requests.last().get('actor')).toBe('민우'))

    await userEvent.selectOptions(
      screen.getByRole('combobox', { name: '기간' }),
      '7d',
    )
    await waitFor(() => expect(requests.last().get('from')).not.toBeNull())
    expect(requests.last().get('to')).not.toBeNull()

    expect(router.state.location.pathname).toBe(TAB_PATH)
    expect(router.state.location.search).toEqual({})
  })
})

describe('<AnimeActivitiesPage /> 명령 표', () => {
  it('표기 교정 소화 대기 한 행에 시각·적재자·유형·라벨·전후 값·사유·상태가 선다 (케이스 19)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = await rowOf(/Marines/)
    expect(row).toHaveTextContent(formatTimestamp('2026-08-06T02:20:00Z'))
    expect(row).toHaveTextContent('김민우')
    expect(row).toHaveTextContent('표기 교정')
    expect(row).toHaveTextContent('glossary_correct')
    expect(row).toHaveTextContent('표기 교정 · Marines')
    expect(row).toHaveTextContent('해병대 → 해군')
    expect(row).toHaveTextContent('표기 통일 — 자막 표기와 위키 표기가 갈림')
    expect(row).toHaveTextContent('소화 대기')
    expect(row).toHaveTextContent('다음 증분 잡이 소화')
  })

  it('취소된 곡 링크 수기 입력은 취소자·취소 시각·취소 사유·후 값 URL을 보인다 (케이스 20)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = await rowOf(/21:op:1/)
    expect(row).toHaveTextContent('김영표')
    expect(row).toHaveTextContent('취소됨')
    expect(row).toHaveTextContent('소화 전 회수')
    expect(row).toHaveTextContent(
      `취소 · 김민우 · ${formatTimestamp('2026-08-05T14:40:00Z')} · 실수 적재 — URL 재확인 필요`,
    )
    expect(row).toHaveTextContent(
      '— → https://www.youtube.com/watch?v=4Vk0LItAhwI',
    )
  })

  it('고칠 값이 없는 재생성은 전후 값 줄이 없고 수리 지침이 선다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = await rowOf(/증거\/추론 보드/)
    expect(row).toHaveTextContent('블록 재생성')
    expect(row).not.toHaveTextContent('→')
    expect(row).toHaveTextContent(
      '지침 · 추론 근거 2번 문단이 자막과 어긋남 — 12:40 구간을 다시 볼 것',
    )
  })

  it('두 행의 「원시 값」을 함께 펼치면 둘 다 아래에 JSON 그대로 선다 (케이스 22)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      within(await rowOf(/Marines/)).getByRole('button', { name: /원시 값/ }),
    )
    await userEvent.click(
      within(await rowOf(/21:op:1/)).getByRole('button', { name: /원시 값/ }),
    )

    const marines = screen.getByRole('group', {
      name: '표기 교정 · Marines 원시 값',
    })
    expect(marines).toHaveTextContent('"entity_id": "21:term:marines"')
    expect(marines).toHaveTextContent('"display_ko": "해병대"')
    expect(marines).toHaveTextContent('"display_ko": "해군"')
    expect(marines).toHaveTextContent('instruction')

    const songLink = screen.getByRole('group', {
      name: '곡 링크 · YouTube · 21:op:1 원시 값',
    })
    expect(songLink).toHaveTextContent('"song_key": "21:op:1"')
    expect(songLink).toHaveTextContent(
      '"url": "https://www.youtube.com/watch?v=4Vk0LItAhwI"',
    )
  })

  it('모르는 유형·상태와 초과 필드가 와도 행이 살고 원값이 선다 (케이스 23)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const row = await rowOf(/future_command/)
    expect(within(row).getAllByText('future_command').length).toBeGreaterThan(0)
    expect(within(row).getByText('archived')).toBeInTheDocument()
    expect(within(await commandTable()).getAllByRole('row').length - 1).toBe(20)
  })

  it('3페이지에서 칩을 고르면 1페이지로 돌아간다 (케이스 24)', async () => {
    const requests = captureRequests()
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()

    await userEvent.click(screen.getByRole('button', { name: '3페이지' }))
    await waitFor(() => expect(requests.last().get('page')).toBe('3'))
    expect(await screen.findByText(/41–47 \/ 47건/)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: '글로서리' }))

    await waitFor(() => expect(requests.last().get('group')).toBe('glossary'))
    expect(requests.last().get('page')).toBe('1')
    expect(await screen.findByText(/1–6 \/ 6건/)).toBeInTheDocument()
  })

  it('다음 페이지 응답을 기다리는 동안 이전 20행이 흐린 채 남는다 (케이스 24)', async () => {
    let release!: () => void
    const gate = new Promise<void>((resolve) => {
      release = resolve
    })
    server.use(
      http.get(COMMANDS_URL, async ({ request }) => {
        if (new URL(request.url).searchParams.get('page') === '2') await gate
        return undefined
      }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const table = await commandTable()
    const busyRegion = table.closest('[aria-busy]')

    await userEvent.click(screen.getByRole('button', { name: '다음 페이지' }))

    await waitFor(() => expect(busyRegion).toHaveAttribute('aria-busy', 'true'))
    expect(screen.getByRole('row', { name: /Marines/ })).toBeInTheDocument()

    release()

    await waitFor(() =>
      expect(screen.queryByRole('row', { name: /Marines/ })).toBeNull(),
    )
    expect(busyRegion).toHaveAttribute('aria-busy', 'false')
    expect(screen.getByText(/21–40 \/ 47건/)).toBeInTheDocument()
  })

  it('행·머리에서 눌리는 것은 원시 값·페이지 이동·칩·서브 탭뿐이다 (케이스 26)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()

    const section = screen.getByRole('region', { name: '활동 기록' })
    const names = within(section)
      .getAllByRole('button')
      .map((button) => button.getAttribute('aria-label') ?? button.textContent)
    const chips = [
      '전체',
      '블록 뷰 피드백',
      '노출 제어',
      '글로서리',
      '자막',
      '삽입곡 링크',
      '소스 매핑',
      '보강 후보',
      '등장인물',
    ]
    for (const name of names) {
      expect(
        chips.includes(name ?? '') ||
          /원시 값$/.test(name ?? '') ||
          /페이지$/.test(name ?? ''),
        `허용되지 않은 버튼: ${name}`,
      ).toBe(true)
    }
    expect(names.filter((name) => /원시 값$/.test(name ?? ''))).toHaveLength(20)
    expect(within(section).getAllByRole('tab')).toHaveLength(3)
  })

  it('「등장인물」 칩은 group=character로 묻고 정체 결정 8종(나누기 둘 포함)을 한국어 이름으로 그린다 (identity-ui 케이스 28 · split §3.4)', async () => {
    const types = [
      ['entity_merge', '인물 묶기', '인물 · satella'],
      ['entity_unmerge', '인물 묶음 풀기', '인물 · satella'],
      ['cast_designate', '출연 목록 지정', '인물 · emilia'],
      ['cast_designate_clear', '출연 목록 지정 해제', '인물 · emilia'],
      ['portrait_reveal', '초상 공개 회차', '초상 · AniList 88572'],
      ['portrait_reveal_clear', '초상 공개 회차 해제', '초상 · AniList 88573'],
      ['entity_split', '회차 기준 나누기', '인물 · satella'],
      ['entity_split_clear', '나누기 해제', '인물 · satella'],
    ] as const
    const groups: (string | null)[] = []
    server.use(
      http.get(COMMANDS_URL, ({ request }) => {
        const group = new URL(request.url).searchParams.get('group')
        groups.push(group)
        if (group !== 'character') return undefined
        return HttpResponse.json({
          page: {
            items: types.map(([commandType, , targetLabel], index) => ({
              commandId: `00000000-0000-4000-8000-00000000030${index}`,
              animeId: 21,
              commandType,
              targetKey: { entity_id: '21:character:emilia' },
              correction: null,
              prior: null,
              instruction: null,
              reason: '정체 검수',
              actorName: '손의현',
              createdAt: '2026-10-27T01:00:00Z',
              fulfilled: false,
              fulfilledAt: null,
              canceledAt: null,
              canceledBy: null,
              cancelReason: null,
              activityState: 'open',
              targetLabel,
            })),
            page: 1,
            size: 20,
            totalCount: types.length,
          },
          summary: { totalCount: 53, openCount: 12, canceledCount: 3 },
        })
      }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()

    await userEvent.click(screen.getByRole('button', { name: '등장인물' }))

    await waitFor(() => expect(groups[groups.length - 1]).toBe('character'))
    // 유형 칸은 한국어 이름 위에 슬러그 원값을 한 줄 더 세운다.
    await waitFor(() => {
      expect(
        within(screen.getByRole('table', { name: '명령 목록' }))
          .getAllByRole('row')
          .slice(1)
          .map((row) => within(row).getAllByRole('cell')[2].textContent),
      ).toStrictEqual(
        types.map(([commandType, name]) => `${name}${commandType}`),
      )
    })
  })
})

describe('<AnimeActivitiesPage /> 빈 상태·오류', () => {
  it('명령 0건은 「기록 없음」, 필터 결과 0건은 「조건에 맞는 명령이 없습니다」 — 셋 다 배너가 선다 (케이스 25)', async () => {
    const { unmount } = await renderAppWithSession({
      initialPath: '/anime/22/activities',
    })
    expect(await screen.findByText('기록 없음')).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
    unmount()

    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()

    await userEvent.type(
      screen.getByRole('searchbox', { name: '어드민' }),
      '아무도아님{Enter}',
    )
    expect(
      await screen.findByText('조건에 맞는 명령이 없습니다'),
    ).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
  })

  it('503은 「잠시 후 다시 시도해 주세요」와 재시도 버튼 — 재시도가 성공하면 표가 선다 (케이스 27)', async () => {
    server.use(
      http.get(
        COMMANDS_URL,
        () =>
          HttpResponse.json(
            {
              type: 'upstream-unavailable',
              title: 'upstream-unavailable',
              status: 503,
              detail: 'diagnostic',
            },
            { status: 503 },
          ),
        { once: true },
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByText('잠시 후 다시 시도해 주세요'),
    ).toBeInTheDocument()
    expect(subTabs()).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()

    await userEvent.click(
      screen.getByRole('button', { name: '명령 기록 다시 시도' }),
    )

    expect(await commandTable()).toBeInTheDocument()
  })

  it('404는 「작품을 찾을 수 없습니다」, 400은 「조회 조건이 잘못되었습니다」 — 재시도 버튼 없이 (케이스 27)', async () => {
    failWith(404, 'not-found')
    const { unmount } = await renderAppWithSession({ initialPath: TAB_PATH })
    expect(
      await screen.findByText('작품을 찾을 수 없습니다'),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '명령 기록 다시 시도' }),
    ).toBeNull()
    expect(subTabs()).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
    unmount()

    failWith(400, 'invalid-request')
    await renderAppWithSession({ initialPath: TAB_PATH })
    expect(
      await screen.findByText('조회 조건이 잘못되었습니다'),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '명령 기록 다시 시도' }),
    ).toBeNull()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
  })
})

describe('<AnimeActivitiesPage /> 상태 전이 표', () => {
  it('롤백 전이 한 행에 번호·시각·원인·대상 뷰·상태 전이·사유·주체가 선다 (전이 케이스 12)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await openTransitions()

    const row = await rowOf(/#370/)
    expect(row).toHaveTextContent('#370')
    expect(row).toHaveTextContent(formatTimestamp('2026-09-02T01:00:00Z'))
    expect(row).toHaveTextContent('게시 롤백')
    expect(row).toHaveTextContent('rollback')
    expect(row).toHaveTextContent('3화 · ko · 증거/추론 보드 · 판 3')
    expect(row).toHaveTextContent('published → published')
    expect(row).toHaveTextContent('오게시 — 12:40 자막 싱크 어긋남')
    expect(row).toHaveTextContent('사람 · 김영표')
  })

  it('파이프라인 전이는 「자동 · pipeline」, 첫 상태는 「(첫 상태)」다 (전이 케이스 13)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await openTransitions()

    const rematerialize = await rowOf(/#366/)
    expect(rematerialize).toHaveTextContent('재물질화')
    expect(rematerialize).toHaveTextContent('자동 · pipeline')
    expect(rematerialize).toHaveTextContent('(첫 상태) → draft')
    expect(await rowOf(/#370/)).toHaveTextContent('사람 · 김영표')
  })

  it('모르는 원인·블록과 초과 필드가 와도 행이 살고 원값이 선다 (전이 케이스 14)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await openTransitions()

    const row = await rowOf(/#365/)
    expect(within(row).getAllByText('future_cause').length).toBeGreaterThan(0)
    expect(row).toHaveTextContent('2화 · en · holo-board · 판 1')
    expect(within(await transitionTable()).getAllByRole('row').length - 1).toBe(
      20,
    )
  })

  it('전이가 조회되면 서브 탭에 「상태 전이 312」가 선다 (전이 케이스 15)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    const tab = within(subTabs()).getByRole('tab', { name: /상태 전이/ })
    expect(tab).not.toHaveTextContent('312')

    await openTransitions()
    await transitionTable()

    expect(tab).toHaveTextContent('312')
    expect(
      screen.getByText(/1–20 \/ 312건 · 전이 번호 내림차순/),
    ).toBeInTheDocument()
  })

  it('갈래·이름 필터는 전이 요청의 쿼리스트링으로 나간다 — 이름은 사람만 대상이다', async () => {
    const transitions = captureRequests(TRANSITIONS_URL)
    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await openTransitions()
    await transitionTable()

    await userEvent.click(screen.getByRole('button', { name: '롤백만' }))
    await waitFor(() =>
      expect(transitions.last().get('group')).toBe('rollback'),
    )
    expect(await screen.findByText(/1–1 \/ 1건/)).toBeInTheDocument()

    const actorInput = screen.getByRole('searchbox', { name: '어드민' })
    expect(actorInput).toHaveAttribute(
      'placeholder',
      '파이프라인 전이는 칩으로',
    )
    await userEvent.click(screen.getByRole('button', { name: '전체' }))
    await userEvent.type(actorInput, 'pipeline{Enter}')
    await waitFor(() =>
      expect(transitions.last().get('actor')).toBe('pipeline'),
    )
    expect(
      await screen.findByText('조건에 맞는 전이가 없습니다'),
    ).toBeInTheDocument()
  })

  it('전이 0건은 「기록 없음」, 필터 결과 0건은 「조건에 맞는 전이가 없습니다」 — 명령을 잇는 링크는 없고 배너는 항상 (전이 케이스 16)', async () => {
    const { unmount } = await renderAppWithSession({
      initialPath: '/anime/22/activities',
    })
    await screen.findByText('기록 없음')
    await openTransitions()
    expect(await screen.findByText('기록 없음')).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
    unmount()

    await renderAppWithSession({ initialPath: TAB_PATH })
    await commandTable()
    await openTransitions()
    const table = await transitionTable()
    expect(within(table).queryAllByRole('link')).toHaveLength(0)
    expect(within(table).queryAllByRole('button')).toHaveLength(0)
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()

    await userEvent.type(
      screen.getByRole('searchbox', { name: '어드민' }),
      '아무도아님{Enter}',
    )
    expect(
      await screen.findByText('조건에 맞는 전이가 없습니다'),
    ).toBeInTheDocument()
    expect(screen.getByText(BANNER_TITLE)).toBeInTheDocument()
  })
})
