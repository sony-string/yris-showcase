import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { mockEpisode, setMockCowatchTitle } from '@/mocks/cowatch-catalog'
import { CREATE_DRAFT_STORAGE_KEY } from '@/lib/cowatch-create-draft'
import { i18n } from '@/lib/i18n'
import {
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import {
  A1_ID,
  J_ID,
  mapEpisodes,
  titleA1N,
  titleJ,
  titleJ2,
  titleJWithoutTving,
  titleN0,
} from '@/test/cowatch/tving-fixtures'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 방 만들기 — 볼 OTT 칸(SPEC-FDH-409-web §4 케이스 6~23·26·27·50).
 *
 * 작품은 고정 데이터 J(주술회전 — 넷플릭스·TVING), J2(TVING만), A1N(진격의 거인 넷플릭스만), N0(링크 없음)을
 * 목에 넣는다. 확장은 가짜로 흉내 낸다 — TVING 방은 규약 3, 넷플릭스 방은 규약 2로 답한다.
 */

interface Captured {
  method: string
  url: URL
  request: Request
}

const requests: Captured[] = []

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  requests.length = 0
  server.events.on('request:start', ({ request }) => {
    requests.push({
      method: request.method,
      url: new URL(request.url),
      request: request.clone(),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

type User = ReturnType<typeof userEvent.setup>

function createRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname === '/v1/rooms',
  )
}

function detailRequests(id: number) {
  return requests.filter(
    ({ url }) => url.pathname === `/v1/cowatch/titles/${id}`,
  )
}

async function lastCreateBody() {
  const last = createRequests().at(-1)
  return (await last?.request.json()) as Record<string, unknown>
}

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

/** PC 크롬 + 그 규약 번호로 답하는 확장 + 살아 있는 활성화. */
function givenExtension(protocolVersion: number) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension({
    kind: 'reply',
    response: { installed: true, protocolVersion },
  })
}

async function openCreate() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/cowatch?create=1' })
  await screen.findByRole('dialog')
  return { ...rendered, user: userEvent.setup() }
}

function inDialog() {
  return within(screen.getByRole('dialog'))
}

function ottCard(provider: 'NETFLIX' | 'TVING') {
  return inDialog().getByRole('radio', { name: ko[`cowatch.ott.${provider}`] })
}

function combobox(key: keyof typeof ko) {
  return inDialog().getByRole('combobox', { name: ko[key] })
}

const startSeason = () => combobox('cowatch.create.range.startSeason')
const startEpisode = () => combobox('cowatch.create.range.startEpisode')
const endSeason = () => combobox('cowatch.create.range.endSeason')
const endEpisode = () => combobox('cowatch.create.range.endEpisode')

function submitButton() {
  return inDialog().getByRole('button', { name: ko['cowatch.create.submit'] })
}

const ep = (episode: number) =>
  i18n.t('cowatch.create.range.episode', { episode })
const season = (number: number) =>
  i18n.t('cowatch.create.range.season', { season: number })

/** 범위 네 칸의 글자 — [시작 시즌, 시작 회차, 끝 시즌, 끝 회차]. */
function rangeText() {
  return [startSeason(), startEpisode(), endSeason(), endEpisode()].map(
    (select) => select.textContent,
  )
}

async function pickAnime(user: User, name: RegExp) {
  await user.click(combobox('cowatch.create.anime.label'))
  await user.click(await screen.findByRole('option', { name }))
}

/** 드롭다운을 열어 그 목록의 항목 글자를 준다. */
async function optionsOf(user: User, select: HTMLElement) {
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('목록이 열리지 않았다')
  const names = within(listbox)
    .getAllByRole('option')
    .map((option) => option.textContent)
  await user.keyboard('{Escape}')
  return names
}

async function pick(user: User, select: HTMLElement, name: string) {
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('목록이 열리지 않았다')
  await user.click(within(listbox).getByRole('option', { name }))
}

/** J를 골라 TVING 카드를 누르고 시즌 2 1~5화로 둔다(케이스 13 입력). */
async function fillTvingSeasonTwo(user: User, title = '주술 2기') {
  await pickAnime(user, /^주술회전/)
  await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
  await user.click(ottCard('TVING'))
  await pick(user, startSeason(), season(2))
  await pick(user, startEpisode(), ep(1))
  await pick(user, endEpisode(), ep(5))
  const titleInput = inDialog().getByLabelText(
    ko['cowatch.create.roomTitle.label'],
  )
  await user.clear(titleInput)
  await user.click(titleInput)
  await user.paste(title)
}

function readDraft() {
  const raw = window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)
  return raw === null ? null : (JSON.parse(raw) as Record<string, unknown>)
}

