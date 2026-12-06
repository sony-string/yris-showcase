import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_COWATCH_TITLES, toMockSnapshot } from '@/mocks/cowatch-catalog'
import { getMockCowatchRooms } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  givenReadyExtension,
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import { triggerIntersectionOnce } from '@/test/intersection-observer'
import { i18n, type Language } from '@/lib/i18n'
import { CREATE_DRAFT_STORAGE_KEY } from '@/lib/cowatch-create-draft'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import type { CowatchTitleDetail } from '@/schemas/cowatch'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 방 만들기 모달 — `/cowatch?create=1`.
 *
 * 작품은 목 두 편이다: 진격의 거인(A1 — 17, 시즌 2 1~12화 = 회차 4127~4138)과 예시 작품(A2 — 23, 시즌 1
 * 1~3화 = 2301~2303, 2화 링크 없음). 확장은 가짜로 흉내 낸다.
 */

interface Captured {
  method: string
  url: URL
  request: Request
}

const requests: Captured[] = []

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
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
  server.events.removeAllListeners('response:mocked')
  vi.unstubAllGlobals()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

const A1 = 17

/** 목 프로필 닉네임(meowing)으로 채운 기본 방 제목. */
const DEFAULT_TITLE = 'meowing의 방'

/** 프로필 응답을 닉네임만 바꿔 덮는다. */
function profileWithNickname(nickname: string) {
  return HttpResponse.json({
    nickname,
    nicknameCode: '184233',
    email: 'meowing@example.com',
  })
}

function createRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname === '/v1/rooms',
  )
}

function titleSearches() {
  return requests.filter(({ url }) => url.pathname === '/v1/cowatch/titles')
}

function participationRequests() {
  return requests.filter(({ url }) => url.pathname === '/v1/participations')
}

async function lastCreateBody() {
  const last = createRequests().at(-1)
  return (await last?.request.json()) as Record<string, unknown>
}

/** 응답을 테스트가 직접 풀어 주는 관문 — 느린 응답을 시간 대기 없이 흉내 낸다. */
function gate() {
  let release: () => void = () => {}
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  return { wait, release: () => release() }
}

/**
 * 여기서부터 setTimeout만 가짜로 돌린다(시계는 스스로 흐르지 않는다) — 디바운스 경계를 정확히 잰다.
 * 입력 도구도 그 시계로 기다리게 새로 만든다.
 */
function useFakeTimersForTyping() {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  // Testing Library의 비동기 래퍼는 이벤트 뒤 setTimeout(0)을 기다리고, 가짜 타이머면 jest의 시계만
  // 당긴다 — vitest 시계를 같은 이름으로 이어 줘야 입력이 멈추지 않는다.
  vi.stubGlobal('jest', {
    advanceTimersByTime: (ms: number) => vi.advanceTimersByTime(ms),
  })
  return userEvent.setup({
    advanceTimers: (ms) => vi.advanceTimersByTime(ms),
  })
}

/**
 * setTimeout만 가짜로 두고 시계는 진짜 시간과 함께 흐르게 한다 — 조회 라이브러리의 알림이 막히지 않고,
 * 기다릴 사건(재시도 간격·확인 시간 초과)만 `advanceTimersByTimeAsync`로 당긴다.
 */
function useFlowingFakeTimers() {
  vi.useFakeTimers({
    toFake: ['setTimeout', 'clearTimeout'],
    shouldAdvanceTime: true,
  })
}

/** 가짜 시계를 조금씩 당기며 조건이 설 때까지 본다 — 재시도 간격 같은 기다림을 시간 대기 없이 넘긴다. */
async function advanceUntil(assertion: () => void) {
  await vi.waitFor(async () => {
    await act(() => vi.advanceTimersByTimeAsync(250))
    assertion()
  })
}

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

async function openCreate({
  path = '/cowatch?create=1',
  signedIn = true,
  language = 'ko' as Language,
} = {}) {
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: path, language })
  return { ...rendered, user: userEvent.setup() }
}

function createDialog() {
  return screen.findByRole('dialog')
}

/** 로비에도 같은 이름의 작품 선택이 있다 — 모달 안에서만 찾는다. */
function inDialog() {
  return within(screen.getByRole('dialog'))
}

/** 자동완성 목록의 항목 — 언어 선택·회차 칸의 option과 섞이지 않게 목록 안에서만 찾는다. */
async function animeOptions() {
  return within(await inDialog().findByRole('listbox')).getAllByRole('option')
}

function animeInput() {
  return inDialog().getByRole('combobox', {
    name: ko['cowatch.create.anime.label'],
  })
}

/** 열린 작품 목록 맨 위의 검색 입력. */
function animeSearch() {
  return inDialog().getByRole('textbox', {
    name: ko['cowatch.create.anime.placeholder'],
  })
}

function startSelect() {
  return inDialog().getByRole('combobox', {
    name: ko['cowatch.create.range.startEpisode'],
  })
}

function endSelect() {
  return inDialog().getByRole('combobox', {
    name: ko['cowatch.create.range.endEpisode'],
  })
}

function startSeasonSelect() {
  return inDialog().getByRole('combobox', {
    name: ko['cowatch.create.range.startSeason'],
  })
}

function endSeasonSelect() {
  return inDialog().getByRole('combobox', {
    name: ko['cowatch.create.range.endSeason'],
  })
}

type User = ReturnType<typeof userEvent.setup>

/** 회차 항목 이름 — 화 번호뿐이다(시즌은 옆 시즌 칸이 고른다). */
function ep(episode: number) {
  return i18n.t('cowatch.create.range.episode', { episode })
}

/** 시즌 항목 이름. */
function seasonName(season: number) {
  return i18n.t('cowatch.create.range.season', { season })
}

/** 회차 칸을 열어 그 목록의 항목을 돌려준다. */
async function episodeOptions(user: User, select: HTMLElement) {
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('회차 목록이 열리지 않았다')
  return within(listbox).getAllByRole('option')
}

/**
 * 입력란 값을 통째로 바꾼다 — 비우고 붙여 넣는다. 화면은 칸의 값만 보므로 한 글자씩 치는 것과 결과가
 * 같고, 글자마다 폼 전체를 다시 그리는 비용을 덜어 느린 기계에서 시간 초과를 막는다.
 */
async function replaceText(user: User, input: HTMLElement, text: string) {
  await user.clear(input)
  await user.click(input)
  await user.paste(text)
}

async function pickEpisode(user: User, select: HTMLElement, name: string) {
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('목록이 열리지 않았다')
  await user.click(within(listbox).getByRole('option', { name }))
}

function titleInput() {
  return screen.getByLabelText(ko['cowatch.create.roomTitle.label'])
}

function passwordInput() {
  return screen.getByLabelText(ko['cowatch.create.password.label'])
}

async function submitButton() {
  return within(await createDialog()).getByRole('button', {
    name: ko['cowatch.create.submit'],
  })
}

/** 볼 OTT 카드(라디오) — 카드 제목이 이름이다. */
function ottCard(provider: 'NETFLIX' | 'TVING') {
  return inDialog().getByRole('radio', { name: ko[`cowatch.ott.${provider}`] })
}

/**
 * 「넷플릭스」 카드를 누른다 — A1에 TVING 링크도 붙어 작품만 고르면 OTT가 안 골라진다(SPEC-FDH-409-web §4, PRD
 * SC-1 예외). 넷플릭스만 있는 작품은 이미 골라져 있어 그대로다.
 */
async function pickNetflix(user: User) {
  await waitFor(() => expect(ottCard('NETFLIX')).toBeEnabled())
  await user.click(ottCard('NETFLIX'))
}

async function pickAnime(user: User, name: RegExp) {
  await user.click(animeInput())
  await user.click(await screen.findByRole('option', { name }))
  await pickNetflix(user)
  await waitFor(() => expect(startSelect()).toBeEnabled())
}

async function fillPublicRoom(user: User) {
  await pickAnime(user, /^진격의 거인/)
  await pickEpisode(user, startSelect(), ep(1))
  await pickEpisode(user, endSelect(), ep(12))
  await replaceText(user, titleInput(), '3기 정주행')
}

function writeDraft(draft: Record<string, unknown>) {
  window.sessionStorage.setItem(
    CREATE_DRAFT_STORAGE_KEY,
    JSON.stringify({
      v: 1,
      cowatchTitleId: A1,
      animeTitle: { ko: '진격의 거인', en: 'Attack on Titan' },
      startCowatchEpisodeId: 4127,
      endCowatchEpisodeId: 4138,
      title: '3기 정주행',
      visibility: 'PUBLIC',
      // 넷플릭스를 누른 뒤 남은 보관본이다 — A1은 두 OTT라 OTT가 없으면 회차 칸이 꺼진다.
      provider: 'NETFLIX',
      ...draft,
    }),
  )
}

function readDraft() {
  const raw = window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)
  return raw === null ? null : (JSON.parse(raw) as Record<string, unknown>)
}

function firstMockRoom() {
  const [room] = getMockCowatchRooms()
  if (room === undefined) throw new Error('목에 방이 없다')
  return room
}

function firstEpisode(detail: CowatchTitleDetail) {
  const episode = detail.seasons[0]?.episodes[0]
  if (episode === undefined) throw new Error('작품에 회차가 없다')
  return episode
}

function lastOf<T>(items: T[]): T {
  const last = items.at(-1)
  if (last === undefined) throw new Error('찾은 요소가 없다')
  return last
}

/**
 * 링크가 없는 회차의 와이어 칸 — 옛 칸(`urlStatus` 등)과 `links`를 함께 비운다. 목 작품은 넷플릭스·TVING 링크를 가진
 * 와이어 모양이라 `urlStatus`만 바꾸면 `links`가 남아 링크 있는 회차로 읽힌다(SPEC-FDH-409-web §3.2).
 */
const NO_LINK = {
  urlStatus: 'MISSING',
  netflixVideoId: null,
  netflixUrl: null,
  links: [],
} as const

