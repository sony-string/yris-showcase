import { beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  resetCowatchTitleMocks,
  setCowatchHistoryMock,
} from '@/mocks/cowatch-title-handlers'
import { createMockSession, setMockSession } from '@/mocks/session-state'
import { renderAppWithSession } from '@/test/test-utils'
import {
  recordCowatchRequests,
  renderTitle,
} from './-cowatch-titles/test-support'

/** 변경 이력 (SPEC-FDH-230-web §4 케이스 111~117·154). */

const recorder = recordCowatchRequests()

beforeEach(() => {
  recorder.clear()
  resetCowatchTitleMocks()
})

function historyTable() {
  return screen.getByRole('table', { name: '같이보기 변경 이력' })
}

function rows() {
  return within(historyTable()).getAllByRole('row').slice(1)
}

async function renderHistory(path = '/cowatch/titles/history') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('table', { name: '같이보기 변경 이력' })
  return { ...rendered, user: userEvent.setup() }
}

function lastHistoryQuery() {
  return recorder.to('/history').at(-1)?.url.searchParams ?? null
}

describe('이력 표', () => {
  it('케이스 111 — 시각·수행자·작품·한 일·내용을 서버 순서대로 그리고 한 일은 한국어다', async () => {
    await renderHistory()

    expect(lastHistoryQuery()?.get('size')).toBe('20')
    expect(
      within(historyTable())
        .getAllByRole('columnheader')
        .map((cell) => cell.textContent),
    ).toStrictEqual(['시각', '수행자', '작품', '한 일', '내용'])
    const first = within(rows()[0]).getAllByRole('cell')
    expect(first[0].textContent).toMatch(/^\d{2}-\d{2} \d{2}:\d{2}$/)
    expect(first[1]).toHaveTextContent('admin-example')
    expect(first[2]).toHaveTextContent('약사의 혼잣말')
    expect(first[3]).toHaveTextContent('작품 추가')
    expect(first[4]).toHaveTextContent(/tmdbId: 220542 · episodeCount: 48/)
    expect(within(first[4]).getByText('펼치기')).toBeInTheDocument()
  })

  it('케이스 114 — 실패 줄은 실패 칩과 단계·사유다', async () => {
    await renderHistory()

    const failed = rows().find((row) =>
      within(row).queryByText('리틀 위치 아카데미아'),
    ) as HTMLElement
    expect(within(failed).getByText('실패')).toBeInTheDocument()
    expect(
      within(failed).getByText(
        '넷플릭스 · 넷플릭스 페이지 구조가 바뀌었거나 조회 번호가 만료됐다',
      ),
    ).toBeInTheDocument()
  })

  it('케이스 115 — 모르는 한 일은 원문이고 첫 저장 실패 줄은 링크 없는 표지다', async () => {
    setCowatchHistoryMock([
      {
        id: 1,
        createdAt: '2026-09-29T03:00:00Z',
        actorName: 'admin-example',
        action: 'cowatch_title.something_new',
        cowatchTitleId: 12,
        targetLabel: '장송의 프리렌',
        detail: null,
      },
      {
        id: 2,
        createdAt: '2026-09-28T03:00:00Z',
        actorName: 'admin-example',
        action: 'cowatch_title.create',
        cowatchTitleId: null,
        targetLabel: 'TMDB 229110',
        detail: {
          outcome: 'FAILED',
          stage: 'TMDB',
          code: 'tmdb-unavailable',
          tmdbId: 229110,
        },
      },
    ])
    await renderHistory()

    expect(
      within(rows()[0]).getByText('cowatch_title.something_new'),
    ).toBeInTheDocument()
    expect(within(rows()[1]).getByText('TMDB 229110')).toBeInTheDocument()
    expect(
      within(rows()[1]).queryByRole('link', { name: 'TMDB 229110' }),
    ).not.toBeInTheDocument()
    expect(
      within(rows()[0]).getByRole('link', { name: '장송의 프리렌' }),
    ).toHaveAttribute('href', '/cowatch/titles/12?step=1')
  })

  it('케이스 117 — 0건이면 이력이 없다고 한다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/history', () =>
        HttpResponse.json({ items: [], page: 1, size: 20, totalCount: 0 }),
      ),
    )
    await renderAppWithSession({ initialPath: '/cowatch/titles/history' })

    expect(await screen.findByText('이력이 없다')).toBeInTheDocument()
  })

  it('케이스 117 — 500이면 다시 시도를 준다', async () => {
    server.use(
      http.get(
        '*/v1/cowatch-titles/history',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await renderAppWithSession({ initialPath: '/cowatch/titles/history' })

    expect(
      await screen.findByRole('button', {
        name: '같이보기 변경 이력 다시 시도',
      }),
    ).toBeInTheDocument()
  })

  it('시안 230.5 — 조건 줄에 건수와 「목록으로」, 표 바닥에 안내를 둔다', async () => {
    await renderHistory()

    expect(screen.getByText('5건')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '목록으로' })).toHaveAttribute(
      'href',
      '/cowatch/titles?page=1',
    )
    expect(
      screen.getByText(/^작품을 지워도 이력은 남는다 · 동시 수정은/),
    ).toBeInTheDocument()
  })
})

