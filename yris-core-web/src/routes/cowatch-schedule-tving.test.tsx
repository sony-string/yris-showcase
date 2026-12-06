import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { setMockCowatchTitle } from '@/mocks/cowatch-catalog'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { SCHEDULE_WIDE_QUERY } from '@/components/cowatch/schedule/ScheduleBoard'
import { i18n } from '@/lib/i18n'
import type { ScheduleSlot, WeekSchedule } from '@/schemas/cowatch-schedule'
import { setMatchingMediaQueries } from '@/test/match-media'
import {
  J_ID,
  mapEpisodes,
  titleJ,
  withLinks,
} from '@/test/cowatch/tving-fixtures'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 회원 편성하기의 볼 OTT 칸과 편성표 블록 OTT(SPEC-FDH-409-web §4 케이스 52~57, SD-23).
 *
 * 시계는 수요일 15:00(KST, 2026-10-28)에 고정하고, 편성 칸은 목 21:00이다. 편성표는 빈 주로 덮어 그 칸이 비어 있다.
 */

type User = ReturnType<typeof userEvent.setup>

/** 수 15:00 KST. */
const NOW = new Date('2026-10-28T06:00:00Z')
const CELL = '목 10/29 21:00 편성하기'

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

function emptyWeek(): WeekSchedule {
  return { ...buildMockWeekSchedule(NOW), slots: [] }
}

/** 편성표 조회를 고정한다 — `slots()`가 그때의 편성이다. */
function givenSchedule(slots: () => ScheduleSlot[]) {
  server.use(
    http.get('*/v1/schedule', () =>
      HttpResponse.json({ ...emptyWeek(), slots: slots() }),
    ),
  )
}

function inDialog() {
  return within(screen.getByRole('dialog'))
}

/** 블록의 둘째 줄(회차 · 편성한 사람)의 부모가 블록이다. */
function blockOf(meta: HTMLElement): HTMLElement {
  const block = meta.parentElement
  if (block === null) throw new Error('블록이 없다')
  return block
}

/** 읽기 도구용 시각 글자(「21:00~23:00」)로 블록을 찾는다. */
function blockAt(time: string): HTMLElement {
  const block = inDialog().getByText(time).parentElement
  if (block === null) throw new Error(`${time} 블록이 없다`)
  return block
}

/** 블록 안 OTT 칩 글자 — 글자가 「넷플릭스」·「TVING」뿐인 칸(작품명·둘째 줄과 겹치지 않는다). */
function otts(block: HTMLElement): string[] {
  return Array.from(block.querySelectorAll('span'))
    .map((chip) => chip.textContent ?? '')
    .filter((text) => text === '넷플릭스' || text === 'TVING')
}

function ottCard(provider: 'NETFLIX' | 'TVING') {
  return inDialog().getByRole('radio', { name: ko[`cowatch.ott.${provider}`] })
}

function combobox(key: keyof typeof ko) {
  return inDialog().getByRole('combobox', { name: ko[key] })
}

function submitButton() {
  return inDialog().getByRole('button', {
    name: ko['cowatch.schedule.form.submit'],
  })
}

const ep = (episode: number) =>
  i18n.t('cowatch.create.range.episode', { episode })
const season = (number: number) =>
  i18n.t('cowatch.create.range.season', { season: number })

async function pick(user: User, select: HTMLElement, name: string) {
  await user.click(select)
  const listbox = document.getElementById(
    select.getAttribute('aria-controls') ?? '',
  )
  if (listbox === null) throw new Error('목록이 열리지 않았다')
  await user.click(within(listbox).getByRole('option', { name }))
}

/** 편성표를 열고 목 21:00 칸에서 주술회전(J)을 고른다. */
async function openFormWithJ() {
  setMockSignedIn(true)
  await renderApp({ initialPath: '/cowatch?schedule=1' })
  const user = userEvent.setup()
  await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })
  await user.click(await inDialog().findByRole('button', { name: CELL }))
  await inDialog().findByRole('heading', {
    name: ko['cowatch.schedule.form.title'],
  })
  await user.click(combobox('cowatch.create.anime.label'))
  await user.click(await screen.findByRole('option', { name: /^주술회전/ }))
  await waitFor(() => expect(ottCard('TVING')).toBeEnabled())
  return user
}

/** TVING을 고르고 시즌 2 1~5화로 둔다. */
async function pickTvingSeasonTwo(user: User) {
  await user.click(ottCard('TVING'))
  await pick(user, combobox('cowatch.create.range.startSeason'), season(2))
  await pick(user, combobox('cowatch.create.range.startEpisode'), ep(1))
  await pick(user, combobox('cowatch.create.range.endEpisode'), ep(5))
}