function titleDetail(id: number): CowatchTitleDetail {
  const found = MOCK_COWATCH_TITLES.find((title) => title.cowatchTitleId === id)
  if (found === undefined) throw new Error(`목에 작품 ${id}가 없다`)
  return found
}

describe('방 만들기 — 생성', () => {
  it('공개방을 만들면 작품·범위를 싣고 비밀번호 키 없이 보내며 완료 화면을 보인다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await fillPublicRoom(user)
    await user.click(await submitButton())

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.create.done.title'],
      }),
    ).toBeInTheDocument()
    const body = await lastCreateBody()
    expect(body).toStrictEqual({
      title: '3기 정주행',
      visibility: 'PUBLIC',
      cowatchTitleId: A1,
      episodeRange: { startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4138 },
      provider: 'NETFLIX',
    })
    expect(body).not.toHaveProperty('joinCode')
    const dialog = await createDialog()
    expect(within(dialog).getByText('3기 정주행')).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        new RegExp(
          `^진격의 거인 · .+ · ${ko['cowatch.create.done.public']} · ${ko['cowatch.ott.NETFLIX']}$`,
        ),
      ),
    ).toBeInTheDocument()
    for (const key of [
      'cowatch.create.done.stepEnter_NETFLIX',
      'cowatch.create.done.stepShare',
      'cowatch.create.done.stepEmpty',
    ] as const) {
      expect(within(dialog).getByText(`· ${ko[key]}`)).toBeInTheDocument()
    }
    expect(
      within(dialog).getByLabelText<HTMLInputElement>(
        ko['cowatch.create.done.address'],
      ).value,
    ).toMatch(/\/cowatch\/rooms\/r_[0-9a-f]{32}$/)
    expect(
      within(dialog).getByRole('button', {
        name: ko['cowatch.create.done.copy'],
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', {
        name: ko['cowatch.create.done.enter'],
      }),
    ).toBeInTheDocument()
  })

  it('비번방은 평문 입력란의 비밀번호를 실어 보내고 완료 화면에는 비밀번호가 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )
    expect(passwordInput()).toHaveAttribute('type', 'text')
    await replaceText(user, passwordInput(), 'Abc123')
    await user.click(await submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(await lastCreateBody()).toMatchObject({
      visibility: 'PRIVATE',
      joinCode: 'Abc123',
    })
    expect(screen.queryByText(/Abc123/)).not.toBeInTheDocument()
    expect(
      screen.getByLabelText<HTMLInputElement>(ko['cowatch.create.done.address'])
        .value,
    ).not.toContain('Abc123')
  })

  it('비밀번호를 넣은 뒤 공개로 바꿔 만들면 비밀번호 키가 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )
    await replaceText(user, passwordInput(), 'Abc123')

    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.public'],
      }),
    )
    await user.click(await submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(await lastCreateBody()).not.toHaveProperty('joinCode')
  })

  it('비밀번호 형식이 틀리면 규칙을 보이고 막으며, 4자·20자는 통과한다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )

    for (const wrong of ['abc 12', 'ab1', 'a'.repeat(21), '비번12']) {
      await replaceText(user, passwordInput(), wrong)
      expect(passwordInput()).toHaveAttribute('aria-invalid', 'true')
      expect(passwordInput()).toHaveAccessibleDescription(
        ko['cowatch.create.password.rule'],
      )
      expect(await submitButton()).toBeDisabled()
    }
    for (const right of ['Ab12', 'A1'.repeat(10)]) {
      await replaceText(user, passwordInput(), right)
      expect(await submitButton()).toBeEnabled()
    }
    expect(createRequests()).toHaveLength(0)
  })

  it('비번방인데 비밀번호가 비면 막는다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )

    expect(await submitButton()).toBeDisabled()
    expect(createRequests()).toHaveLength(0)
  })

  it('방 제목은 코드 포인트 50까지·공백만 거부·앞뒤 공백은 걷어서 보낸다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    const fifty = '😀'.repeat(10) + '가'.repeat(40)

    await replaceText(user, titleInput(), fifty)
    expect(await submitButton()).toBeEnabled()
    await user.type(titleInput(), '나')
    expect(await submitButton()).toBeDisabled()
    await replaceText(user, titleInput(), '   ')
    expect(await submitButton()).toBeDisabled()
    await replaceText(user, titleInput(), '  정주행  ')
    await user.click(await submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(await lastCreateBody()).toMatchObject({ title: '정주행' })
  })

  it.each([
    ['조합 중(isComposing)', { isComposing: true }],
    ['조합 중(keyCode 229)', { keyCode: 229 }],
  ])(
    '다 채운 폼의 방 제목 칸에서 한글 입력기 %s Enter는 폼을 제출하지 않는다',
    async (_label, composing) => {
      givenReadyExtension()
      const { user } = await openCreate()
      await createDialog()
      await fillPublicRoom(user)
      expect(await submitButton()).toBeEnabled()

      // 사용자 이벤트 도구는 조합 상태의 키 입력을 만들지 못해 브라우저가 보내는 이벤트를 그대로 싣는다.
      const enter = new KeyboardEvent('keydown', {
        key: 'Enter',
        bubbles: true,
        cancelable: true,
        ...composing,
      })
      titleInput().dispatchEvent(enter)

      // 막지 않은 keydown의 기본 동작이 암묵 제출이다 — 막혔으면 제출도 없다.
      expect(enter.defaultPrevented).toBe(true)
      expect(createRequests()).toHaveLength(0)
      expect(
        screen.getByRole('heading', { name: ko['cowatch.create.title'] }),
      ).toBeInTheDocument()
    },
  )

  it.each([
    ['방 제목', () => titleInput()],
    ['비밀번호', () => passwordInput()],
  ])(
    '다 채운 폼의 %s 칸에서 조합이 끝난 Enter는 지금처럼 폼을 제출한다',
    async (_label, field) => {
      givenReadyExtension()
      const { user } = await openCreate()
      await createDialog()
      await fillPublicRoom(user)
      await user.click(
        screen.getByRole('radio', {
          name: ko['cowatch.create.visibility.private'],
        }),
      )
      await replaceText(user, passwordInput(), 'abcd1234')

      const plain = new KeyboardEvent('keydown', {
        key: 'Enter',
        bubbles: true,
        cancelable: true,
      })
      field().dispatchEvent(plain)
      expect(plain.defaultPrevented).toBe(false)

      await user.click(field())
      await user.keyboard('{Enter}')

      await screen.findByRole('heading', {
        name: ko['cowatch.create.done.title'],
      })
      expect(createRequests()).toHaveLength(1)
    },
  )

  it('비밀번호 칸에서도 한글 입력기 조합 중 Enter는 폼을 제출하지 않는다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    await user.click(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    )
    await replaceText(user, passwordInput(), 'abcd1234')

    const enter = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
      isComposing: true,
    })
    passwordInput().dispatchEvent(enter)

    expect(enter.defaultPrevented).toBe(true)
    expect(createRequests()).toHaveLength(0)
  })

  it('시작이 끝보다 뒤면 끝 시즌·끝 회차 칸에 오류를 달고 막으며, 같은 회차는 통과한다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await replaceText(user, titleInput(), '정주행')

    await pickEpisode(user, startSelect(), ep(4))
    await pickEpisode(user, endSelect(), ep(2))
    expect(endSelect()).toHaveAttribute('aria-invalid', 'true')
    expect(endSelect()).toHaveAccessibleDescription(
      ko['cowatch.create.range.reversed'],
    )
    expect(endSeasonSelect()).toHaveAttribute('aria-invalid', 'true')
    expect(endSeasonSelect()).toHaveAccessibleDescription(
      ko['cowatch.create.range.reversed'],
    )
    expect(startSelect()).not.toHaveAttribute('aria-invalid', 'true')
    expect(await submitButton()).toBeDisabled()
    // 범위 역전 문구만 Bold다 — 굵기 클래스가 둘이면 뒤에 생성된 Medium이 이긴다.
    const reversed = screen.getByText(ko['cowatch.create.range.reversed'])
    expect(reversed).toHaveClass('font-bold')
    expect(reversed).not.toHaveClass('font-medium')

    await pickEpisode(user, endSelect(), ep(4))
    expect(endSelect()).not.toHaveAttribute('aria-invalid', 'true')
    expect(await submitButton()).toBeEnabled()
    const hint = screen.getByText(ko['cowatch.create.range.hint_NETFLIX'])
    expect(hint).toHaveClass('font-medium')
    expect(hint).not.toHaveClass('font-bold')
  })

  it('시즌을 걸친 범위도 통과한다', async () => {
    givenReadyExtension()
    const base = titleDetail(A1)
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: [
            ...base.seasons,
            {
              number: 3,
              episodes: [
                {
                  ...firstEpisode(base),
                  cowatchEpisodeId: 5001,
                  number: 1,
                },
              ],
            },
          ],
        }),
      ),
    )
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await replaceText(user, titleInput(), '정주행')

    await pickEpisode(user, startSelect(), ep(9))
    await pickEpisode(user, endSeasonSelect(), seasonName(3))
    await pickEpisode(user, endSelect(), ep(1))

    expect(endSelect()).not.toHaveAttribute('aria-invalid', 'true')
    expect(await submitButton()).toBeEnabled()
  })

  it('넷플릭스 링크가 없는 회차는 회차 목록에 없고, 그런 회차뿐인 시즌은 시즌 목록에도 없다', async () => {
    givenReadyExtension()
    const base = titleDetail(A1)
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^예시 작품/)

    const options = await episodeOptions(user, startSelect())
    expect(options.map((option) => option.textContent)).toStrictEqual([
      ep(1),
      ep(3),
    ])
    await user.keyboard('{Escape}')

    // 시즌 1(6001~6012)을 앞에 두되 전부 링크가 없다.
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: [
            {
              number: 1,
              episodes: Array.from({ length: 12 }, (_, index) => ({
                ...firstEpisode(base),
                cowatchEpisodeId: 6001 + index,
                number: index + 1,
                ...NO_LINK,
              })),
            },
            ...base.seasons,
          ],
        }),
      ),
    )
    await pickAnime(user, /^진격의 거인/)

    const seasons = await episodeOptions(user, startSeasonSelect())
    expect(seasons.map((option) => option.textContent)).toStrictEqual([
      seasonName(2),
    ])
    await user.keyboard('{Escape}')
    expect(startSeasonSelect()).toHaveTextContent(seasonName(2))
    expect(startSelect()).toHaveTextContent(ep(1))
  })

  it('회차 항목에는 시즌·화 번호만 있고 넷플릭스 주소·ID는 화면에 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^진격의 거인/)

    const options = await episodeOptions(user, startSelect())
    expect(options.map((option) => option.textContent)).toStrictEqual(
      Array.from({ length: 12 }, (_, index) => ep(index + 1)),
    )
    // 목록이 열린 채로 본다 — 회차 목록은 다이얼로그 밖 층에 그려질 수 있어 문서 전체를 본다.
    // 공통 푸터만 뺀다 — 그 자리의 비제휴·상표 고지는 넷플릭스 이름을 일부러 적는다(Figma Footer 19:28).
    const footerHtml = screen.getByRole('contentinfo').outerHTML
    expect(document.body.innerHTML.replace(footerHtml, '')).not.toMatch(
      /netflix|8004\d+|tving\.com|E\d{9}/i,
    )
  })
})