/** 회차 하나의 TVING 링크를 뺀 J — 시작 회차 거절(SD-24) 뒤 다시 받는 상세. */
function titleJWithoutTvingAt(cowatchEpisodeId: number) {
  return mapEpisodes(titleJ(), (episode) =>
    episode.cowatchEpisodeId === cowatchEpisodeId
      ? mockEpisode(
          episode.cowatchEpisodeId,
          episode.number,
          episode.runtimeSec,
          episode.links.filter((link) => link.provider !== 'TVING'),
          episode.episodeId,
        )
      : episode,
  )
}

describe('볼 OTT 카드와 회차 거르기', () => {
  // 케이스 6
  it('두 OTT 작품을 고르면 카드 두 장이 켜진 채 안 골라지고, 보는 범위 칸이 꺼지며 「방 만들기」가 꺼진다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()

    await pickAnime(user, /^주술회전/)

    await waitFor(() => expect(ottCard('NETFLIX')).toBeEnabled())
    expect(ottCard('TVING')).toBeEnabled()
    expect(ottCard('NETFLIX')).not.toBeChecked()
    expect(ottCard('TVING')).not.toBeChecked()
    for (const select of [
      startSeason(),
      startEpisode(),
      endSeason(),
      endEpisode(),
    ]) {
      expect(select).toBeDisabled()
    }
    expect(
      inDialog().getByText('볼 OTT를 고르면 회차를 고를 수 있어요.'),
    ).toBeInTheDocument()
    expect(submitButton()).toBeDisabled()
    expect(
      inDialog().getByRole('group', { name: ko['cowatch.create.ott.label'] }),
    ).toBeInTheDocument()
  })

  // 케이스 7
  it('TVING 카드를 고르면 시즌 칸이 시즌 1·시즌 2이고 기본 범위는 5001~5123, 안내는 TVING 문장이다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('TVING')).toBeEnabled())

    await user.click(ottCard('TVING'))

    expect(ottCard('TVING')).toBeChecked()
    expect(await optionsOf(user, startSeason())).toStrictEqual([
      season(1),
      season(2),
    ])
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(2), ep(23)])
    expect(
      inDialog().getByText('TVING 링크가 있는 회차만 고를 수 있어요.'),
    ).toBeInTheDocument()
  })

  // 케이스 8
  it('넷플릭스 카드를 고르면 시즌 칸이 시즌 1뿐이고 기본 범위는 5001~5024, 안내는 지금 문구다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('NETFLIX')).toBeEnabled())

    await user.click(ottCard('NETFLIX'))

    expect(await optionsOf(user, startSeason())).toStrictEqual([season(1)])
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(1), ep(24)])
    expect(
      inDialog().getByText(ko['cowatch.create.range.hint_NETFLIX']),
    ).toBeInTheDocument()
    expect(ko['cowatch.create.range.hint_NETFLIX']).toBe(
      '넷플릭스 링크가 있는 회차만 고를 수 있어요.',
    )
  })

  // 케이스 9
  it('다른 OTT 카드를 고르면 보는 범위를 그 OTT의 기본 범위로 되돌린다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
    await user.click(ottCard('TVING'))
    await pick(user, startSeason(), season(2))
    await pick(user, startEpisode(), ep(3))
    await pick(user, endEpisode(), ep(5))
    expect(rangeText()).toStrictEqual([season(2), ep(3), season(2), ep(5)])

    await user.click(ottCard('NETFLIX'))
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(1), ep(24)])

    await user.click(ottCard('TVING'))
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(2), ep(23)])
  })

  it('같은 카드를 다시 누르면 범위는 그대로다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
    await user.click(ottCard('TVING'))
    await pick(user, startSeason(), season(2))
    await pick(user, startEpisode(), ep(3))

    await user.click(ottCard('TVING'))

    expect(rangeText()).toStrictEqual([season(2), ep(3), season(2), ep(23)])
  })

  // 케이스 10
  it('넷플릭스 링크만 있는 작품이면 넷플릭스 카드가 골라진 채 열리고, TVING 카드는 꺼진 채 「이 작품은 TVING 링크가 없어요」를 단다', async () => {
    givenExtension(2)
    setMockCowatchTitle(titleA1N())
    const { user } = await openCreate()

    await pickAnime(user, /^진격의 거인/)

    await waitFor(() => expect(ottCard('NETFLIX')).toBeChecked())
    expect(ottCard('TVING')).toBeDisabled()
    expect(ottCard('TVING')).toHaveAccessibleDescription(
      '이 작품은 TVING 링크가 없어요',
    )
    expect(rangeText()).toStrictEqual([season(2), ep(1), season(2), ep(12)])
    // 카드를 누르지 않고도 만들 수 있다.
    await waitFor(() => expect(submitButton()).toBeEnabled())
  })

  // 케이스 11
  it('TVING 링크만 있는 작품이면 TVING 카드가 골라지고 넷플릭스 카드는 꺼진 채 「이 작품은 넷플릭스 링크가 없어요」를 단다', async () => {
    setMockCowatchTitle(titleJ2())
    const { user } = await openCreate()

    await pickAnime(user, /^주술회전/)

    await waitFor(() => expect(ottCard('TVING')).toBeChecked())
    expect(ottCard('NETFLIX')).toBeDisabled()
    expect(ottCard('NETFLIX')).toHaveAccessibleDescription(
      '이 작품은 넷플릭스 링크가 없어요',
    )
  })

  // 케이스 12
  it('링크 있는 회차가 하나도 없는 작품이면 두 카드가 꺼지고 설명 줄이 둘이며, 회차 칸이 비고 「방 만들기」가 꺼진다', async () => {
    setMockCowatchTitle(titleN0())
    const { user } = await openCreate()

    await pickAnime(user, /^진격의 거인/)

    await waitFor(() => expect(ottCard('TVING')).toBeDisabled())
    expect(ottCard('NETFLIX')).toBeDisabled()
    expect(
      inDialog().getByText(ko['cowatch.create.ott.noLinks_NETFLIX']),
    ).toBeInTheDocument()
    expect(
      inDialog().getByText(ko['cowatch.create.ott.noLinks_TVING']),
    ).toBeInTheDocument()
    expect(rangeText()).toStrictEqual(['', '', '', ''])
    expect(submitButton()).toBeDisabled()
  })
})