describe('회원 편성하기 — 볼 OTT', () => {
  // 케이스 52
  it('편성하기에서 두 OTT 작품을 고르면 카드 두 장이 안 골라지고 범위 칸이 꺼지며 「편성하기」가 꺼진다', async () => {
    setMockCowatchTitle(titleJ())
    givenSchedule(() => [])
    await openFormWithJ()

    expect(ottCard('NETFLIX')).not.toBeChecked()
    expect(ottCard('TVING')).not.toBeChecked()
    expect(combobox('cowatch.create.range.startEpisode')).toBeDisabled()
    expect(combobox('cowatch.create.range.endEpisode')).toBeDisabled()
    expect(submitButton()).toBeDisabled()
  })

  // 케이스 53
  it('TVING을 고르면 기본 범위는 5001 하나이고 그 OTT 링크 길이로 머리에 「끝 21:24 예상」이다', async () => {
    setMockCowatchTitle(titleJ())
    givenSchedule(() => [])
    const user = await openFormWithJ()

    await user.click(ottCard('TVING'))

    expect(
      await inDialog().findByText('목 10/29 21:00 시작 · 끝 21:24 예상'),
    ).toBeInTheDocument()
    expect(combobox('cowatch.create.range.startEpisode')).toHaveTextContent(
      ep(1),
    )
    expect(combobox('cowatch.create.range.endEpisode')).toHaveTextContent(ep(1))
  })

  // 케이스 54
  it('넷플릭스를 고르면 기본 범위 5001에 「끝 21:26 예상」이다', async () => {
    setMockCowatchTitle(titleJ())
    givenSchedule(() => [])
    const user = await openFormWithJ()

    await user.click(ottCard('NETFLIX'))

    expect(
      await inDialog().findByText('목 10/29 21:00 시작 · 끝 21:26 예상'),
    ).toBeInTheDocument()
  })

  // 케이스 55
  it('TVING 시즌 2 1~5화면 「끝 22:59 예상」이고, 본문에 provider TVING·5101~5105를 담아 편성표에 새 블록이 생긴다', async () => {
    setMockCowatchTitle(titleJ())
    let slots: ScheduleSlot[] = []
    const bodies: unknown[] = []
    const [template] = buildMockWeekSchedule(NOW).slots
    if (template === undefined) throw new Error('편성표 목에 편성이 없다')
    givenSchedule(() => slots)
    server.use(
      http.post('*/v1/schedule/slots', async ({ request }) => {
        const body = (await request.json()) as { provider: string }
        bodies.push(body)
        const created: ScheduleSlot = {
          ...template,
          slotId: 'created-tving',
          startsAt: '2026-10-29T12:00:00Z',
          endsAt: '2026-10-29T13:59:40Z',
          anime: {
            cowatchTitleId: J_ID,
            animeId: 15,
            title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
            coverAssetUrl: null,
            bannerAssetUrl: null,
          },
          episodeRange: {
            start: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
            end: { cowatchEpisodeId: 5105, season: 2, episode: 5 },
          },
          scheduledBy: {
            userId: 'u-meowing',
            nickname: 'meowing',
            nicknameCode: '184233',
          },
          status: 'SCHEDULED',
          roomId: null,
          provider: body.provider,
        }
        slots = [created]
        return HttpResponse.json(created)
      }),
    )
    const user = await openFormWithJ()

    await pickTvingSeasonTwo(user)
    expect(
      await inDialog().findByText('목 10/29 21:00 시작 · 끝 22:59 예상'),
    ).toBeInTheDocument()
    await user.click(submitButton())

    await inDialog().findByText(ko['cowatch.schedule.created'])
    expect(bodies).toStrictEqual([
      {
        cowatchTitleId: J_ID,
        episodeRange: {
          startCowatchEpisodeId: 5101,
          endCowatchEpisodeId: 5105,
        },
        startsAt: '2026-10-29T21:00:00+09:00',
        provider: 'TVING',
      },
    ])
    // 새 블록 — 둘째 줄은 회차 · 편성한 사람, 첫 줄 오른쪽에 OTT 칩(SD-26).
    const meta = await inDialog().findByText('1~5화 · meowing')
    expect(otts(blockOf(meta))).toStrictEqual(['TVING'])
  })

  // 케이스 56
  it('TVING 범위에 TVING 링크 없는 회차가 있어 422 episode-range-invalid면 지금 편성 거절 배너다', async () => {
    // 시즌 2 3화에만 TVING 링크가 없다 — 화면은 양 끝만 고르므로 보낼 수 있고, 목 서버가 범위로 거절한다.
    setMockCowatchTitle(
      mapEpisodes(titleJ(), (episode) =>
        episode.cowatchEpisodeId === 5103 ? withLinks(episode, []) : episode,
      ),
    )
    givenSchedule(() => [])
    const user = await openFormWithJ()
    await pickTvingSeasonTwo(user)
    await waitFor(() => expect(submitButton()).toBeEnabled())

    await user.click(submitButton())

    expect(
      await inDialog().findByText(
        ko['cowatch.schedule.reject.episodeRangeInvalid'],
      ),
    ).toBeInTheDocument()
  })
})

