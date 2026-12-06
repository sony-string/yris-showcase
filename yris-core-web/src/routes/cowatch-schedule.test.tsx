import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { SCHEDULE_WIDE_QUERY } from '@/components/cowatch/schedule/ScheduleBoard'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 편성표 모달 — `/cowatch?schedule=1`.
 *
 * 시계는 수요일 15:00(KST, 2026-10-28)에 고정한다(날짜만 가짜, 시간은 흐른다). 편성표 목은 그 시각 기준이다:
 * LIVE(14:49~15:15, 1화 · 민우, R1)·입장 가능(15:40~17:24, 3~6화 · 소라), 월 21:00·화 22:30(끝남), 수 20:00~20:52
 * (3~4화 · 운영 편성), 목 21:00~22:44(5~8화 · 유나), 토 19:30, 일 23:30. 작품은 진격의 거인(시즌 2 1~12화 = 회차
 * 4127~4138, 한 화 26분)이다. 넓은 폭(주간 표)이 기본이다. 블록의 시각은 화면에 쓰지 않고 읽기 도구에만 남는다.
 */

type User = ReturnType<typeof userEvent.setup>

/** 수 15:00 KST. */
const NOW = new Date('2026-10-28T06:00:00Z')

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: NOW, shouldAdvanceTime: true })
  setMatchingMediaQueries([SCHEDULE_WIDE_QUERY])
})

afterEach(() => {
  vi.useRealTimers()
})

function problem(status: number, type: string) {
  return HttpResponse.json(
    { type, title: type, status, detail: type },
    { status },
  )
}

/** 편성표 조회를 고정한다 — 돌려준 함수는 지금까지 조회한 횟수다. */
function givenSchedule(schedule: WeekSchedule = buildMockWeekSchedule(NOW)) {
  let reads = 0
  server.use(
    http.get('*/v1/schedule', () => {
      reads += 1
      return HttpResponse.json(schedule)
    }),
  )
  return () => reads
}

async function openSchedule({
  path = '/cowatch?schedule=1',
  signedIn = true,
} = {}) {
  setMockSignedIn(signedIn)
  const rendered = await renderApp({ initialPath: path })
  return { ...rendered, user: userEvent.setup() }
}

function scheduleDialog() {
  return screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })
}

function inDialog() {
  return within(screen.getByRole('dialog'))
}

/** 빈 칸을 눌러 폼을 연다. */
async function pickCell(user: User, name: string) {
  await user.click(await inDialog().findByRole('button', { name }))
  await inDialog().findByRole('heading', {
    name: ko['cowatch.schedule.form.title'],
  })
}

async function pickAnime(user: User) {
  await user.click(
    inDialog().getByRole('combobox', {
      name: ko['cowatch.create.anime.label'],
    }),
  )
  await user.click(await screen.findByRole('option', { name: /^진격의 거인/ }))
  // A1에 TVING 링크도 붙어 작품만 고르면 OTT가 안 골라진다 — 「넷플릭스」 카드를 누른다(SPEC-FDH-409-web §4, SC-1 예외).
  const netflix = inDialog().getByRole('radio', {
    name: ko['cowatch.ott.NETFLIX'],
  })
  await waitFor(() => expect(netflix).toBeEnabled())
  await user.click(netflix)
  await waitFor(() =>
    expect(
      inDialog().getByRole('combobox', {
        name: ko['cowatch.create.range.startEpisode'],
      }),
    ).toBeEnabled(),
  )
}

async function pickEndEpisode(user: User, name: string) {
  const select = inDialog().getByRole('combobox', {
    name: ko['cowatch.create.range.endEpisode'],
  })
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('목록이 열리지 않았다')
  await user.click(within(listbox).getByRole('option', { name }))
}

function submitButton() {
  return inDialog().getByRole('button', {
    name: ko['cowatch.schedule.form.submit'],
  })
}