describe('거르기', () => {
  it('케이스 112 — 작품 화면의 「이 작품 변경 이력」은 titleId로 걸러 머리에 작품 이름을 보이고 「작품 전체」로 푼다', async () => {
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/12?step=1',
      '장송의 프리렌',
    )

    await user.click(screen.getByRole('link', { name: '이 작품 변경 이력' }))

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '변경 이력 · 장송의 프리렌',
      }),
    ).toBeInTheDocument()
    expect(lastHistoryQuery()?.get('titleId')).toBe('12')
    expect(router.state.location.search).toMatchObject({ titleId: 12 })

    // 시안 230.5 — 작품 칸은 드롭다운이다. 열어서 「작품 전체」를 고르면 푼다.
    await user.click(
      screen.getByRole('button', { name: '작품 거르기: 장송의 프리렌' }),
    )
    await user.click(screen.getByRole('button', { name: '작품 전체' }))
    await waitFor(() =>
      expect(router.state.location.search.titleId).toBeUndefined(),
    )
    expect(
      await screen.findByRole('heading', { level: 1, name: '변경 이력' }),
    ).toBeInTheDocument()
  })

  it('케이스 112 — 이력이 0건인 작품은 머리에 번호를 적는다', async () => {
    await renderAppWithSession({
      initialPath: '/cowatch/titles/history?titleId=13',
    })

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: '변경 이력 · 작품 #13',
      }),
    ).toBeInTheDocument()
  })

  it('케이스 113 — 한 일을 고르면 그 한 일로 1쪽을 받는다', async () => {
    const { user } = await renderHistory()

    await user.selectOptions(
      screen.getByLabelText('한 일'),
      '넷플릭스 다시 수집',
    )

    await waitFor(() =>
      expect(lastHistoryQuery()?.get('action')).toBe(
        'cowatch_title.netflix_refresh',
      ),
    )
    expect(lastHistoryQuery()?.get('page')).toBe('1')
    await waitFor(() => expect(rows()).toHaveLength(2))
  })

  it('작품 고르기는 목록 API로 찾아 고른 작품으로 거른다', async () => {
    const { user, router } = await renderHistory()

    await user.click(
      screen.getByRole('button', { name: '작품 거르기: 작품 전체' }),
    )
    await user.type(screen.getByLabelText('작품 고르기'), '프리렌')
    await user.click(
      await screen.findByRole('button', { name: '장송의 프리렌' }),
    )

    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({
        titleId: 12,
        page: 1,
      }),
    )
  })
})

describe('작품 드롭다운', () => {
  it('Esc로 닫으면 검색어를 비우고 초점을 칸으로 돌린다', async () => {
    const { user } = await renderHistory()
    const trigger = screen.getByRole('button', {
      name: '작품 거르기: 작품 전체',
    })

    await user.click(trigger)
    expect(trigger).toHaveAttribute('aria-expanded', 'true')
    await user.type(screen.getByLabelText('작품 고르기'), '프리렌')
    await user.keyboard('{Escape}')

    expect(trigger).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByLabelText('작품 고르기')).not.toBeInTheDocument()
    expect(trigger).toHaveFocus()
  })
})