describe('편성표 블록 OTT 칩', () => {
  // 케이스 57
  it('편성표 블록 첫 줄 오른쪽 칩 — TVING 편성 「TVING」, provider 없는 편성 「넷플릭스」, WAVVE 편성은 칩 없음이고 둘째 줄은 셋 다 「1~5화 · 의현」', async () => {
    const week = buildMockWeekSchedule(NOW)
    const [template] = week.slots
    if (template === undefined) throw new Error('편성표 목에 편성이 없다')
    const slotAt = (
      slotId: string,
      startsAt: string,
      endsAt: string,
      provider: string | undefined,
    ): ScheduleSlot => {
      const { provider: _provider, ...rest } = template
      void _provider
      return {
        ...rest,
        slotId,
        startsAt,
        endsAt,
        episodeRange: {
          start: { cowatchEpisodeId: 5101, season: 2, episode: 1 },
          end: { cowatchEpisodeId: 5105, season: 2, episode: 5 },
        },
        scheduledBy: {
          userId: 'u-uihyeon-other',
          nickname: '의현',
          nicknameCode: '007781',
        },
        status: 'SCHEDULED',
        roomId: null,
        ...(provider === undefined ? {} : { provider }),
      }
    }
    // 시각을 달리해 블록을 읽기 도구용 시각 글자로 가른다(목 21:00 · 금 19:00 · 토 17:00 KST).
    givenSchedule(() => [
      slotAt('tving', '2026-10-29T12:00:00Z', '2026-10-29T14:00:00Z', 'TVING'),
      slotAt('old', '2026-10-30T10:00:00Z', '2026-10-30T12:00:00Z', undefined),
      slotAt('wavve', '2026-10-31T08:00:00Z', '2026-10-31T10:00:00Z', 'WAVVE'),
    ])
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch?schedule=1' })
    await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })
    await waitFor(() =>
      expect(inDialog().getAllByText('1~5화 · 의현')).toHaveLength(3),
    )

    expect(otts(blockAt('21:00~23:00'))).toStrictEqual(['TVING'])
    // 칩은 첫 줄 작품명 바로 오른쪽이다(예정 편성이라 상태 알약이 없다).
    const chip = within(blockAt('21:00~23:00')).getByText('TVING')
    expect(chip.previousElementSibling).toHaveTextContent(
      template.anime.title.ko ?? '',
    )
    expect(otts(blockAt('19:00~21:00'))).toStrictEqual(['넷플릭스'])
    expect(otts(blockAt('17:00~19:00'))).toStrictEqual([])
    for (const time of ['21:00~23:00', '19:00~21:00', '17:00~19:00']) {
      expect(blockAt(time)).toHaveTextContent('1~5화 · 의현')
      expect(blockAt(time)).not.toHaveTextContent('1~5화 · 의현 ·')
    }
  })

  it('짧은 블록(36분 미만)은 작품명 한 줄만 그려 OTT 칩을 그리지 않는다', async () => {
    const [template] = buildMockWeekSchedule(NOW).slots
    if (template === undefined) throw new Error('편성표 목에 편성이 없다')
    givenSchedule(() => [
      {
        ...template,
        slotId: 'short-tving',
        startsAt: '2026-10-29T12:00:00Z',
        endsAt: '2026-10-29T12:24:00Z',
        status: 'SCHEDULED',
        roomId: null,
        provider: 'TVING',
      },
    ])
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch?schedule=1' })
    await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })

    const block = await waitFor(() => blockAt('21:00~21:24'))
    expect(block).toHaveTextContent(template.anime.title.ko ?? '')
    expect(otts(block)).toStrictEqual([])
  })

  // 케이스 63의 짜임 — 실제 줄바꿈·넘침은 E2E(`e2e/cowatch-schedule-ott.spec.ts`)가 잰다.
  it('칩은 작품명과 한 묶음(줄바꿈 있음)이고, LIVE 알약은 그 묶음 밖 첫 줄 오른쪽이다', async () => {
    const [template] = buildMockWeekSchedule(NOW).slots
    if (template === undefined) throw new Error('편성표 목에 편성이 없다')
    givenSchedule(() => [
      {
        ...template,
        slotId: 'live-tving',
        startsAt: '2026-10-28T05:30:00Z',
        endsAt: '2026-10-28T07:00:00Z',
        status: 'LIVE',
        roomId: 'r_000000000000700080000000000009a1',
        provider: 'TVING',
      },
    ])
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch?schedule=1' })
    await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })

    const chip = await inDialog().findByText('TVING')
    const group = chip.parentElement
    const live = within(blockAt('14:30~16:00')).getByText(
      ko['cowatch.room.live'],
    )
    expect(group).toHaveClass('flex-wrap')
    expect(chip.previousElementSibling).toHaveTextContent(
      template.anime.title.ko ?? '',
    )
    expect(group).not.toContainElement(live)
    expect(live.parentElement).toBe(group?.parentElement)
  })
})