describe('방 만들기 — 입장 알림(SPEC-FDH-237-join-ui §4)', () => {
  function chatSettingsPuts() {
    return requests.filter(
      ({ method, url }) =>
        method === 'PUT' && url.pathname.endsWith('/chat-settings'),
    )
  }

  const joinNoticeSwitch = () =>
    screen.getByRole('switch', { name: ko['cowatch.create.joinNotice.title'] })

  const doneHeading = () =>
    screen.findByRole('heading', { name: ko['cowatch.create.done.title'] })

  it('14 칸을 건드리지 않고 만들면 켬이고 설정 저장 요청이 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    expect(joinNoticeSwitch()).toBeChecked()

    await fillPublicRoom(user)
    await user.click(await submitButton())

    expect(await doneHeading()).toBeInTheDocument()
    expect(chatSettingsPuts()).toHaveLength(0)
  })

  it('15 끄고 만들면 만든 방에 {joinNotice:false}를 한 번 보내고, 응답을 기다리지 않고 완료 화면을 보인다', async () => {
    givenReadyExtension()
    const held = gate()
    server.use(
      http.put('*/v1/rooms/:roomId/chat-settings', async () => {
        await held.wait
        return HttpResponse.json({ joinNotice: false })
      }),
    )
    const { user } = await openCreate()
    await createDialog()

    await fillPublicRoom(user)
    await user.click(joinNoticeSwitch())
    await user.click(await submitButton())

    expect(await doneHeading()).toBeInTheDocument()
    const puts = chatSettingsPuts()
    expect(puts).toHaveLength(1)
    expect(puts[0]?.url.pathname).toMatch(
      /^\/v1\/rooms\/r_[0-9a-f]{32}\/chat-settings$/,
    )
    expect(await puts[0]?.request.json()).toStrictEqual({ joinNotice: false })
    held.release()
  })

  it('16 끄고 만들었는데 설정 저장이 실패해도 안내 없이 완료 화면이다', async () => {
    givenReadyExtension()
    server.use(
      http.put('*/v1/rooms/:roomId/chat-settings', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'internal-error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    const { user } = await openCreate()
    await createDialog()

    await fillPublicRoom(user)
    await user.click(joinNoticeSwitch())
    await user.click(await submitButton())

    expect(await doneHeading()).toBeInTheDocument()
    await waitFor(() => expect(chatSettingsPuts()).toHaveLength(1))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('방 만들기 — 작품 자동완성', () => {
  it('빈 검색어는 query 없이 첫 페이지를 서버 순서(가이드 있는 작품 먼저, 그다음 작품명 순)로 보이고 가이드가 있는 작품은 가이드 있음, 없는 작품은 가이드 없음 태그다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await user.click(animeInput())

    const options = await animeOptions()
    expect(options.map((option) => option.textContent)).toStrictEqual([
      `진격의 거인${ko['cowatch.create.anime.guide']}`,
      `예시 작품${ko['cowatch.create.anime.noGuide']}`,
    ])
    const [first] = titleSearches()
    expect(first?.url.searchParams.get('page')).toBe('1')
    expect(first?.url.searchParams.has('query')).toBe(false)

    // 공백만 친 검색어는 같은 첫 목록이라 디바운스가 지나도 다시 요청하지 않는다.
    const typer = useFakeTimersForTyping()
    await typer.type(animeSearch(), '   ')
    await act(() => vi.advanceTimersByTimeAsync(300))
    expect(titleSearches()).toHaveLength(1)
  })

  it.each([
    ['글자를 치고', '진격'],
    ['열자마자', ''],
  ])(
    '다 채운 폼에서 작품 칸을 열고 %s Enter를 누르면 폼이 제출되지 않고 모달이 그대로다',
    async (_label, typed) => {
      givenReadyExtension()
      const { user } = await openCreate()
      await createDialog()
      await fillPublicRoom(user)
      expect(await submitButton()).toBeEnabled()

      await user.click(animeInput())
      await animeOptions()
      await waitFor(() => expect(animeSearch()).toHaveFocus())
      await user.keyboard(`${typed}{Enter}`)

      expect(createRequests()).toHaveLength(0)
      expect(
        screen.queryByRole('heading', {
          name: ko['cowatch.create.done.title'],
        }),
      ).not.toBeInTheDocument()
      expect(
        screen.getByRole('heading', { name: ko['cowatch.create.title'] }),
      ).toBeInTheDocument()
    },
  )

  it('검색어를 치면 299ms에는 요청하지 않고 300ms에 한 번 요청하며, 결과는 맞는 작품뿐이고 인증을 싣지 않는다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await user.click(animeInput())
    await animeOptions()
    const typer = useFakeTimersForTyping()
    const queried = () =>
      titleSearches().filter((search) => search.url.searchParams.has('query'))

    await typer.type(animeSearch(), '진격')

    await act(() => vi.advanceTimersByTimeAsync(299))
    expect(queried()).toHaveLength(0)
    await act(() => vi.advanceTimersByTimeAsync(1))
    await vi.waitFor(() => expect(queried()).toHaveLength(1))
    await vi.waitFor(() =>
      expect(
        within(inDialog().getByRole('listbox'))
          .getAllByRole('option')
          .map((option) => option.textContent),
      ).toStrictEqual([`진격의 거인${ko['cowatch.create.anime.guide']}`]),
    )
    expect(queried()).toHaveLength(1)
    expect(queried()[0]?.url.searchParams.get('query')).toBe('진격')
    expect(queried()[0]?.url.searchParams.get('page')).toBe('1')
    for (const search of titleSearches()) {
      expect(search.request.headers.get('Authorization')).toBeNull()
    }
  })

  it('목록 끝에 닿으면 다음 페이지를 한 번 부른다', async () => {
    givenReadyExtension()
    const many = Array.from({ length: 21 }, (_, index) => ({
      cowatchTitleId: 100 + index,
      animeId: null,
      title: { ko: `작품 ${String(index + 1).padStart(2, '0')}`, en: null },
    }))
    server.use(
      http.get('*/v1/cowatch/titles', ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'))
        return HttpResponse.json({
          items: page === 1 ? many.slice(0, 20) : many.slice(20),
          page,
          size: 20,
          total: 21,
        })
      }),
    )
    const { user } = await openCreate()
    await createDialog()
    await user.click(animeInput())
    expect(await animeOptions()).toHaveLength(20)

    act(() => triggerIntersectionOnce())

    await waitFor(() =>
      expect(
        within(inDialog().getByRole('listbox')).getAllByRole('option'),
      ).toHaveLength(21),
    )
    expect(
      titleSearches().filter(
        (search) => search.url.searchParams.get('page') === '2',
      ),
    ).toHaveLength(1)
  })

  it('작품 목록이 실패하면 목록 안에 실패 줄과 다시 시도를, 0건이면 찾는 작품이 없다고 보인다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/cowatch/titles', () => problem(500, 'about:blank')),
    )
    const { user } = await openCreate()
    await createDialog()

    useFlowingFakeTimers()
    await user.click(animeInput())
    // 5xx는 조회 규칙대로 한 번 더 시도한 뒤에 실패로 보인다 — 재시도 간격을 당긴다.
    await advanceUntil(() =>
      expect(
        screen.getByText(ko['cowatch.create.anime.error']),
      ).toBeInTheDocument(),
    )
    server.resetHandlers()
    await user.click(
      inDialog().getByRole('button', { name: ko['common.retry'] }),
    )
    expect(await animeOptions()).toHaveLength(2)

    await user.type(animeSearch(), '없는작품')
    expect(
      await screen.findByText(ko['cowatch.create.anime.empty']),
    ).toBeInTheDocument()
  })

  it('작품 목록의 다시 시도를 누르면 그 버튼이 사라지는 동안과 또 실패한 뒤에도 포커스가 검색 입력에 있다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/cowatch/titles', () => problem(500, 'about:blank')),
    )
    const { user } = await openCreate()
    await createDialog()

    useFlowingFakeTimers()
    await user.click(animeInput())
    await advanceUntil(() =>
      expect(
        screen.getByText(ko['cowatch.create.anime.error']),
      ).toBeInTheDocument(),
    )
    const failedRequests = titleSearches().length

    await user.click(
      inDialog().getByRole('button', { name: ko['common.retry'] }),
    )

    // 다시 받는 동안 실패 줄이 불러오는 중 표시로 바뀐다 — 누른 버튼과 함께 포커스가 사라지지 않는다.
    expect(animeSearch()).toHaveFocus()
    await advanceUntil(() => {
      expect(titleSearches().length).toBeGreaterThan(failedRequests + 1)
      expect(
        screen.getByText(ko['cowatch.create.anime.error']),
      ).toBeInTheDocument()
    })
    expect(animeSearch()).toHaveFocus()
  })

  it('작품 상세가 실패하면 회차 칸 아래 실패 줄을 보이고 만들기를 막는다', async () => {
    givenReadyExtension()
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () => problem(500, 'about:blank')),
    )
    const { user } = await openCreate()
    await createDialog()
    useFlowingFakeTimers()
    await user.click(animeInput())
    await user.click(
      await screen.findByRole('option', { name: /^진격의 거인/ }),
    )
    await replaceText(user, titleInput(), '정주행')

    // 5xx는 조회 규칙대로 한 번 더 시도한 뒤에 실패로 보인다 — 재시도 간격을 당긴다.
    await advanceUntil(() =>
      expect(
        screen.getByText(ko['cowatch.create.range.error']),
      ).toBeInTheDocument(),
    )
    expect(startSelect()).toBeDisabled()
    expect(await submitButton()).toBeDisabled()
  })

  it('작품 상세의 다시 시도를 누르면 포커스를 보는 범위 묶음에 두어, 또 실패해도 성공해도 모달 안에 남는다', async () => {
    givenReadyExtension()
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () => problem(500, 'about:blank')),
    )
    const { user } = await openCreate()
    await createDialog()
    useFlowingFakeTimers()
    await user.click(animeInput())
    await user.click(
      await screen.findByRole('option', { name: /^진격의 거인/ }),
    )
    await advanceUntil(() =>
      expect(
        screen.getByText(ko['cowatch.create.range.error']),
      ).toBeInTheDocument(),
    )
    const range = inDialog().getByRole('group', {
      name: ko['cowatch.create.range.label'],
    })

    await user.click(
      inDialog().getByRole('button', { name: ko['common.retry'] }),
    )

    // 다시 받는 동안 실패 줄과 버튼이 사라진다 — 포커스는 그 칸들의 묶음에 남는다.
    expect(range).toHaveFocus()
    await advanceUntil(() =>
      expect(
        screen.getByText(ko['cowatch.create.range.error']),
      ).toBeInTheDocument(),
    )
    expect(range).toHaveFocus()

    server.resetHandlers()
    await user.click(
      inDialog().getByRole('button', { name: ko['common.retry'] }),
    )
    // 상세가 오면 볼 OTT 카드가 켜진다(A1은 두 OTT라 안 골라진 채다).
    await waitFor(() => expect(ottCard('NETFLIX')).toBeEnabled())
    expect(range).toHaveFocus()
  })
})

