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
import type { QueryClient } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import { discordQueryOptions } from '@/api/discord'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_REQUESTER } from '@/mocks/cowatch-catalog'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { buildMockWeekSchedule } from '@/mocks/cowatch-schedule'
import { SCHEDULE_WIDE_QUERY } from '@/components/cowatch/schedule/ScheduleBoard'
import { DISCORD_GUILD_ID } from '@/hooks/use-discord-alarm-url'
import { PHONE_LAYOUT_QUERY } from '@/hooks/use-phone-layout'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'
import type { Language } from '@/lib/i18n'
import { makeAccessToken } from '@/test/cowatch/tokens'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import en from '@/locales/en.json'
import ko from '@/locales/ko.json'

/**
 * 편성표 알림 링크(SPEC-FDH-404 §4 케이스 27~30) — 남의·운영 예정 블록 자체, 내 편성 화면의 링크 버튼.
 *
 * 시계는 수요일 15:00(KST, 2026-10-28)이다. 편성표는 목 편성 중 수 20:00~20:52 운영 편성(진격의 거인 3~4화) 하나와
 * 금 21:00~21:52 목 요청자(U3)의 내 편성 하나만 둔다.
 */

type User = ReturnType<typeof userEvent.setup>

/** 수 15:00 KST. */
const NOW = new Date('2026-10-28T06:00:00Z')
const INVITE_URL = 'https://discord.gg/abc'
const BELL = `진격의 거인 20:00~20:52 ${ko['cowatch.schedule.discordAlarm']}`
const MY_SLOT = '진격의 거인 21:00~21:52 내 편성'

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

function mockSlots() {
  const slots = buildMockWeekSchedule(NOW).slots
  const operator = slots.find(
    (slot) => slot.scheduledBy === null && slot.status === 'SCHEDULED',
  )
  const mine = slots.find(
    (slot) => slot.scheduledBy?.userId === MOCK_REQUESTER.userId,
  )
  if (operator === undefined || mine === undefined) {
    throw new Error('편성표 목에 운영·내 편성이 없다')
  }
  return { operator, mine }
}

/** 편성표에 두 편성만 둔다 — 운영 편성은 `change`로 바꾼다. */
function givenSlots(change: Partial<ScheduleSlot> = {}) {
  const { operator, mine } = mockSlots()
  const week = buildMockWeekSchedule(NOW)
  server.use(
    http.get('*/v1/schedule', () =>
      HttpResponse.json({ ...week, slots: [{ ...operator, ...change }, mine] }),
    ),
  )
  return { operator: { ...operator, ...change }, mine }
}

function givenInvite(inviteUrl: string | null) {
  server.use(http.get('*/v1/discord', () => HttpResponse.json({ inviteUrl })))
}

async function openSchedule(language: Language = 'ko') {
  setMockSignedIn(true)
  server.use(
    http.post('*/auth/refresh', () =>
      HttpResponse.json({
        accessToken: makeAccessToken({ sub: MOCK_REQUESTER.userId }),
      }),
    ),
  )
  const rendered = await renderApp({
    initialPath: '/cowatch?schedule=1',
    language,
  })
  const dialog = await screen.findByRole('dialog')
  // 블록이 그려진 뒤에 본다 — 편성표가 아직 없으면 「링크 없음」이 거짓으로 맞는다.
  const official = (language === 'ko' ? ko : en)[
    'cowatch.schedule.slot.official'
  ]
  await within(dialog).findByText(new RegExp(official), undefined, {
    timeout: 10_000,
  })
  return { ...rendered, dialog, user: userEvent.setup() }
}

/** 초대 링크 조회가 끝날 때까지 — 끝난 뒤에도 링크가 없어야 「아직」과 「없음」이 갈린다. */
async function settledDiscord(queryClient: QueryClient) {
  await waitFor(() =>
    expect(
      queryClient.getQueryState(discordQueryOptions().queryKey)?.status,
    ).not.toBe('pending'),
  )
}

function alarmLinks(container: HTMLElement) {
  return within(container).queryAllByRole('link', {
    name: new RegExp(ko['cowatch.schedule.discordAlarm']),
  })
}

function discordClicks() {
  return (window.dataLayer ?? []).flatMap((entry) =>
    (entry as { event?: string }).event === 'discord_click'
      ? [(entry as { event_params: unknown }).event_params]
      : [],
  )
}

async function openMySlot(user: User) {
  await user.click(
    await within(screen.getByRole('dialog')).findByRole('button', {
      name: MY_SLOT,
    }),
  )
  return screen.findByRole('dialog', { name: '진격의 거인' })
}