describe('편성표 — 보기', () => {
  it('편성표 버튼을 누르면 이번 주 편성표가 열린다', async () => {
    givenSchedule()
    const { user, router } = await openSchedule({ path: '/cowatch' })

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.schedule.open'] }),
    )

    const dialog = await scheduleDialog()
    expect(router.state.location.search).toMatchObject({ schedule: 1 })
    expect(
      await within(dialog).findByText('10/26 월 – 11/1 일'),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('수 10/28')).toHaveAttribute(
      'aria-current',
      'date',
    )
    expect(within(dialog).getByText('20:00~20:52')).toBeInTheDocument()
    expect(within(dialog).getByText('3~4화 · 운영 편성')).toBeInTheDocument()
    expect(within(dialog).getByText('21:00~22:44')).toBeInTheDocument()
    expect(within(dialog).getByText('5~8화 · 유나')).toBeInTheDocument()
    expect(
      within(dialog).getByText(ko['cowatch.schedule.gridHint']),
    ).toBeInTheDocument()
  })

  it('방이 열린 편성에는 LIVE·입장 가능 표시가 붙는다', async () => {
    givenSchedule()
    await openSchedule()
    const dialog = await scheduleDialog()

    expect(
      await within(dialog).findByRole('button', {
        name: /진격의 거인.*LIVE.*1화 · 민우/,
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', {
        name: new RegExp(
          `진격의 거인.*${ko['cowatch.schedule.slot.open']}.*3~6화 · 소라`,
        ),
      }),
    ).toBeInTheDocument()
  })

  it('좁은 폭에서는 요일 탭으로 하루씩 보고, 처음에는 오늘이다', async () => {
    setMatchingMediaQueries([])
    givenSchedule()
    const { user } = await openSchedule()

    const dialog = await scheduleDialog()
    expect(await within(dialog).findByText('20:00~20:52')).toBeInTheDocument()
    expect(within(dialog).queryByText('5~8화 · 유나')).not.toBeInTheDocument()
    expect(
      within(dialog).getByRole('button', { name: '수 10/28' }),
    ).toHaveAttribute('aria-pressed', 'true')
    expect(
      within(dialog).getByText(ko['cowatch.schedule.gridHintShort']),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByText(ko['cowatch.schedule.gridHint']),
    ).not.toBeInTheDocument()

    const thursday = within(dialog).getByRole('button', { name: '목 10/29' })
    expect(thursday).toHaveTextContent('29')
    await user.click(thursday)

    expect(thursday).toHaveAttribute('aria-pressed', 'true')
    expect(within(dialog).getByText('5~8화 · 유나')).toBeInTheDocument()
    expect(within(dialog).queryByText('20:00~20:52')).not.toBeInTheDocument()
  })

  it('좁은 폭의 일요일 탭은 날짜 숫자 「1」을 보인다', async () => {
    setMatchingMediaQueries([])
    givenSchedule()
    await openSchedule()
    const dialog = await scheduleDialog()

    expect(
      await within(dialog).findByRole('button', { name: '일 11/1' }),
    ).toHaveTextContent(/^일1$/)
  })

  it('이어진 방이 끝나 예정으로 돌아간 편성은 LIVE 표시 없이 보이고 누를 수 없다', async () => {
    // 계약: 빈 방 등 다른 이유로 끝난 방은 끝 시각 전이면 SCHEDULED·이어진 방 없음(봇이 다시 열 수 있다).
    const schedule = buildMockWeekSchedule(NOW)
    givenSchedule({
      ...schedule,
      slots: schedule.slots.map((slot) =>
        slot.status === 'LIVE'
          ? { ...slot, status: 'SCHEDULED', roomId: null }
          : slot,
      ),
    })
    await openSchedule()
    const dialog = await scheduleDialog()

    expect(await within(dialog).findByText('20:00~20:52')).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('button', { name: /LIVE/ }),
    ).not.toBeInTheDocument()
    expect(within(dialog).queryByText(ko['cowatch.room.live'])).toBeNull()
  })

  it('LIVE 편성을 누르면 그 방 주소로 간다', async () => {
    givenSchedule()
    const { user, router } = await openSchedule()
    const dialog = await scheduleDialog()

    await user.click(
      await within(dialog).findByRole('button', { name: /진격의 거인.*LIVE/ }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
      ),
    )
  })
})

