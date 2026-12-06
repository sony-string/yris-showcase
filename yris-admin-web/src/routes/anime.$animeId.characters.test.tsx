import { beforeEach, describe, expect, it } from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { formatTimestamp } from '@/lib/format-timestamp'
import { WORKSPACE_TABS } from '@/lib/workspace-tabs'
import {
  createMockCharacterList,
  patchMockCharacters,
  resetCharacterMocks,
} from '@/mocks/characters-handlers'
import { server } from '@/mocks/server'
import type { PendingDecision } from '@/schemas/characters'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 등장인물 탭 — 탭 · 행 열 · 좁히기 · 안내 띠 · 빈 상태 · 조회 실패 (SPEC-FDH-355-identity-ui 케이스 1~7 ·
 * 29 · §8).
 *
 * 기본 목(`mocks/characters-handlers`)이 리제로(작품 18) 예시다 — 에밀리아(사테라를 묶은 대표 · 무매칭 ·
 * 후보 둘 · 그림만 있는 초상), 정상 짝 넷(스바루 · 퍽 · 펠트 · 라인하르트), 사테라를 14화 기준으로 나눠 생긴
 * 새 인물(`satella~14` — 신호 없음)이다.
 */

const TAB_PATH = '/anime/18/characters'
const LIST_URL = '*/v1/anime/:animeId/characters'

const table = () => screen.findByRole('table', { name: '등장인물 목록' })
const rowOf = (entityId: string) =>
  screen.getByRole('row', { name: new RegExp(entityId) })
const bodyRows = async () =>
  within(await table())
    .getAllByRole('row')
    .slice(1)
const chip = (name: RegExp) => screen.getByRole('button', { name })

function pendingDecision(
  overrides: Partial<PendingDecision> = {},
): PendingDecision {
  return {
    commandId: '00000000-0000-4000-8000-000000000001',
    commandType: 'cast_designate',
    targetEntityId: '18:character:emilia',
    castId: null,
    correction: { cast_id: '88572' },
    reason: '본명 Emilia 행',
    actorName: '손의현',
    createdAt: '2026-10-27T01:00:00Z',
    lastDigestFailure: null,
    ...overrides,
  }
}

/** 신호 있는 인물 셋 · 없는 인물 셋 — 퍽은 정합 의심, 펠트는 출연 게이트 탈락을 더한다. */
function addSignals() {
  patchMockCharacters((list) => {
    for (const row of list.characters) {
      if (row.rootEntityId === '18:character:puck') {
        row.signals.suspicionReasons = ['모호한 병합 — 같은 키 후보 둘']
      }
      if (row.rootEntityId === '18:character:felt') {
        row.signals.castDropped = true
      }
    }
  })
}