describe('방 만들기 — 서버 거절', () => {
  it('방 제목이 금칙어로 거절되면 제목 칸 아래에 알리고 포커스를 두며 입력을 둔다', async () => {
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms', () => problem(422, 'room-title-rejected')),
    )
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())

    expect(
      await screen.findByText(ko['cowatch.create.roomTitle.rejected']),
    ).toBeInTheDocument()
    expect(titleInput()).toHaveAttribute('aria-invalid', 'true')
    expect(titleInput()).toHaveFocus()
    expect(titleInput()).toHaveValue('3기 정주행')
  })

  it('참여 목록에 내가 방장인 방이 있으면 뜨자마자 상한 안내를 보이고 막는다', async () => {
    givenReadyExtension()
    const hosted = toMockSnapshot(firstMockRoom(), {
      isMember: true,
      isHost: true,
    })
    server.use(
      http.get('*/v1/participations', () =>
        HttpResponse.json({ items: [hosted] }),
      ),
    )
    const { user } = await openCreate()
    await createDialog()

    const alert = await within(await screen.findByRole('dialog')).findByRole(
      'alert',
    )
    expect(alert).toHaveTextContent(ko['cowatch.create.limit'])
    // 뜨자마자 보이는 안내는 요청 실패가 아니다 — 포커스를 가져가지 않는다.
    expect(alert).not.toHaveFocus()
    await fillPublicRoom(user)
    expect(await submitButton()).toBeDisabled()
    expect(createRequests()).toHaveLength(0)
  })

  it('참여 목록이 비었어도 생성이 409 상한이면 상한 안내다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/participations', () => HttpResponse.json({ items: [] })),
      http.post('*/v1/rooms', () => problem(409, 'host-room-limit-reached')),
    )
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())

    const alert = await within(await screen.findByRole('dialog')).findByRole(
      'alert',
    )
    expect(alert).toHaveTextContent(ko['cowatch.create.limit'])
    expect(await submitButton()).toBeDisabled()
    // 만들기 버튼이 막힌 채 남는다 — 포커스를 그 버튼에 두지 않고 안내로 옮긴다.
    await waitFor(() => expect(alert).toHaveFocus())
  })

  it('참여 목록 조회가 실패하면 안내 없이 만들 수 있다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/participations', () => problem(500, 'about:blank')),
    )
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    expect(
      within(screen.getByRole('dialog')).queryByRole('alert'),
    ).not.toBeInTheDocument()
    await user.click(await submitButton())

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.create.done.title'],
      }),
    ).toBeInTheDocument()
  })

  it('생성이 409 진행 중이면 다시 시도 안내를 보이고 버튼을 다시 연다', async () => {
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms', () => problem(409, 'room-creation-in-progress')),
    )
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())

    const alert = await within(await screen.findByRole('dialog')).findByRole(
      'alert',
    )
    expect(alert).toHaveTextContent(ko['cowatch.error.retryLater'])
    await waitFor(() => expect(alert).toHaveFocus())
    expect(await submitButton()).toBeEnabled()
  })

  it('작품이 지원되지 않는다는 422 뒤 상세가 404면 안내와 함께 작품·범위를 비우고 빠진 작품이라고 알린다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    server.use(
      http.post('*/v1/rooms', () => problem(422, 'anime-not-supported')),
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        problem(404, 'cowatch-title-not-found'),
      ),
    )

    await user.click(await submitButton())

    expect(
      await within(await screen.findByRole('dialog')).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.create.animeUnavailable'])
    expect(
      await screen.findByText(ko['cowatch.create.anime.removed']),
    ).toBeInTheDocument()
    expect(animeInput()).toHaveTextContent(ko['cowatch.create.anime.choose'])
    expect(startSelect().textContent).toBe('')
    expect(endSelect().textContent).toBe('')
    // 안내로 옮겼던 포커스는 빠진 작품 칸이 뒤이어 가져간다.
    await waitFor(() => expect(animeInput()).toHaveFocus())
  })

  it('범위가 틀렸다는 422 뒤 상세를 다시 받는 동안 회차 칸과 만들기를 막고, 끝 회차 링크가 사라졌으면 그 칸만 비운다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    const base = titleDetail(A1)
    const refetched = gate()
    server.use(
      http.post('*/v1/rooms', () => problem(422, 'episode-range-invalid')),
      http.get(`*/v1/cowatch/titles/${A1}`, async () => {
        await refetched.wait
        return HttpResponse.json({
          ...base,
          seasons: base.seasons.map((season) => ({
            ...season,
            episodes: season.episodes.map((episode) =>
              episode.cowatchEpisodeId === 4138
                ? { ...episode, ...NO_LINK }
                : episode,
            ),
          })),
        })
      }),
    )

    await user.click(await submitButton())

    const alert = await within(await screen.findByRole('dialog')).findByRole(
      'alert',
    )
    expect(alert).toHaveTextContent(ko['cowatch.create.animeUnavailable'])
    // 회차 칸과 만들기가 막힌다 — 포커스를 막힌 칸에 두지 않고 안내로 옮긴다.
    await waitFor(() => expect(alert).toHaveFocus())
    // 다시 받는 중 — 직전 응답이 남아 있어도 고를 수도 보낼 수도 없다.
    await waitFor(() => expect(startSelect()).toBeDisabled())
    expect(endSelect()).toBeDisabled()
    expect(
      inDialog().getByRole('status', { name: ko['common.loading'] }),
    ).toBeInTheDocument()
    expect(await submitButton()).toBeDisabled()

    act(() => refetched.release())

    await waitFor(() => expect(endSelect().textContent).toBe(''))
    expect(startSelect()).toBeEnabled()
    expect(startSelect()).toHaveTextContent(ep(1))
    expect(animeInput()).toHaveTextContent('진격의 거인')
    expect(createRequests()).toHaveLength(1)
  })

  it.each([
    ['400', () => problem(400, 'invalid-request')],
    ['500', () => problem(500, 'about:blank')],
    ['네트워크 단절', () => HttpResponse.error()],
    ['재발급 뒤에도 401', () => problem(401, 'unauthenticated')],
  ])(
    '생성이 %s로 실패하면 일반 안내를 보이고 포커스를 그 안내로 옮기며 입력을 두고 버튼을 다시 연다',
    async (_label, respond) => {
      givenReadyExtension()
      server.use(http.post('*/v1/rooms', respond))
      const { user } = await openCreate()
      await createDialog()
      await fillPublicRoom(user)

      await user.click(await submitButton())

      const alert = await within(await screen.findByRole('dialog')).findByRole(
        'alert',
      )
      expect(alert).toHaveTextContent(ko['cowatch.error.retryLater'])
      // 요청 중 비활성이 된 만들기 버튼이 포커스를 잃는다 — 모달 밖으로 빠지지 않게 안내로 옮긴다.
      await waitFor(() => expect(alert).toHaveFocus())
      expect(titleInput()).toHaveValue('3기 정주행')
      expect(await submitButton()).toBeEnabled()
    },
  )

  it('일반 실패 뒤 다시 눌러 또 실패해도 포커스를 새 안내로 옮긴다', async () => {
    givenReadyExtension()
    server.use(http.post('*/v1/rooms', () => problem(500, 'about:blank')))
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())
    await waitFor(() => expect(inDialog().getByRole('alert')).toHaveFocus())

    await user.click(await submitButton())

    await waitFor(() => expect(createRequests()).toHaveLength(2))
    await waitFor(() => expect(inDialog().getByRole('alert')).toHaveFocus())
    expect(await submitButton()).toBeEnabled()
  })

  it('응답이 늦는 동안 두 번 눌러도 생성 요청은 1회이고 요청 중에는 버튼이 막힌다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    const created = gate()
    server.use(
      http.post('*/v1/rooms', async () => {
        await created.wait
        return HttpResponse.json(
          toMockSnapshot(firstMockRoom(), {
            isMember: true,
            isHost: true,
          }),
        )
      }),
    )

    await user.dblClick(await submitButton())

    // 응답 전 — 버튼이 막혀 있다.
    await waitFor(() => expect(createRequests()).toHaveLength(1))
    expect(await submitButton()).toBeDisabled()

    act(() => created.release())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(createRequests()).toHaveLength(1)
  })
})