describe('편성표 — 작품 그림', () => {
  /** 블록 둘째 줄(회차 · 편성한 사람)의 부모가 블록이다. */
  async function blockOf(meta: string): Promise<HTMLElement> {
    const block = (await inDialog().findByText(meta)).parentElement
    if (block === null) throw new Error(`「${meta}」 블록이 없다`)
    return block
  }

  it('작품 그림이 있는 편성 블록은 그림 위에 작품 색을 덮고, 그림이 없는 블록은 단색이다', async () => {
    givenSchedule()
    await openSchedule()
    await scheduleDialog()

    // 진격의 거인(17 → 2번 색)은 목록용 커버가 있다.
    const withArt = await blockOf('3~4화 · 운영 편성')
    const image = withArt.querySelector('img')
    expect(image).toHaveAttribute('src', '/covers/101.svg')
    expect(image).toHaveAttribute('alt', '')
    expect(image?.nextElementSibling).toHaveClass('bg-schedule-2', 'opacity-80')
    expect(withArt).toHaveClass('bg-schedule-2')
    // 예시 작품(23 → 8번 색)은 커버·배너가 없다.
    const solid = await blockOf('1화 · 하루')
    expect(solid).toHaveClass('bg-schedule-8')
    expect(solid.querySelector('img')).toBeNull()
  })

  it('작품 그림을 불러오지 못하면 블록은 그림 없는 단색으로 돌아간다', async () => {
    givenSchedule()
    await openSchedule()
    await scheduleDialog()
    const block = await blockOf('3~4화 · 운영 편성')
    const image = block.querySelector('img')
    if (image === null) throw new Error('작품 그림이 없다')

    fireEvent.error(image)

    expect(block.querySelector('img')).toBeNull()
    expect(block).toHaveClass('bg-schedule-2')
    expect(block).toHaveTextContent('진격의 거인')
  })
})