describe('방 만들기 요청과 거절', () => {
  // 케이스 13·21·50
  it('TVING 방을 만들면 본문에 provider TVING과 5101~5105를 담고(joinCode 키 없음), 완료 화면은 TVING 문장이며 방문 분석에 tving을 싣는다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await fillTvingSeasonTwo(user)

    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    const body = await lastCreateBody()
    expect(body).toMatchObject({
      provider: 'TVING',
      title: '주술 2기',
      visibility: 'PUBLIC',
      cowatchTitleId: J_ID,
      episodeRange: { startCowatchEpisodeId: 5101, endCowatchEpisodeId: 5105 },
    })
    expect(body).not.toHaveProperty('joinCode')
    // 케이스 21
    const dialog = inDialog()
    expect(
      dialog.getByText('주술회전 · 시즌 2 · 1~5화 · 공개방 · TVING'),
    ).toBeInTheDocument()
    expect(
      dialog.getByText('이제 TVING으로 가서 같이 봐요'),
    ).toBeInTheDocument()
    expect(
      dialog.getByText(
        '· 「방 입장하기」를 누르면 TVING 탭과 사이드 패널이 열려요.',
      ),
    ).toBeInTheDocument()
    // 케이스 50
    expect(eventsNamed('cowatch_room_create')).toStrictEqual([
      expect.objectContaining({ link_provider: 'tving' }),
    ])
  })

  // 케이스 14·22·27·50
  it('넷플릭스 링크만 있는 작품은 확장 규약 2로도 만들고, 본문 provider NETFLIX에 완료 화면 요약 끝 「· 넷플릭스」·안내 두 줄 지금 문구다', async () => {
    givenExtension(2)
    setMockCowatchTitle(titleA1N())
    const { user } = await openCreate()
    await pickAnime(user, /^진격의 거인/)
    await waitFor(() => expect(submitButton()).toBeEnabled())

    await user.click(submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(createRequests()).toHaveLength(1)
    expect(await lastCreateBody()).toStrictEqual({
      title: 'meowing의 방',
      visibility: 'PUBLIC',
      cowatchTitleId: A1_ID,
      episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4138 },
      provider: 'NETFLIX',
    })
    const dialog = inDialog()
    expect(
      dialog.getByText(/^진격의 거인 · 시즌 2 · 1~12화 · 공개방 · 넷플릭스$/),
    ).toBeInTheDocument()
    expect(
      dialog.getByText('이제 넷플릭스로 가서 같이 봐요'),
    ).toBeInTheDocument()
    expect(
      dialog.getByText(
        '· 「방 입장하기」를 누르면 넷플릭스 탭과 사이드 패널이 열려요.',
      ),
    ).toBeInTheDocument()
    expect(eventsNamed('cowatch_room_create')).toStrictEqual([
      expect.objectContaining({ link_provider: 'netflix' }),
    ])
  })

  // 케이스 15
  it('시작 회차에 TVING 링크가 없다는 422면 지금 배너를 보이고 상세를 다시 받아 시작 회차 칸을 비우며 입력은 남긴다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await fillTvingSeasonTwo(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())
    const fetchedBefore = detailRequests(J_ID).length
    // 그사이 5101의 TVING 링크가 빠졌다 — 목 서버가 시작 회차 링크로 거절한다(SD-24).
    setMockCowatchTitle(titleJWithoutTvingAt(5101))

    await user.click(submitButton())

    const alert = await inDialog().findByRole('alert')
    expect(alert).toHaveTextContent(ko['cowatch.create.animeUnavailable'])
    await waitFor(() => expect(startEpisode().textContent).toBe(''))
    expect(detailRequests(J_ID)).toHaveLength(fetchedBefore + 1)
    expect(ottCard('TVING')).toBeChecked()
    expect(endEpisode()).toHaveTextContent(ep(5))
    expect(
      inDialog().getByLabelText(ko['cowatch.create.roomTitle.label']),
    ).toHaveValue('주술 2기')
    expect(createRequests()).toHaveLength(1)
  })

  // 케이스 16
  it('거절 뒤 다시 받은 상세에 TVING 링크가 하나도 없으면 TVING 카드가 꺼지고 넷플릭스가 골라지며 범위는 5001~5024다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await fillTvingSeasonTwo(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())
    setMockCowatchTitle(titleJWithoutTving())

    await user.click(submitButton())

    await inDialog().findByRole('alert')
    await waitFor(() => expect(ottCard('TVING')).toBeDisabled())
    expect(ottCard('NETFLIX')).toBeChecked()
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(1), ep(24)])
  })

  // 케이스 26
  it('TVING 방을 만들려는데 확장 규약이 3보다 낮으면 요청 없이 설치 안내 「업데이트」(ott=tving)로 보내고 입력값은 남긴다', async () => {
    givenExtension(2)
    setMockCowatchTitle(titleJ())
    const { user, router } = await openCreate()
    await fillTvingSeasonTwo(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())

    await user.click(submitButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(
      '?create=1&reason=update&ott=tving',
    )
    expect(createRequests()).toHaveLength(0)
    expect(readDraft()).toMatchObject({
      cowatchTitleId: J_ID,
      provider: 'TVING',
      startCowatchEpisodeId: 5101,
      endCowatchEpisodeId: 5105,
      title: '주술 2기',
    })
    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.install.update.title'],
      }),
    ).toBeInTheDocument()
  })
})