describe('방 만들기 — 완료 뒤', () => {
  it('완료 화면을 닫으면 로비 첫 페이지를 한 번 다시 받고 새 방 카드가 보인다', async () => {
    givenReadyExtension()
    const { user, router } = await openCreate({
      path: '/cowatch?sort=created_at_desc&create=1',
    })
    await createDialog()
    await fillPublicRoom(user)
    const lobbyBefore = requests.filter(({ url }) =>
      url.pathname.endsWith('/v1/visitors/rooms'),
    ).length

    await user.click(await submitButton())
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.create.done.toList'] }),
    )

    await waitFor(() =>
      expect(router.state.location.searchStr).toBe(`?sort=created_at_desc`),
    )
    expect(await screen.findByText('3기 정주행')).toBeInTheDocument()
    expect(
      requests.filter(({ url }) => url.pathname.endsWith('/v1/visitors/rooms'))
        .length - lobbyBefore,
    ).toBe(1)
  })

  it('완료 화면의 방 입장하기는 입장 요청 없이 한 번 넘기고 방 주소의 인계 완료로 교체되며, 그것을 닫으면 만들기 모달 없는 로비다', async () => {
    givenReadyExtension()
    const openSpy = vi.spyOn(window, 'open')
    const { user, router } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    await user.click(await submitButton())
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    const clipboardSpy = vi.spyOn(navigator.clipboard, 'writeText')

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.create.done.enter'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toMatch(
      /^\/cowatch\/rooms\/r_[0-9a-f]{32}$/,
    )
    expect(
      requests.filter(({ url }) => url.pathname.endsWith('/join')),
    ).toHaveLength(0)
    const sent = sentOfType('open-room')
    expect(sent).toHaveLength(1)
    expect(sent[0]?.message).toStrictEqual({
      type: 'open-room',
      roomId: router.state.location.pathname.split('/').at(-1),
      ottUrl: null,
    })
    expect(openSpy).not.toHaveBeenCalled()
    expect(clipboardSpy).not.toHaveBeenCalled()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.roomModal.toList'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.state.location.searchStr).toBe('')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('링크 복사는 방 주소를 클립보드에 쓰고, 거부되면 안내와 함께 주소 칸 전체를 선택한다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    await user.click(await submitButton())
    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    const address = screen.getByLabelText<HTMLInputElement>(
      ko['cowatch.create.done.address'],
    )

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.create.done.copy'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.create.done.copied']),
    ).toBeInTheDocument()
    const copied = await navigator.clipboard.readText()
    expect(copied).toBe(address.value)
    expect(copied).toMatch(
      /^https:\/\/yris\.moe\/cowatch\/rooms\/r_[0-9a-f]{32}$/,
    )

    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(
      new Error('거부'),
    )
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.create.done.copy'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.create.done.copyFailed']),
    ).toBeInTheDocument()
    expect(address.selectionStart).toBe(0)
    expect(address.selectionEnd).toBe(address.value.length)
  })

  it('만드는 중에 모달을 닫으면 응답이 와도 완료 화면이 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    const created = gate()
    const responded = vi.fn()
    server.events.on('response:mocked', ({ request }) => {
      if (new URL(request.url).pathname === '/v1/rooms') responded()
    })
    server.use(
      http.post('*/v1/rooms', async () => {
        await created.wait
        return HttpResponse.json(
          toMockSnapshot(firstMockRoom(), {
            isMember: true,
            isHost: true,
          }),
        )
      }),
    )

    await user.click(await submitButton())
    await waitFor(() => expect(createRequests()).toHaveLength(1))
    await user.click(screen.getByRole('button', { name: ko['common.close'] }))
    // 닫은 뒤에야 응답이 온다.
    act(() => created.release())
    await waitFor(() => expect(responded).toHaveBeenCalledTimes(1))
    await act(async () => {})

    expect(
      screen.queryByRole('heading', { name: ko['cowatch.create.done.title'] }),
    ).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('방 만들기 — 확장·입력값 보관', () => {
  it('확장이 1초 안에 답하지 않으면 요청 없이 설치 안내로 가고 입력값은 남는다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({ kind: 'silent' })
    // 확인은 모달이 뜰 때 시작한다 — 그 1초 시계를 당길 수 있게 먼저 가짜로 둔다.
    useFlowingFakeTimers()
    const { user, router } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())
    await act(() => vi.advanceTimersByTimeAsync(1_000))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(`?create=1&reason=missing`)
    expect(createRequests()).toHaveLength(0)
    expect(readDraft()).toMatchObject({
      cowatchTitleId: A1,
      title: '3기 정주행',
    })
  })

  it('웹 규약 3에 확장 규약 5이면 생성 없이 만들던 방의 새로고침 안내로 가고 입력값은 남는다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion: 5 },
    })
    const { user, router } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.searchStr).toBe(`?create=1&reason=reload`)
    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.install.reload.title'],
      }),
    ).toBeVisible()
    expect(screen.getByText(ko['cowatch.handoffTarget.creating'])).toBeVisible()
    expect(createRequests()).toHaveLength(0)
    expect(readDraft()).toMatchObject({
      cowatchTitleId: A1,
      title: '3기 정주행',
    })
  })

  it('남은 입력값으로 다시 열면 비밀번호만 빼고 모든 칸을 복원한다', async () => {
    givenReadyExtension()
    writeDraft({ visibility: 'PRIVATE' })
    await openCreate()
    await createDialog()

    await waitFor(() => expect(startSelect()).toHaveTextContent(ep(1)))
    expect(animeInput()).toHaveTextContent('진격의 거인')
    expect(endSelect()).toHaveTextContent(ep(12))
    expect(titleInput()).toHaveValue('3기 정주행')
    expect(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.private'],
      }),
    ).toBeChecked()
    expect(passwordInput()).toHaveValue('')
  })

  it('복원한 끝 회차가 상세에 없으면 그 칸만 비운다', async () => {
    givenReadyExtension()
    writeDraft({ endCowatchEpisodeId: 9999 })
    await openCreate()
    await createDialog()

    await waitFor(() => expect(startSelect()).toHaveTextContent(ep(1)))
    expect(endSelect().textContent).toBe('')
    expect(titleInput()).toHaveValue('3기 정주행')
  })

  it('보관된 입력값 형식이 깨졌으면 빈 폼(방 제목은 기본값)이고 키를 지운다', async () => {
    givenReadyExtension()
    window.sessionStorage.setItem(CREATE_DRAFT_STORAGE_KEY, '{broken')
    await openCreate()
    await createDialog()

    expect(animeInput()).toHaveTextContent(ko['cowatch.create.anime.choose'])
    await waitFor(() => expect(titleInput()).toHaveValue(DEFAULT_TITLE))
    expect(window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)).toBeNull()
  })

  it('입력값은 새로고침에 남고 X로 닫으면 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await replaceText(user, titleInput(), '남는 제목')
    expect(readDraft()).toMatchObject({ title: '남는 제목' })

    // 새로고침.
    await openCreate()
    await waitFor(() =>
      expect(
        screen.getAllByLabelText(ko['cowatch.create.roomTitle.label']).at(-1),
      ).toHaveValue('남는 제목'),
    )

    // 닫기(X).
    await user.click(
      lastOf(screen.getAllByRole('button', { name: ko['common.close'] })),
    )
    expect(readDraft()).toBeNull()
  })

  it('생성에 성공하면 보관된 입력값이 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)
    expect(readDraft()).not.toBeNull()

    await user.click(await submitButton())

    await screen.findByRole('heading', {
      name: ko['cowatch.create.done.title'],
    })
    expect(readDraft()).toBeNull()
  })

  it('저장소 접근이 던져도 폼은 정상 동작한다', async () => {
    givenReadyExtension()
    // 앱이 쓰는 두 키만 막는다 — 테스트 도구가 쓰는 저장소는 그대로 둔다.
    const blocked = (key: string) => key.startsWith('yris.cowatch')
    const setItem = Storage.prototype.setItem
    const getItem = Storage.prototype.getItem
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (
      this: Storage,
      key: string,
      value: string,
    ) {
      if (blocked(key)) throw new Error('막힘')
      setItem.call(this, key, value)
    })
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(function (
      this: Storage,
      key: string,
    ) {
      if (blocked(key)) throw new Error('막힘')
      return getItem.call(this, key)
    })
    const { user } = await openCreate()
    await createDialog()
    await fillPublicRoom(user)

    await user.click(await submitButton())

    expect(
      await screen.findByRole('heading', {
        name: ko['cowatch.create.done.title'],
      }),
    ).toBeInTheDocument()
  })
})