describe('편성표 — 디스코드 알림 링크', () => {
  it('남의·운영 예정 편성에 이벤트 ID와 초대 링크가 있으면 블록 자체가 디스코드 앱 딥링크로 여는 링크 하나다', async () => {
    givenInvite(INVITE_URL)
    const { operator } = givenSlots()
    const { dialog } = await openSchedule()

    const bell = await within(dialog).findByRole('link', { name: BELL })
    expect(alarmLinks(dialog)).toHaveLength(1)
    expect(bell).toHaveAttribute(
      'href',
      `discord://-/events/${DISCORD_GUILD_ID}/${operator.discordEventId}`,
    )
    expect(bell).not.toHaveAttribute('target')
    expect(bell).toHaveAttribute('title', '진격의 거인 20:00~20:52')
    // 블록 전체가 링크다 — 작품명·회차 줄과 알약이 다 링크 안에 있다.
    expect(bell).toContainElement(within(dialog).getByText('3~4화 · 운영 편성'))
    expect(bell).toContainElement(
      within(dialog).getByText(ko['cowatch.schedule.discordAlarmShort']),
    )
  })

  it('휴대폰 배치면 블록 링크가 초대 링크에 이벤트 ID를 붙여 새 탭으로 연다', async () => {
    setMatchingMediaQueries([SCHEDULE_WIDE_QUERY, PHONE_LAYOUT_QUERY])
    givenInvite(INVITE_URL)
    const { operator } = givenSlots()
    const { dialog } = await openSchedule()

    const bell = await within(dialog).findByRole('link', { name: BELL })
    expect(bell).toHaveAttribute(
      'href',
      `${INVITE_URL}?event=${operator.discordEventId}`,
    )
    expect(bell).toHaveAttribute('target', '_blank')
    expect(bell).toHaveAttribute('rel', 'noopener noreferrer')
  })

  it.each<[string, Partial<ScheduleSlot>, string | null]>([
    ['이벤트 ID가 null', { discordEventId: null }, INVITE_URL],
    ['초대 링크가 null', {}, null],
    ['상태가 OPEN', { status: 'OPEN', roomId: MOCK_ROOM_R1_ID }, INVITE_URL],
    ['상태가 LIVE', { status: 'LIVE', roomId: MOCK_ROOM_R1_ID }, INVITE_URL],
    ['상태가 ENDED', { status: 'ENDED' }, INVITE_URL],
  ])('%s이면 블록 안에 디스코드 링크가 없다', async (_, change, inviteUrl) => {
    givenInvite(inviteUrl)
    givenSlots(change)
    const { dialog, queryClient } = await openSchedule()
    await settledDiscord(queryClient)

    expect(alarmLinks(dialog)).toHaveLength(0)
  })

  it('영어 화면이면 블록 안에 디스코드 링크가 없다', async () => {
    givenInvite(INVITE_URL)
    givenSlots()
    const { dialog, queryClient } = await openSchedule('en')
    await settledDiscord(queryClient)

    expect(
      within(dialog).queryAllByRole('link', { name: /Discord/ }),
    ).toHaveLength(0)
  })

  it('내 편성 블록 안에는 디스코드 링크가 없다', async () => {
    givenInvite(INVITE_URL)
    givenSlots({ discordEventId: null })
    const { dialog, queryClient } = await openSchedule()
    await settledDiscord(queryClient)

    const mine = await within(dialog).findByRole('button', { name: MY_SLOT })
    expect(alarmLinks(mine)).toHaveLength(0)
    expect(alarmLinks(dialog)).toHaveLength(0)
  })

  it('내 예정 편성 화면의 버튼 줄에 「디스코드로 알림 받기」 링크가 같은 주소로 있다', async () => {
    givenInvite(INVITE_URL)
    const { mine } = givenSlots()
    const { user } = await openSchedule()

    const screenOfMine = await openMySlot(user)

    const link = await within(screenOfMine).findByRole('link', {
      name: ko['cowatch.schedule.discordAlarm'],
    })
    expect(link).toHaveAttribute(
      'href',
      `discord://-/events/${DISCORD_GUILD_ID}/${mine.discordEventId}`,
    )
    expect(
      within(screenOfMine).getByRole('button', {
        name: ko['cowatch.schedule.cancel.button'],
      }).parentElement,
    ).toContainElement(link)
  })

  it('블록을 누르면 dataLayer에 discord_click {click_from: schedule}이 남는다', async () => {
    givenInvite(INVITE_URL)
    givenSlots()
    const { dialog, user } = await openSchedule()

    await user.click(await within(dialog).findByRole('link', { name: BELL }))

    expect(discordClicks()).toEqual([{ click_from: 'schedule' }])
  })
})