describe('입력값 보관', () => {
  // 케이스 17
  it('방장이 고른 OTT를 같은 탭 보관본에 남겨, 새로고침하면 TVING이 골라진 채 범위 5103~5105로 연다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
    await user.click(ottCard('TVING'))
    await pick(user, startSeason(), season(2))
    await pick(user, startEpisode(), ep(3))
    await pick(user, endEpisode(), ep(5))
    await waitFor(() =>
      expect(readDraft()).toMatchObject({ provider: 'TVING' }),
    )

    cleanup()
    await openCreate()

    await waitFor(() => expect(ottCard('TVING')).toBeChecked())
    await waitFor(() =>
      expect(rangeText()).toStrictEqual([season(2), ep(3), season(2), ep(5)]),
    )
  })

  // 케이스 18
  it('복원한 OTT의 링크가 상세에 없으면 처음 고르기 규칙과 기본 범위로 열고 보관본 provider를 비운다', async () => {
    setMockCowatchTitle(titleA1N())
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        cowatchTitleId: A1_ID,
        animeTitle: { ko: '진격의 거인', en: 'Attack on Titan' },
        startCowatchEpisodeId: 4129,
        endCowatchEpisodeId: 4131,
        title: '정주행',
        visibility: 'PUBLIC',
        provider: 'TVING',
      }),
    )

    await openCreate()

    await waitFor(() => expect(ottCard('NETFLIX')).toBeChecked())
    expect(rangeText()).toStrictEqual([season(2), ep(1), season(2), ep(12)])
    await waitFor(() => expect(readDraft()).toMatchObject({ provider: null }))
  })

  // 케이스 19
  it('provider 키 없는 옛 v1 보관본도 복원되고 두 OTT 작품이면 OTT가 안 골라진 채다', async () => {
    setMockCowatchTitle(titleJ())
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        cowatchTitleId: J_ID,
        animeTitle: { ko: '주술회전', en: 'Jujutsu Kaisen' },
        startCowatchEpisodeId: null,
        endCowatchEpisodeId: null,
        title: '옛 보관본',
        visibility: 'PUBLIC',
      }),
    )

    await openCreate()

    expect(combobox('cowatch.create.anime.label')).toHaveTextContent('주술회전')
    expect(
      inDialog().getByLabelText(ko['cowatch.create.roomTitle.label']),
    ).toHaveValue('옛 보관본')
    await waitFor(() => expect(ottCard('NETFLIX')).toBeEnabled())
    expect(ottCard('NETFLIX')).not.toBeChecked()
    expect(ottCard('TVING')).not.toBeChecked()
  })

  // 케이스 20
  it('다른 작품을 고르면 고른 OTT를 풀고 다시 정해, 넷플릭스만 있는 A2는 넷플릭스가 골라지고 범위는 A2 기본이다', async () => {
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await pickAnime(user, /^주술회전/)
    await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
    await user.click(ottCard('TVING'))

    await pickAnime(user, /^예시 작품/)

    await waitFor(() => expect(ottCard('NETFLIX')).toBeChecked())
    expect(ottCard('TVING')).toBeDisabled()
    expect(rangeText()).toStrictEqual([season(1), ep(1), season(1), ep(3)])
  })
})