describe('편성표 — 편성하기', () => {
  it('회원이 + (편성하기)를 누르면 빈 칸을 누르라는 안내가 뜬다', async () => {
    givenSchedule()
    const { user } = await openSchedule()
    const dialog = await scheduleDialog()

    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.schedule.add'] }),
    )

    expect(
      await within(dialog).findByText(ko['cowatch.schedule.addHint']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatchSchedule.title']),
    ).not.toBeInTheDocument()
  })

  it('비회원이 + (편성하기)를 누르면 편성 로그인 창이 뜬다', async () => {
    givenSchedule()
    const { user } = await openSchedule({ path: '/cowatch', signedIn: false })
    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.schedule.open'] }),
    )
    const dialog = await scheduleDialog()

    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.schedule.add'] }),
    )

    expect(
      await screen.findByText(ko['auth.login.cowatchSchedule.title']),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['auth.login.cowatchSchedule.subtitle']),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByText(ko['cowatch.schedule.addHint']),
    ).not.toBeInTheDocument()
  })

  it('비회원이 빈 칸을 누르면 로그인 창이 뜬다', async () => {
    givenSchedule()
    const { user } = await openSchedule({ path: '/cowatch', signedIn: false })
    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.schedule.open'] }),
    )
    const dialog = await scheduleDialog()

    await user.click(
      await within(dialog).findByRole('button', {
        name: '목 10/29 13:00 편성하기',
      }),
    )

    expect(
      await screen.findByText(ko['auth.login.cowatchSchedule.title']),
    ).toBeInTheDocument()
    expect(
      JSON.parse(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY) ?? '{}',
      ).to,
    ).toBe('/cowatch?schedule=1')
    expect(
      screen.queryByRole('heading', {
        name: ko['cowatch.schedule.form.title'],
      }),
    ).not.toBeInTheDocument()
  })

  it('지난 시각·5분 안 칸은 누를 수 없다', async () => {
    // 수 15:25 — 15:30 칸은 정확히 5분 남아 막히고 16:00 칸부터 된다. 방이 이어진 편성은 빼 둔다.
    const now = new Date('2026-10-28T06:25:00Z')
    vi.setSystemTime(now)
    const week = buildMockWeekSchedule(now)
    givenSchedule({
      ...week,
      slots: week.slots.filter((slot) => slot.roomId === null),
    })
    await openSchedule()
    const dialog = await scheduleDialog()

    expect(
      await within(dialog).findByRole('button', {
        name: '수 10/28 16:00 편성하기',
      }),
    ).toBeInTheDocument()
    for (const name of [
      '수 10/28 15:30 편성하기',
      '수 10/28 15:00 편성하기',
      '화 10/27 21:00 편성하기',
    ]) {
      expect(
        within(dialog).queryByRole('button', { name }),
      ).not.toBeInTheDocument()
    }
  })

  it('시작까지 5분 넘게 남은 칸은 누를 수 있다', async () => {
    // 수 15:24 — 15:30 칸은 6분 남아 편성할 수 있다(옛 20분 규칙이면 막혔다).
    const now = new Date('2026-10-28T06:24:00Z')
    vi.setSystemTime(now)
    const week = buildMockWeekSchedule(now)
    givenSchedule({
      ...week,
      slots: week.slots.filter((slot) => slot.roomId === null),
    })
    await openSchedule()
    const dialog = await scheduleDialog()

    expect(
      await within(dialog).findByRole('button', {
        name: '수 10/28 15:30 편성하기',
      }),
    ).toBeInTheDocument()
  })

  it('회원이 빈 칸을 누르고 작품·회차를 골라 편성하면 편성표에 새 편성이 보인다', async () => {
    const week = buildMockWeekSchedule(NOW)
    const template = week.slots[0]
    if (template === undefined) throw new Error('편성표 목이 비었다')
    let slots: ScheduleSlot[] = week.slots
    const bodies: unknown[] = []
    server.use(
      http.get('*/v1/schedule', () => HttpResponse.json({ ...week, slots })),
      http.post('*/v1/schedule/slots', async ({ request }) => {
        bodies.push(await request.json())
        const created: ScheduleSlot = {
          ...template,
          slotId: 'created',
          startsAt: '2026-10-29T04:00:00Z',
          endsAt: '2026-10-29T04:26:00Z',
          episodeRange: {
            start: { cowatchEpisodeId: 4127, season: 2, episode: 1 },
            end: { cowatchEpisodeId: 4127, season: 2, episode: 1 },
          },
          scheduledBy: {
            userId: 'u-meowing',
            nickname: 'meowing',
            nicknameCode: '184233',
          },
          status: 'SCHEDULED',
          roomId: null,
        }
        slots = [...slots, created]
        return HttpResponse.json(created)
      }),
    )
    const { user } = await openSchedule()
    await scheduleDialog()

    await pickCell(user, '목 10/29 13:00 편성하기')
    expect(inDialog().getByText('목 10/29 13:00 시작')).toBeInTheDocument()
    await pickAnime(user)
    // 기본 범위는 첫 회차 하나다 — 26분 뒤 끝난다.
    expect(
      await inDialog().findByText('목 10/29 13:00 시작 · 끝 13:26 예상'),
    ).toBeInTheDocument()
    await user.click(submitButton())

    const notice = await inDialog().findByText(ko['cowatch.schedule.created'])
    expect(notice).toHaveFocus()
    expect(bodies).toStrictEqual([
      {
        cowatchTitleId: 17,
        episodeRange: {
          startCowatchEpisodeId: 4127,
          endCowatchEpisodeId: 4127,
        },
        startsAt: '2026-10-29T13:00:00+09:00',
        provider: 'NETFLIX',
      },
    ])
    expect(inDialog().getByText('13:00~13:26')).toBeInTheDocument()
    expect(inDialog().getByText('1화 · meowing')).toBeInTheDocument()
  })

  it('작품을 고르면 그 작품 색의 미리보기에 회차와 시각 범위가 보인다', async () => {
    givenSchedule()
    const { user } = await openSchedule()
    await scheduleDialog()
    await pickCell(user, '목 10/29 13:00 편성하기')
    expect(inDialog().queryByText(/13:00~/)).not.toBeInTheDocument()

    await pickAnime(user)

    expect(await inDialog().findByText('1화 · 13:00~13:26')).toBeInTheDocument()
    await pickEndEpisode(user, '2화')
    expect(
      await inDialog().findByText('1~2화 · 13:00~13:52'),
    ).toBeInTheDocument()
  })

  it('작품을 고르면 미리보기 글자 왼쪽에 그 작품의 커버 썸네일이 보인다', async () => {
    givenSchedule()
    const { user } = await openSchedule()
    await scheduleDialog()
    await pickCell(user, '목 10/29 13:00 편성하기')

    await pickAnime(user)

    // 미리보기 = 썸네일 + 글자 두 줄 묶음. 둘째 줄의 묶음의 부모가 미리보기 블록이다.
    const meta = await inDialog().findByText('1화 · 13:00~13:26')
    const preview = meta.parentElement?.parentElement
    const thumb = preview?.querySelector('img')
    expect(thumb).toHaveAttribute('src', '/covers/101.svg')
    expect(thumb).toHaveAttribute('alt', '')
    expect(thumb).toHaveClass('aspect-video')
  })

  it.each([
    {
      type: 'slot-overlap',
      message: ko['cowatch.schedule.reject.slotOverlap'],
      isRefetched: true,
    },
    {
      type: 'slot-limit',
      message: ko['cowatch.schedule.reject.slotLimit'],
      isRefetched: false,
    },
  ])(
    '409 $type이면 그 거절 문구를 보이고 포커스를 옮긴다',
    async ({ type, message, isRefetched }) => {
      const reads = givenSchedule()
      server.use(http.post('*/v1/schedule/slots', () => problem(409, type)))
      const { user } = await openSchedule()
      await scheduleDialog()
      await pickCell(user, '목 10/29 13:00 편성하기')
      await pickAnime(user)
      const readsBefore = reads()

      await user.click(submitButton())

      const banner = await inDialog().findByText(message)
      expect(banner).toHaveFocus()
      if (isRefetched) {
        await waitFor(() => expect(reads()).toBeGreaterThan(readsBefore))
      } else {
        expect(reads()).toBe(readsBefore)
      }
    },
  )

  it('3시간을 넘는 범위는 편성하기가 막힌다', async () => {
    givenSchedule()
    const { user } = await openSchedule()
    await scheduleDialog()
    await pickCell(user, '목 10/29 13:00 편성하기')
    await pickAnime(user)
    expect(submitButton()).toBeEnabled()

    // 1~7화 = 182분
    await pickEndEpisode(user, '7화')

    expect(
      inDialog().getByText(ko['cowatch.schedule.form.overLimit']),
    ).toBeInTheDocument()
    expect(submitButton()).toBeDisabled()
  })

  it('다음 편성과 겹치는 범위는 편성하기가 막힌다', async () => {
    givenSchedule()
    const { user } = await openSchedule()
    await scheduleDialog()
    // 수 19:30 — 다음 편성은 20:00 운영 편성이다. 1화(19:56 끝)는 되고 2화까지(20:22 끝)는 겹친다.
    await pickCell(user, '수 10/28 19:30 편성하기')
    await pickAnime(user)
    expect(submitButton()).toBeEnabled()

    await pickEndEpisode(user, '2화')

    expect(
      inDialog().getByText('다음 편성(20:00)과 겹쳐요'),
    ).toBeInTheDocument()
    expect(submitButton()).toBeDisabled()
  })
})