describe('나중 저장 우선', () => {
  it('케이스 116 — 어드민 A가 1,700, B가 1,650으로 고치면 이력 두 줄이 남고 작품은 1,650이다', async () => {
    const user = userEvent.setup()
    const { router } = await renderTitle(
      '/cowatch/titles/12?step=1',
      '장송의 프리렌',
    )
    const input = () => screen.getByLabelText('1화 저장값(초)')
    const save = () => screen.getByRole('button', { name: '1화 러닝타임 저장' })

    await user.clear(input())
    await user.type(input(), '1700')
    await user.click(save())
    await waitFor(() => expect(input()).toHaveValue('1700'))
    await screen.findByText('수동')

    // B가 같은 칸을 고친다 — 서버는 세션 계정을 수행자로 적는다.
    setMockSession(createMockSession('admin-b'))
    await user.clear(input())
    await user.type(input(), '1650')
    await user.click(save())
    await waitFor(() => expect(input()).toHaveValue('1650'))

    await act(() =>
      router.navigate({
        to: '/cowatch/titles/history',
        search: {
          titleId: 12,
          action: 'cowatch_title.runtime_update',
          page: 1,
        },
      }),
    )
    await waitFor(() => expect(rows()).toHaveLength(3))
    expect(within(rows()[0]).getByText('admin-b')).toBeInTheDocument()
    expect(within(rows()[1]).getByText('admin-example')).toBeInTheDocument()
  })
})

describe('시즌·화 번호 한 일 (SD-35~SD-37)', () => {
  const NEW_ACTIONS: [string, string][] = [
    ['cowatch_title.episode_group_update', '시즌 나누기'],
    ['cowatch_title.episode_number_update', '회차 번호 고치기'],
    ['cowatch_title.episode_add', '회차 직접 추가'],
    ['cowatch_title.episode_delete', '직접 추가한 회차 지우기'],
  ]

  it('케이스 154 — 새 한 일 넷은 한국어로 그리고 거르기 목록에서 골라 그 값으로 받는다', async () => {
    setCowatchHistoryMock(
      NEW_ACTIONS.map(([action], index) => ({
        id: 10 + index,
        createdAt: `2026-10-12T0${index}:00:00Z`,
        actorName: 'admin-example',
        action,
        cowatchTitleId: 15,
        targetLabel: '약사의 혼잣말',
        detail: null,
      })),
    )
    const { user } = await renderHistory()

    NEW_ACTIONS.forEach(([, label], index) => {
      expect(within(rows()[index]).getByText(label)).toBeInTheDocument()
    })

    await user.selectOptions(screen.getByLabelText('한 일'), '시즌 나누기')

    await waitFor(() =>
      expect(lastHistoryQuery()?.get('action')).toBe(
        'cowatch_title.episode_group_update',
      ),
    )
    await waitFor(() => expect(rows()).toHaveLength(1))
  })
})

describe('TVING 이력 (SPEC-FDH-409-admin W25)', () => {
  function row(
    id: number,
    action: string,
    detail: Record<string, unknown> | null,
  ) {
    return {
      id,
      createdAt: '2026-11-03T05:00:00Z',
      actorName: 'admin-example',
      action,
      cowatchTitleId: 17,
      targetLabel: '주술회전',
      detail,
    }
  }

  it('W25 — tving_* 줄은 라벨 셋으로, provider 없는 옛 link_set은 넷플릭스로, TVING link_set은 TVING으로 그린다', async () => {
    setCowatchHistoryMock([
      row(5, 'cowatch_title.tving_attach', {
        tvingTitleId: 'P001733984',
        linked: 5,
      }),
      row(4, 'cowatch_title.tving_refresh', { linked: 1 }),
      row(3, 'cowatch_title.tving_detach', { tvingTitleId: 'P001743574' }),
      row(2, 'cowatch_title.link_set', {
        cowatchEpisodeId: 4174,
        to: { netflixVideoId: 81234590, linkSource: 'MANUAL' },
      }),
      row(1, 'cowatch_title.link_set', {
        cowatchEpisodeId: 4174,
        to: { videoId: 'E004200018', linkSource: 'MANUAL' },
        provider: 'TVING',
      }),
    ])
    await renderHistory()

    const actions = rows().map(
      (line) => within(line).getAllByRole('cell')[3].textContent,
    )
    expect(actions).toStrictEqual([
      'TVING 작품 붙이기',
      'TVING 다시 수집',
      'TVING 작품 떼기',
      '링크 직접 넣기넷플릭스',
      '링크 직접 넣기TVING',
    ])
  })
})