describe('<AnimeCharactersPage /> 탭과 행', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('「공개 회차」 다음에 「등장인물」이 서고, 누르면 /anime/18/characters로 간다 (케이스 1)', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({
      initialPath: '/anime/18/reveals',
    })

    const labels = WORKSPACE_TABS.map((tab) => tab.label)
    expect(labels.indexOf('등장인물')).toBe(labels.indexOf('공개 회차') + 1)
    const tabBar = screen.getByRole('navigation', {
      name: '작품 워크스페이스 탭',
    })
    await user.click(within(tabBar).getByRole('link', { name: '등장인물' }))

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(TAB_PATH)
    })
    expect(
      within(tabBar).getByRole('link', { name: '등장인물' }),
    ).toHaveAttribute('aria-current', 'page')
    expect(await table()).toBeInTheDocument()
  })

  it('에밀리아 행에 이름 두 줄 · 묶인 사테라 · 짝 없음과 후보 둘 · 못 정한 초상 · 신호 칩 둘이 선다 (케이스 2)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const emilia = rowOf('18:character:emilia')
    const [portrait, person, names, members, cast, reveal, signals] =
      within(emilia).getAllByRole('cell')
    expect(
      within(portrait).getByRole('img', { name: '초상 숨김' }),
    ).toHaveTextContent('숨김')
    expect(person).toHaveTextContent('에밀리아18:character:emilia')
    expect(
      within(names)
        .getAllByRole('listitem')
        .map((item) => item.textContent),
    ).toStrictEqual([
      'Emilia · 3화~ · 본명',
      'Satella · 1화~ · 묶인 인물의 이름',
    ])
    expect(members).toHaveTextContent(
      '사테라18:character:satella어드민이 묶음 · 잠김',
    )
    expect(cast).toHaveTextContent('짝 없음후보 2 — Emilia, Satella')
    expect(reveal).toHaveTextContent('숨김 — 공개 회차를 못 정함자동')
    expect(within(signals).getByText('출연 대조 실패')).toBeInTheDocument()
    expect(within(signals).getByText('초상 못 붙임')).toBeInTheDocument()
    expect(
      within(emilia).getByRole('button', { name: '에밀리아 결정' }),
    ).toHaveAttribute('aria-expanded', 'false')
  })

  it('정상 짝 행은 그림 · 출연 행 이름과 일치 종류 · 「1화부터 · 자동」 · 신호 없음을 보인다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const subaru = rowOf('18:character:natsuki-subaru')
    expect(
      within(subaru).getByRole('img', { name: '나츠키 스바루 초상' }),
    ).toBeInTheDocument()
    expect(subaru).toHaveTextContent('Subaru Natsuki자동 · 본명 일치')
    expect(subaru).toHaveTextContent('1화부터자동')
    expect(within(subaru).getAllByRole('cell')[3]).toHaveTextContent('—')
    expect(within(subaru).getAllByRole('cell')[6]).toHaveTextContent('없음')
    expect(rowOf('18:character:reinhard')).toHaveTextContent(
      'Reinhard van Astrea자동 · 별칭 일치',
    )
  })

  it('초상 주소가 null인 행이 있어도 목록이 서고 그 칸은 점선 「없음」이다 — 깨진 그림도 「없음」으로 대신한다', async () => {
    patchMockCharacters((list) => {
      const subaru = list.characters.find(
        (row) => row.rootEntityId === '18:character:natsuki-subaru',
      )
      if (subaru?.portrait) subaru.portrait.url = null
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const [subaruThumb] = within(
      rowOf('18:character:natsuki-subaru'),
    ).getAllByRole('cell')
    expect(
      within(subaruThumb).getByRole('img', { name: '초상 없음' }),
    ).toHaveTextContent('없음')

    fireEvent.error(
      within(rowOf('18:character:puck')).getByRole('img', { name: '퍽 초상' }),
    )
    expect(
      within(rowOf('18:character:puck')).getByRole('img', {
        name: '초상 없음',
      }),
    ).toBeInTheDocument()
  })

  it('행은 서버가 준 순서 그대로다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const people = (await bodyRows()).map(
      (row) => within(row).getAllByRole('cell')[1].textContent,
    )
    expect(people).toStrictEqual([
      '에밀리아18:character:emilia',
      '나츠키 스바루18:character:natsuki-subaru',
      '퍽18:character:puck',
      '펠트18:character:felt',
      '라인하르트18:character:reinhard',
      '사테라18:character:satella~14사테라에서 14화부터 나뉜 인물',
    ])
  })

  it('정합 의심 사유는 신호 칩 아래 글줄로, 대기 결정 수는 「반영 대기 N」 칩으로 선다', async () => {
    addSignals()
    patchMockCharacters((list) => {
      list.characters[0].pending.push(pendingDecision())
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const puck = within(rowOf('18:character:puck')).getAllByRole('cell')[6]
    expect(within(puck).getByText('정합 의심')).toBeInTheDocument()
    expect(
      within(puck).getByText('모호한 병합 — 같은 키 후보 둘'),
    ).toBeInTheDocument()
    expect(
      within(rowOf('18:character:emilia')).getByText('반영 대기 1'),
    ).toBeInTheDocument()
  })
})