describe('방 만들기 — 빠진 작품·언어', () => {
  it('고른 작품의 상세가 404면 선택과 범위를 풀고 빠진 작품이라고 알리며 포커스를 작품 칸에 둔다', async () => {
    givenReadyExtension()
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        problem(404, 'cowatch-title-not-found'),
      ),
    )
    const { user } = await openCreate()
    await createDialog()
    await replaceText(user, titleInput(), '정주행')

    await user.click(animeInput())
    await user.click(
      await screen.findByRole('option', { name: /^진격의 거인/ }),
    )

    expect(
      await screen.findByText(ko['cowatch.create.anime.removed']),
    ).toBeInTheDocument()
    expect(animeInput()).toHaveAttribute('aria-invalid', 'true')
    expect(animeInput()).toHaveFocus()
    expect(animeInput()).toHaveTextContent(ko['cowatch.create.anime.choose'])
    expect(startSelect().textContent).toBe('')
    expect(await submitButton()).toBeDisabled()
  })

  it('복원한 작품의 상세가 404면 제목·종류는 두고 작품·범위만 풀며 보관본도 비우고, 다른 작품을 고르면 안내가 사라진다', async () => {
    givenReadyExtension()
    writeDraft({ visibility: 'PUBLIC', title: '남긴 제목' })
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        problem(404, 'cowatch-title-not-found'),
      ),
    )
    const { user } = await openCreate()
    await createDialog()

    expect(
      await screen.findByText(ko['cowatch.create.anime.removed']),
    ).toBeInTheDocument()
    expect(titleInput()).toHaveValue('남긴 제목')
    expect(
      screen.getByRole('radio', {
        name: ko['cowatch.create.visibility.public'],
      }),
    ).toBeChecked()
    await waitFor(() =>
      expect(readDraft()).toMatchObject({
        cowatchTitleId: null,
        startCowatchEpisodeId: null,
        endCowatchEpisodeId: null,
        title: '남긴 제목',
      }),
    )

    await pickAnime(user, /^예시 작품/)

    expect(
      screen.queryByText(ko['cowatch.create.anime.removed']),
    ).not.toBeInTheDocument()
    // A2 회차 목록 — 링크 없는 2화는 목록에 없다.
    expect(await episodeOptions(user, startSelect())).toHaveLength(2)
  })

  it('영어 화면에서는 자동완성 항목과 고른 작품이 영어 작품명이고, 영어가 없으면 한국어다', async () => {
    givenReadyExtension()
    const { user } = await openCreate({ language: 'en' })
    await createDialog()

    await user.click(
      inDialog().getByRole('combobox', {
        name: en['cowatch.create.anime.label'],
      }),
    )
    const names = (await animeOptions()).map((o) => o.textContent)
    expect(names).toStrictEqual([
      `Attack on Titan${en['cowatch.create.anime.guide']}`,
      `예시 작품${en['cowatch.create.anime.noGuide']}`,
    ])
    await user.click(screen.getByRole('option', { name: /^Attack on Titan/ }))

    expect(
      inDialog().getByRole('combobox', {
        name: en['cowatch.create.anime.label'],
      }),
    ).toHaveTextContent('Attack on Titan')
    const enNetflix = inDialog().getByRole('radio', {
      name: en['cowatch.ott.NETFLIX'],
    })
    await waitFor(() => expect(enNetflix).toBeEnabled())
    await user.click(enNetflix)
    const enStart = inDialog().getByRole('combobox', {
      name: en['cowatch.create.range.startEpisode'],
    })
    await waitFor(() => expect(enStart).toBeEnabled())
    await pickEpisode(user, enStart, 'Ep. 1')
    await pickEpisode(
      user,
      inDialog().getByRole('combobox', {
        name: en['cowatch.create.range.endEpisode'],
      }),
      'Ep. 4',
    )
    await user.type(
      inDialog().getByLabelText(en['cowatch.create.roomTitle.label']),
      'S3 rewatch',
    )
    await user.click(
      inDialog().getByRole('button', { name: en['cowatch.create.submit'] }),
    )

    // 완료 화면 요약도 영어 작품명이다.
    await screen.findByRole('heading', {
      name: en['cowatch.create.done.title'],
    })
    expect(inDialog().getByText(/^Attack on Titan · /)).toBeInTheDocument()
  })

  it('복원한 작품명은 표시 언어를 ko로 바꾸면 요청 없이 한국어로 바뀐다', async () => {
    givenReadyExtension()
    writeDraft({})
    await openCreate({ language: 'en' })
    await createDialog()
    const input = inDialog().getByRole('combobox', {
      name: en['cowatch.create.anime.label'],
    })
    expect(input).toHaveTextContent('Attack on Titan')
    const before = requests.length

    await act(async () => {
      await i18n.changeLanguage('ko')
    })

    expect(animeInput()).toHaveTextContent('진격의 거인')
    expect(
      requests
        .slice(before)
        .filter(({ url }) => url.pathname.startsWith('/v1/cowatch/titles')),
    ).toHaveLength(0)
  })
})