describe('코드 숨김', () => {
  // 케이스 23
  it('TVING 회차 목록을 연 채로도, 완료 화면에서도 푸터 밖에 TVING 주소·영상 코드가 없다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await fillTvingSeasonTwo(user)
    const hidden = /tving\.com|E\d{9}/
    const outsideFooter = () =>
      document.body.innerHTML.replace(
        screen.getByRole('contentinfo').outerHTML,
        '',
      )

    await user.click(startEpisode())
    expect(
      document.getElementById(
        startEpisode().getAttribute('aria-controls') ?? '',
      ),
    ).not.toBeNull()
    expect(outsideFooter()).not.toMatch(hidden)
    await user.keyboard('{Escape}')

    await user.click(submitButton())
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(outsideFooter()).not.toMatch(hidden)
  })
})

describe('완료 뒤 방 입장하기', () => {
  it('TVING 방의 「방 입장하기」도 확장 규약 3이면 입장 요청 없이 한 번 넘긴다', async () => {
    givenExtension(3)
    setMockCowatchTitle(titleJ())
    const { user } = await openCreate()
    await fillTvingSeasonTwo(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())
    await user.click(submitButton())
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })

    await user.click(
      inDialog().getByRole('button', { name: ko['cowatch.create.done.enter'] }),
    )

    await waitFor(() => expect(sentOfType('open-room')).toHaveLength(1))
    expect(
      await screen.findByText(ko['cowatch.handoff.done_TVING']),
    ).toBeInTheDocument()
    expect(screen.getByText(ko['cowatch.room.tvingPass'])).toBeInTheDocument()
  })
})