describe('<AnimeCharactersPage /> 좁히기', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('「신호 있는 인물 3」을 누르면 세 행만 남고 주소에 실린다 (케이스 3)', async () => {
    const user = userEvent.setup()
    addSignals()
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    expect(await bodyRows()).toHaveLength(6)

    await user.click(chip(/^신호 있는 인물 3$/))

    expect(await bodyRows()).toHaveLength(3)
    expect(chip(/^신호 있는 인물 3$/)).toHaveAttribute('aria-pressed', 'true')
    // 라우터의 search는 평범한 객체가 아니라 `toStrictEqual`이 프로토타입에서 갈린다 — 값만 본다.
    expect(router.state.location.search).toEqual({
      q: '',
      signal: 'any',
      pending: false,
    })
  })

  it('칩 여섯 각각의 숫자가 그 칩을 누른 뒤의 행 수와 같다 (케이스 4)', async () => {
    const user = userEvent.setup()
    addSignals()
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    const group = screen.getByRole('group', { name: '신호 좁히기' })
    expect(
      within(group)
        .getAllByRole('button')
        .map((button) => button.textContent),
    ).toStrictEqual([
      '전체 6',
      '신호 있는 인물 3',
      '출연 대조 실패 1',
      '출연 게이트 탈락 1',
      '초상 못 붙임 1',
      '정합 의심 1',
    ])
    for (const index of [1, 2, 3, 4, 5, 0]) {
      const current = within(group).getAllByRole('button')[index]
      const count = Number(current.textContent?.split(' ').at(-1))
      await user.click(current)
      await waitFor(async () => {
        expect(await bodyRows()).toHaveLength(count)
      })
    }
  })

  it('검색어가 걸려 있으면 칩 숫자도 그 검색어 안에서 센다 — 0인 칩을 누르면 빈 결과다', async () => {
    const user = userEvent.setup()
    addSignals()
    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=li` })
    expect(await bodyRows()).toHaveLength(1)

    const group = screen.getByRole('group', { name: '신호 좁히기' })
    expect(
      within(group)
        .getAllByRole('button')
        .map((button) => button.textContent),
    ).toStrictEqual([
      '전체 1',
      '신호 있는 인물 1',
      '출연 대조 실패 1',
      '출연 게이트 탈락 0',
      '초상 못 붙임 1',
      '정합 의심 0',
    ])
    await user.click(chip(/^정합 의심 0$/))
    expect(
      await screen.findByText('조건에 맞는 인물이 없습니다'),
    ).toBeInTheDocument()
  })

  it('q=satella면 사테라를 구성원으로 둔 에밀리아 행과 나뉜 새 인물 행이 남는다 (케이스 5)', async () => {
    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=satella` })

    const rows = await bodyRows()
    expect(rows).toHaveLength(2)
    expect(rows[0]).toHaveTextContent('18:character:emilia')
    expect(rows[1]).toHaveTextContent('18:character:satella~14')
  })

  it('검색어는 표기 · 한국어 이름 · 엔티티 id에 대소문자 없이 걸리고 주소로 올라간다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    await user.type(
      screen.getByRole('searchbox', { name: '이름으로 찾기' }),
      'SUBARU',
    )

    await waitFor(async () => {
      expect(await bodyRows()).toHaveLength(1)
    })
    expect(router.state.location.search).toMatchObject({ q: 'SUBARU' })
    await user.clear(screen.getByRole('searchbox', { name: '이름으로 찾기' }))
    await user.type(
      screen.getByRole('searchbox', { name: '이름으로 찾기' }),
      '라인',
    )
    await waitFor(async () => {
      expect(await bodyRows()).toHaveLength(1)
    })
    expect((await bodyRows())[0]).toHaveTextContent('18:character:reinhard')
  })

  it('「반영 대기 결정만」은 대기 결정이 붙은 행만 남긴다', async () => {
    const user = userEvent.setup()
    patchMockCharacters((list) => {
      list.characters[2].pending.push(
        pendingDecision({
          commandType: 'entity_unmerge',
          targetEntityId: '18:character:puck',
          correction: null,
        }),
      )
    })
    const { router } = await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    await user.click(screen.getByRole('checkbox', { name: '반영 대기 결정만' }))

    await waitFor(async () => {
      expect(await bodyRows()).toHaveLength(1)
    })
    expect((await bodyRows())[0]).toHaveTextContent('18:character:puck')
    expect(router.state.location.search).toMatchObject({ pending: true })
  })

  it('좁힌 결과가 비면 「조건에 맞는 인물이 없습니다」와 좁히기 초기화를 보이고, 초기화하면 전부 돌아온다', async () => {
    const user = userEvent.setup()
    const { router } = await renderAppWithSession({
      initialPath: `${TAB_PATH}?signal=suspicion`,
    })

    expect(
      await screen.findByText('조건에 맞는 인물이 없습니다'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '좁히기 초기화' }))

    expect(await bodyRows()).toHaveLength(6)
    // 라우터의 search는 평범한 객체가 아니라 `toStrictEqual`이 프로토타입에서 갈린다 — 값만 본다.
    expect(router.state.location.search).toEqual({
      q: '',
      signal: 'all',
      pending: false,
    })
  })
})