describe('방 만들기 — 모달 자리', () => {
  it('로비의 방 만들기로 연 모달을 X로 닫으면 한 칸 뒤 로비이고 입력값을 지운다', async () => {
    givenReadyExtension()
    const { user, router } = await openCreate({ path: '/cowatch' })
    await screen.findAllByRole('article')
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    await createDialog()
    expect(router.state.location.searchStr).toBe(`?create=1`)
    const indexWithModal = router.history.location.state.__TSR_index
    await replaceText(user, titleInput(), '지울 제목')

    await user.click(screen.getByRole('button', { name: ko['common.close'] }))

    await waitFor(() => expect(router.state.location.searchStr).toBe(''))
    // 뒤로 가기로 닫혔다 — 기록이 한 칸 줄었다.
    expect(router.history.location.state.__TSR_index).toBe(indexWithModal - 1)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(readDraft()).toBeNull()
  })

  it('브라우저 뒤로 가기로 닫으면 입력값이 남아 다시 열면 복원된다', async () => {
    givenReadyExtension()
    const { user, router } = await openCreate({ path: '/cowatch' })
    await screen.findAllByRole('article')
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    await createDialog()
    await replaceText(user, titleInput(), '남을 제목')

    act(() => router.history.back())

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    await createDialog()
    expect(titleInput()).toHaveValue('남을 제목')
  })

  it.each([
    ['create=2', '/cowatch?create=2'],
    ['create=abc', '/cowatch?create=abc'],
  ])('%s 주소는 만들기 모달이 없고 로비는 정상이다', async (_label, path) => {
    await openCreate({ path })

    expect((await screen.findAllByRole('article')).length).toBeGreaterThan(0)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('로비 조건을 둔 채 만들기 모달을 열면 주소에 조건이 남고 로비를 다시 받거나 스크롤하지 않는다', async () => {
    givenReadyExtension()
    const scrollSpy = vi.spyOn(window, 'scrollTo')
    const { user, router } = await openCreate({
      path: '/cowatch?visibility=public&sort=created_at_desc',
    })
    await screen.findAllByRole('article')
    const lobbyBefore = requests.filter(({ url }) =>
      url.pathname.endsWith('/v1/visitors/rooms'),
    ).length
    scrollSpy.mockClear()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    await createDialog()

    expect(router.state.location.searchStr).toBe(
      `?visibility=public&sort=created_at_desc&create=1`,
    )
    expect(
      requests.filter(({ url }) => url.pathname.endsWith('/v1/visitors/rooms'))
        .length,
    ).toBe(lobbyBefore)
    expect(scrollSpy).not.toHaveBeenCalled()
  })

  it('상한 안내를 본 뒤 닫고, 그 방이 참여 목록에서 빠진 뒤 다시 열면 참여 목록을 다시 받고 안내가 없다', async () => {
    givenReadyExtension()
    const hosted = toMockSnapshot(firstMockRoom(), {
      isMember: true,
      isHost: true,
    })
    server.use(
      http.get('*/v1/participations', () =>
        HttpResponse.json({ items: [hosted] }),
      ),
    )
    const { user } = await openCreate({ path: '/cowatch' })
    await screen.findAllByRole('article')
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    expect(
      await within(await screen.findByRole('dialog')).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.create.limit'])
    await user.click(screen.getByRole('button', { name: ko['common.close'] }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    server.use(
      http.get('*/v1/participations', () => HttpResponse.json({ items: [] })),
    )
    const before = participationRequests().length

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )
    await createDialog()

    await waitFor(() => expect(participationRequests().length).toBe(before + 1))
    await waitFor(() =>
      expect(
        within(screen.getByRole('dialog')).queryByRole('alert'),
      ).not.toBeInTheDocument(),
    )
  })
})

describe('방 만들기 — 비회원·세션', () => {
  it('세션이 확정되기 전에는 모달·확장 확인·참여 목록 요청이 없고, 로그인으로 확정되면 모달이 열린다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    const refreshed = gate()
    server.use(
      http.post('*/auth/refresh', async () => {
        await refreshed.wait
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )
    await renderApp({ initialPath: '/cowatch?create=1' })

    // 재발급 응답 전 — 로비는 떴지만 세션은 미확정이다.
    await screen.findByRole('heading', { name: ko['cowatch.lobby.title'] })
    await waitFor(() =>
      expect(requests.some(({ url }) => url.pathname === '/auth/refresh')).toBe(
        true,
      ),
    )
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(sentOfType('ping')).toHaveLength(0)
    expect(participationRequests()).toHaveLength(0)

    act(() => refreshed.release())

    expect(await createDialog()).toBeInTheDocument()
    await waitFor(() => expect(participationRequests()).toHaveLength(1))
  })

  it('비회원이 만들기 모달 주소로 들어오면 로그인 창 없이 모달이 뜨고 참여 목록·프로필을 묻지 않는다', async () => {
    await openCreate({ signedIn: false })

    expect(
      await screen.findByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatchCreate.title']),
    ).not.toBeInTheDocument()
    expect(titleInput()).toHaveValue('')
    expect(participationRequests()).toHaveLength(0)
    expect(requests.some(({ url }) => url.pathname === '/v1/users/me')).toBe(
      false,
    )
  })

  it('비회원이 로비의 방 만들기를 누르면 로그인 창 없이 만들기 모달이 뜬다', async () => {
    const { user, router } = await openCreate({
      path: '/cowatch',
      signedIn: false,
    })
    await screen.findAllByRole('article')

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.lobby.create'] }),
    )

    expect(
      await screen.findByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
    expect(router.state.location.searchStr).toBe('?create=1')
    expect(
      screen.queryByText(ko['auth.login.cowatchCreate.title']),
    ).not.toBeInTheDocument()
  })

  it('비회원이 모달 안 방 만들기를 누르면 확장 확인보다 먼저 입력값을 보관하고 복귀 기록을 남긴 채 모달 위에 로그인 창을 띄운다', async () => {
    // 확장이 없다 — 회원이면 설치 안내로 갈 자리다.
    const { user, router } = await openCreate({ signedIn: false })
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await replaceText(user, titleInput(), '3기 정주행')

    await user.click(await submitButton())

    expect(
      await screen.findByText(ko['auth.login.cowatchCreate.title']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/cowatch')
    expect(
      JSON.parse(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY) ?? '{}',
      ).to,
    ).toBe('/cowatch?create=1')
    expect(readDraft()).toMatchObject({
      cowatchTitleId: A1,
      title: '3기 정주행',
    })
    expect(createRequests()).toHaveLength(0)
    expect(
      screen.getByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
  })

  it('로그인 창 부제의 비밀번호를 다시 입력하라는 문장은 비번방일 때만 붙는다', async () => {
    const { user } = await openCreate({ signedIn: false })
    await createDialog()

    await user.click(await submitButton())
    expect(
      await screen.findByText(ko['auth.login.cowatchCreate.subtitle']),
    ).toBeInTheDocument()
    await user.keyboard('{Escape}')
    await waitFor(() =>
      expect(
        screen.queryByText(ko['auth.login.cowatchCreate.subtitle']),
      ).not.toBeInTheDocument(),
    )

    await user.click(
      inDialog().getByRole('radio', {
        name: new RegExp(ko['cowatch.create.visibility.private']),
      }),
    )
    await user.click(await submitButton())

    expect(
      await screen.findByText(ko['auth.login.cowatchCreatePrivate.subtitle']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatchCreate.subtitle']),
    ).not.toBeInTheDocument()
  })

  it('로그인 창을 닫아도 만들기 모달과 입력값이 남고 복귀 기록은 지운다', async () => {
    const { user, router } = await openCreate({ signedIn: false })
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await replaceText(user, titleInput(), '3기 정주행')
    await user.click(await submitButton())
    await screen.findByText(ko['auth.login.cowatchCreate.title'])

    await user.keyboard('{Escape}')

    await waitFor(() =>
      expect(
        screen.queryByText(ko['auth.login.cowatchCreate.title']),
      ).not.toBeInTheDocument(),
    )
    expect(
      screen.getByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
    expect(titleInput()).toHaveValue('3기 정주행')
    expect(router.state.location.searchStr).toBe('?create=1')
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('로그인하고 돌아오면 모달과 입력값이 되살아나고 비밀번호만 비어 있다', async () => {
    givenReadyExtension()
    writeDraft({ visibility: 'PRIVATE' })
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({ v: 1, to: '/cowatch?create=1', savedAt: Date.now() }),
    )
    const { router } = await openCreate({ path: '/' })

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(
      await screen.findByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
    expect(titleInput()).toHaveValue('3기 정주행')
    expect(passwordInput()).toHaveValue('')
    expect(animeInput()).toHaveTextContent('진격의 거인')
  })

  it('착지에서 로그인이 확정되면 만들기 모달 주소로 교체 이동해 모달을 연다', async () => {
    givenReadyExtension()
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({ v: 1, to: '/cowatch?create=1', savedAt: Date.now() }),
    )
    const { router } = await openCreate({ path: '/' })

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.state.location.searchStr).toBe(`?create=1`)
    expect(
      await screen.findByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
  })

  it('참여 목록이 401이고 재발급이 거절되면 비회원 모달로 남고 로그인 창은 방 만들기를 누를 때 뜬다', async () => {
    givenReadyExtension()
    server.use(
      http.get('*/v1/participations', () => problem(401, 'unauthenticated')),
      http.post('*/auth/refresh', () =>
        requests.some(({ url }) => url.pathname === '/v1/participations')
          ? problem(401, 'refresh-rejected')
          : HttpResponse.json({ accessToken: 'mock-access-token' }),
      ),
    )
    const { user } = await openCreate()
    await waitFor(() => expect(participationRequests()).toHaveLength(1))
    await waitFor(() =>
      expect(
        requests.filter(({ url }) => url.pathname === '/auth/refresh'),
      ).toHaveLength(3),
    )

    expect(
      screen.getByRole('heading', { name: ko['cowatch.create.title'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatchCreate.title']),
    ).not.toBeInTheDocument()

    await user.click(await submitButton())

    expect(
      await screen.findByText(ko['auth.login.cowatchCreate.title']),
    ).toBeInTheDocument()
  })
})

describe('방 만들기 — 작품 칸', () => {
  /**
   * 목록(팝오버) 밖, 작품 칸 아래에 그 글이 있는 요소 — jsdom은 닫힌 팝오버도 문서에 두므로 목록 안의
   * 태그·안내와 가른다.
   */
  function belowField(text: string) {
    return inDialog()
      .queryAllByText(text)
      .filter((element) => element.closest('[popover]') === null)
  }

  it('작품 검색 입력은 101자를 쳐도 100자에서 멈추고 300ms 뒤 100자 검색어로 한 번 요청하며 거절되지 않는다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await user.click(animeInput())
    await animeOptions()
    const typer = useFakeTimersForTyping()

    await typer.type(animeSearch(), '가'.repeat(101))
    await act(() => vi.advanceTimersByTimeAsync(300))

    expect(animeSearch()).toHaveValue('가'.repeat(100))
    await vi.waitFor(() =>
      expect(
        titleSearches().filter((search) =>
          search.url.searchParams.has('query'),
        ),
      ).toHaveLength(1),
    )
    expect(
      titleSearches()
        .find((search) => search.url.searchParams.has('query'))
        ?.url.searchParams.get('query'),
    ).toBe('가'.repeat(100))
    expect(
      await inDialog().findByText(ko['cowatch.create.anime.empty']),
    ).toBeInTheDocument()
    expect(
      inDialog().queryByText(ko['cowatch.create.anime.error']),
    ).not.toBeInTheDocument()
  })

  it.each([
    ['101자', 'a'.repeat(101), 'a'.repeat(100)],
    ['이모지 60개', '😀'.repeat(60), '😀'.repeat(50)],
  ])(
    '작품 검색 입력에 %s를 붙여 넣으면 UTF-16 100 단위까지만 들어가고 그 검색어로 한 번 요청하며 거절되지 않는다',
    async (_label, pasted, kept) => {
      givenReadyExtension()
      const { user } = await openCreate()
      await createDialog()
      await user.click(animeInput())
      await animeOptions()
      const queried = () =>
        titleSearches().filter((search) => search.url.searchParams.has('query'))

      await user.click(animeSearch())
      await user.paste(pasted)

      expect(animeSearch()).toHaveValue(kept)
      await waitFor(() => expect(queried()).toHaveLength(1))
      expect(queried()[0]?.url.searchParams.get('query')).toBe(kept)
      expect(
        await inDialog().findByText(ko['cowatch.create.anime.empty']),
      ).toBeInTheDocument()
    },
  )

  it('가이드 있는 작품을 고르면 작품 칸 아래 「가이드 있음」과 가이드 기능 안내가 있고, 가이드 없는 작품이면 아래 줄이 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^진격의 거인/)

    expect(belowField(ko['cowatch.create.anime.guide'])).toHaveLength(1)
    expect(belowField(ko['cowatch.create.anime.guideHint'])).toHaveLength(1)

    await pickAnime(user, /^예시 작품/)

    expect(belowField(ko['cowatch.create.anime.guide'])).toHaveLength(0)
    expect(belowField(ko['cowatch.create.anime.noGuide'])).toHaveLength(0)
    expect(belowField(ko['cowatch.create.anime.guideHint'])).toHaveLength(0)
  })

  it('작품 칸을 열면 맨 위 검색 입력에 포커스가 가고 맨 아래에 지원 작품 안내 두 줄이 있으며, 닫힌 칸 아래에는 안내가 없다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    expect(animeInput()).toHaveAttribute('aria-expanded', 'false')
    expect(belowField(ko['cowatch.create.anime.notice'])).toHaveLength(0)
    expect(belowField(ko['cowatch.create.anime.noticeRequest'])).toHaveLength(0)

    await user.click(animeInput())
    await animeOptions()

    await waitFor(() => expect(animeSearch()).toHaveFocus())
    expect(animeSearch()).toHaveAttribute(
      'placeholder',
      ko['cowatch.create.anime.placeholder'],
    )
    const notice = inDialog().getByText(ko['cowatch.create.anime.notice'])
    const request = inDialog().getByText(
      ko['cowatch.create.anime.noticeRequest'],
    )
    const listbox = inDialog().getByRole('listbox')
    expect(
      listbox.compareDocumentPosition(notice) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      notice.compareDocumentPosition(request) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  })
})

describe('방 만들기 — 범위 칸', () => {
  function withSeasonThree() {
    const base = titleDetail(A1)
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: [
            ...base.seasons,
            {
              number: 3,
              episodes: [1, 2].map((number) => ({
                ...firstEpisode(base),
                cowatchEpisodeId: 5000 + number,
                number,
              })),
            },
          ],
        }),
      ),
    )
  }

  it('작품을 고르면 네 칸이 시작 시즌·시작 회차·끝 시즌·끝 회차이고, 고를 수 있는 첫 회차부터 끝 회차까지로 찬다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^진격의 거인/)

    expect(startSeasonSelect()).toHaveTextContent(seasonName(2))
    expect(endSeasonSelect()).toHaveTextContent(seasonName(2))
    expect(startSelect()).toHaveTextContent(ep(1))
    expect(endSelect()).toHaveTextContent(ep(12))
  })

  it('시작 시즌을 바꾸면 시작 회차 칸이 비고 시작 회차 목록은 그 시즌 회차뿐이다', async () => {
    givenReadyExtension()
    withSeasonThree()
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await pickEpisode(user, startSelect(), ep(3))

    await pickEpisode(user, startSeasonSelect(), seasonName(3))

    expect(startSeasonSelect()).toHaveTextContent(seasonName(3))
    expect(startSelect().textContent).toBe('')
    const options = await episodeOptions(user, startSelect())
    expect(options.map((option) => option.textContent)).toStrictEqual([
      ep(1),
      ep(2),
    ])
  })

  it('남은 입력값의 시작·끝 회차로 시즌 칸과 회차 칸을 함께 복원한다', async () => {
    givenReadyExtension()
    writeDraft({ startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4130 })
    await openCreate()
    await createDialog()

    await waitFor(() => expect(startSelect()).toHaveTextContent(ep(1)))
    expect(endSelect()).toHaveTextContent(ep(4))
    expect(startSeasonSelect()).toHaveTextContent(seasonName(2))
    expect(endSeasonSelect()).toHaveTextContent(seasonName(2))
  })

  it.each([
    [
      'en' as Language,
      [
        en['cowatch.create.range.from'],
        en['cowatch.create.range.startSeason'],
        en['cowatch.create.range.startEpisode'],
        en['cowatch.create.range.to'],
        en['cowatch.create.range.endSeason'],
        en['cowatch.create.range.endEpisode'],
      ],
    ],
    [
      'ko' as Language,
      [
        ko['cowatch.create.range.startSeason'],
        ko['cowatch.create.range.startEpisode'],
        ko['cowatch.create.range.from'],
        ko['cowatch.create.range.endSeason'],
        ko['cowatch.create.range.endEpisode'],
        ko['cowatch.create.range.to'],
      ],
    ],
  ])(
    '표시 언어가 %s면 보는 범위 줄의 순서가 그 언어 어순이다',
    async (language, order) => {
      givenReadyExtension()
      await openCreate({ language })
      const dialog = await createDialog()
      const bundle = language === 'en' ? en : ko
      const joiner = within(dialog).getByText(
        bundle['cowatch.create.range.from'],
      )
      const row = joiner.parentElement
      if (row === null) throw new Error('범위 줄이 없다')

      const tokens = [...row.children]
        .filter((child) => !child.hasAttribute('popover'))
        .map(
          (child) =>
            child
              .querySelector('[role="combobox"]')
              ?.getAttribute('aria-label') ??
            child.getAttribute('aria-label') ??
            child.textContent,
        )

      expect(tokens).toStrictEqual(order)
    },
  )
})

describe('방 만들기 — 기본값', () => {
  /** 시즌 1 1~12화(6001~6012)를 앞에 더하고, A1의 시즌 2는 11·12화 링크를 없앤다. */
  function withSeasonOneAndMissingTail() {
    const base = titleDetail(A1)
    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: [
            {
              number: 1,
              episodes: Array.from({ length: 12 }, (_, index) => ({
                ...firstEpisode(base),
                cowatchEpisodeId: 6001 + index,
                number: index + 1,
              })),
            },
            ...base.seasons.map((season) => ({
              ...season,
              episodes: season.episodes.map((episode) =>
                episode.number >= 11 ? { ...episode, ...NO_LINK } : episode,
              ),
            })),
          ],
        }),
      ),
    )
  }

  it('작품을 고르면 가장 앞 시즌 첫 회차부터 링크가 있는 가장 뒤 회차까지로 차고, 그대로 만들면 그 범위와 기본 제목을 보낸다', async () => {
    givenReadyExtension()
    withSeasonOneAndMissingTail()
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^진격의 거인/)

    expect(startSeasonSelect()).toHaveTextContent(seasonName(1))
    expect(startSelect()).toHaveTextContent(ep(1))
    expect(endSeasonSelect()).toHaveTextContent(seasonName(2))
    expect(endSelect()).toHaveTextContent(ep(10))
    await waitFor(async () => expect(await submitButton()).toBeEnabled())

    await user.click(await submitButton())

    await waitFor(() => expect(createRequests()).toHaveLength(1))
    expect(await lastCreateBody()).toMatchObject({
      title: DEFAULT_TITLE,
      episodeRange: { startCowatchEpisodeId: 6001, endCowatchEpisodeId: 4136 },
    })
  })

  it('끝 시즌을 바꾸면 끝 회차 칸은 비고 다시 채우지 않으며 시작은 그대로다', async () => {
    givenReadyExtension()
    withSeasonOneAndMissingTail()
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)

    await pickEpisode(user, endSeasonSelect(), seasonName(1))

    expect(endSelect().textContent).toBe('')
    expect(startSelect()).toHaveTextContent(ep(1))
    expect(await submitButton()).toBeDisabled()
  })

  it('예시 작품은 링크 없는 2화를 범위 안에 두고 1화~3화이고, 링크 있는 회차가 없는 작품은 시즌·회차 칸이 모두 빈다', async () => {
    givenReadyExtension()
    const base = titleDetail(A1)
    const { user } = await openCreate()
    await createDialog()

    await pickAnime(user, /^예시 작품/)

    expect(startSelect()).toHaveTextContent(ep(1))
    expect(endSelect()).toHaveTextContent(ep(3))

    server.use(
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: base.seasons.map((season) => ({
            ...season,
            episodes: season.episodes.map((episode) => ({
              ...episode,
              ...NO_LINK,
            })),
          })),
        }),
      ),
    )
    await user.click(animeInput())
    await user.click(
      await screen.findByRole('option', { name: /^진격의 거인/ }),
    )

    await waitFor(() => expect(startSeasonSelect().textContent).toBe(''))
    expect(startSelect().textContent).toBe('')
    expect(endSeasonSelect().textContent).toBe('')
    expect(endSelect().textContent).toBe('')
    expect(await submitButton()).toBeDisabled()
  })

  it('작품만 심은 보관본으로 열면 범위와 방 제목이 기본값이다', async () => {
    givenReadyExtension()
    writeDraft({
      startCowatchEpisodeId: null,
      endCowatchEpisodeId: null,
      title: '',
    })
    await openCreate()
    await createDialog()

    await waitFor(() => expect(startSelect()).toHaveTextContent(ep(1)))
    expect(endSelect()).toHaveTextContent(ep(12))
    await waitFor(() => expect(titleInput()).toHaveValue(DEFAULT_TITLE))
  })

  it('모달을 열면 방 제목이 닉네임의 방이고, 기본 제목·기본 범위는 보관하지 않으며 고른 회차는 보관한다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()

    await waitFor(() => expect(titleInput()).toHaveValue(DEFAULT_TITLE))
    await pickAnime(user, /^진격의 거인/)
    await waitFor(() =>
      expect(readDraft()).toMatchObject({ cowatchTitleId: A1 }),
    )
    expect(readDraft()).toMatchObject({
      title: '',
      startCowatchEpisodeId: null,
      endCowatchEpisodeId: null,
    })

    await pickEpisode(user, endSelect(), ep(5))

    expect(readDraft()).toMatchObject({
      startCowatchEpisodeId: null,
      endCowatchEpisodeId: 4131,
    })
  })

  it('범위를 고른 뒤 같은 작품을 다시 고르면 고른 범위가 그대로다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await pickEpisode(user, startSelect(), ep(3))
    await pickEpisode(user, endSelect(), ep(5))

    await pickAnime(user, /^진격의 거인/)

    expect(startSelect()).toHaveTextContent(ep(3))
    expect(endSelect()).toHaveTextContent(ep(5))
  })

  it('기본 범위 그대로 만들다 범위 거절 422를 받고 다시 받은 상세에서 끝 회차 링크가 사라졌으면 끝 회차 칸이 비고 막힌다', async () => {
    givenReadyExtension()
    const base = titleDetail(A1)
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)
    await waitFor(async () => expect(await submitButton()).toBeEnabled())
    server.use(
      http.post('*/v1/rooms', () => problem(422, 'episode-range-invalid')),
      http.get(`*/v1/cowatch/titles/${A1}`, () =>
        HttpResponse.json({
          ...base,
          seasons: base.seasons.map((season) => ({
            ...season,
            episodes: season.episodes.map((episode) =>
              episode.cowatchEpisodeId === 4138
                ? { ...episode, ...NO_LINK }
                : episode,
            ),
          })),
        }),
      ),
    )

    await user.click(await submitButton())

    await waitFor(() => expect(endSelect().textContent).toBe(''))
    expect(startSelect()).toHaveTextContent(ep(1))
    expect(await submitButton()).toBeDisabled()
    expect(createRequests()).toHaveLength(1)
  })

  it("영어 화면은 닉네임 뒤에 's room을 붙인다", async () => {
    givenReadyExtension()
    await openCreate({ language: 'en' })
    await createDialog()

    await waitFor(() =>
      expect(
        screen.getByLabelText(en['cowatch.create.roomTitle.label']),
      ).toHaveValue("meowing's room"),
    )
  })

  it('제목을 지우면 빈 칸 그대로이고, 그대로 새로고침해 다시 열면 기본 제목이다', async () => {
    givenReadyExtension()
    const { user } = await openCreate()
    await createDialog()
    await waitFor(() => expect(titleInput()).toHaveValue(DEFAULT_TITLE))

    await user.clear(titleInput())
    await pickAnime(user, /^진격의 거인/)

    expect(titleInput()).toHaveValue('')
    expect(await submitButton()).toBeDisabled()

    // 새로고침.
    await openCreate()
    await waitFor(() =>
      expect(
        screen.getAllByLabelText(ko['cowatch.create.roomTitle.label']).at(-1),
      ).toHaveValue(DEFAULT_TITLE),
    )
  })

  it('닉네임이 비어 있으면 방 제목은 빈 칸이다', async () => {
    givenReadyExtension()
    server.use(http.get('*/v1/users/me', () => profileWithNickname('')))
    const { user } = await openCreate()
    await createDialog()
    await pickAnime(user, /^진격의 거인/)

    expect(titleInput()).toHaveValue('')
  })

  it('프로필이 모달을 연 뒤에 오면 온 때 기본 제목을 채운다', async () => {
    givenReadyExtension()
    const profile = gate()
    server.use(
      http.get('*/v1/users/me', async () => {
        await profile.wait
        return profileWithNickname('meowing')
      }),
    )
    await openCreate()
    await createDialog()

    expect(titleInput()).toHaveValue('')

    act(() => profile.release())

    await waitFor(() => expect(titleInput()).toHaveValue(DEFAULT_TITLE))
  })
})