describe('<AnimeCharactersPage /> 안내 띠 · 빈 상태 · 조회 실패', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('신호 기준 시각과 결정이 들어가는 때, 활동 기록 탭 링크를 보인다', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    expect(
      screen.getByText(
        `마지막 반영 실행 ${formatTimestamp('2026-10-26T09:00:00Z')}`,
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('다음 반영 실행 — 작품 개요 탭'),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '활동 기록 탭' })).toHaveAttribute(
      'href',
      '/anime/18/activities',
    )
    expect(screen.queryByText(/^반영 대기 결정 \d+건/)).not.toBeInTheDocument()
  })

  it('대기 결정 둘이면 「반영 대기 결정 2건」과 작품 개요 링크를 보인다 — 출연 행에 겹쳐 실린 결정은 한 번만 센다 (케이스 6)', async () => {
    const portrait = pendingDecision({
      commandId: '00000000-0000-4000-8000-000000000002',
      commandType: 'portrait_reveal',
      targetEntityId: null,
      castId: '88572',
      correction: { reveal_from: 1 },
      reason: '1화부터 얼굴이 나온다',
    })
    patchMockCharacters((list) => {
      list.characters[0].pending.push(pendingDecision(), portrait)
      list.cast[0].pending.push(portrait)
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    await table()

    expect(
      screen.getByText(
        '반영 대기 결정 2건 — 작품 개요 탭에서 반영 실행을 걸면 들어갑니다',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '작품 개요로 가기' }),
    ).toHaveAttribute('href', '/anime/18/overviews')
    expect(
      within(rowOf('18:character:emilia')).getByText('반영 대기 2'),
    ).toBeInTheDocument()
  })

  it('신호 기록 전이면 「신호 기록 없음 — 반영 실행 뒤 생깁니다」를 보인다 (케이스 7)', async () => {
    patchMockCharacters((list) => {
      list.observedAt = null
    })
    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByText('신호 기록 없음 — 반영 실행 뒤 생깁니다'),
    ).toBeInTheDocument()
  })

  it('인물이 없는 작품은 「이 작품에는 등장인물이 아직 없습니다 — 가이드를 생성하면 생깁니다」다', async () => {
    await renderAppWithSession({ initialPath: '/anime/21/characters' })

    expect(
      await screen.findByText(
        '이 작품에는 등장인물이 아직 없습니다 — 가이드를 생성하면 생깁니다',
      ),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '좁히기 초기화' }),
    ).not.toBeInTheDocument()
  })

  it('목록이 503이면 「불러오지 못했습니다」와 다시 시도 — 탭바는 그대로고, 다시 시도가 성공하면 표가 선다 (케이스 29)', async () => {
    const user = userEvent.setup()
    let failing = true
    server.use(
      http.get(LIST_URL, () =>
        failing
          ? HttpResponse.json(
              {
                type: 'upstream-unavailable',
                title: 'upstream-unavailable',
                status: 503,
              },
              { status: 503 },
            )
          : HttpResponse.json(createMockCharacterList()),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(await screen.findByText('불러오지 못했습니다')).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: '작품 워크스페이스 탭' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { level: 2, name: '등장인물' }),
    ).toBeInTheDocument()

    failing = false
    await user.click(screen.getByRole('button', { name: '등장인물 다시 시도' }))

    expect(await bodyRows()).toHaveLength(6)
  })
})
