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
import { MOCK_REQUESTER } from '@/mocks/cowatch-catalog'
import { MOCK_ROOM_R1_ID, resetMockCowatchRooms } from '@/mocks/cowatch-rooms'
import {
  buildMockWeekSchedule,
  getMockWeekSchedule,
  resetMockSchedule,
} from '@/mocks/cowatch-schedule'
import { SCHEDULE_WIDE_QUERY } from '@/components/cowatch/schedule/ScheduleBoard'
import type { WeekSchedule } from '@/schemas/cowatch-schedule'
import { makeAccessToken } from '@/test/cowatch/tokens'
import { setMatchingMediaQueries } from '@/test/match-media'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 편성표 모달 — 내 편성 취소(편성표 계약 v2).
 *
 * 시계는 수요일 15:00(KST, 2026-10-28)에 고정하고(날짜만 가짜, 시간은 흐른다) 방·편성표 목도 그 시각으로 다시
 * 만든다 — 조회·편성하기·취소가 한 목 상태를 쓴다. 로그인한 회원은 목 요청자(U3, AT `sub`)이고, 그의 편성은
 * 금 21:00~21:52(진격의 거인 1~2화) 하나다. 그래서 이번 주 편성하기는 처음에 `slot-limit`이다.
 */

type User = ReturnType<typeof userEvent.setup>

/** 수 15:00 KST. */
const NOW = new Date('2026-10-28T06:00:00Z')
/** 내 편성 블록 이름. */
const MY_SLOT = '진격의 거인 21:00~21:52 내 편성'

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: NOW, shouldAdvanceTime: true })
  setMatchingMediaQueries([SCHEDULE_WIDE_QUERY])
  resetMockCowatchRooms()
  resetMockSchedule()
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

/** 편성표 조회 횟수를 센다 — 목 상태는 그대로 돌려준다. */
function countScheduleReads(schedule?: WeekSchedule) {
  let reads = 0
  server.use(
    http.get('*/v1/schedule', () => {
      reads += 1
      return HttpResponse.json(schedule ?? getMockWeekSchedule())
    }),
  )
  return () => reads
}

async function openSchedule({ signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  server.use(
    http.post('*/auth/refresh', () =>
      signedIn
        ? HttpResponse.json({
            accessToken: makeAccessToken({ sub: MOCK_REQUESTER.userId }),
          })
        : problem(401, 'unauthenticated'),
    ),
  )
  const rendered = await renderApp({ initialPath: '/cowatch?schedule=1' })
  const dialog = await screen.findByRole('dialog', {
    name: ko['cowatch.schedule.title'],
  })
  return { ...rendered, dialog, user: userEvent.setup() }
}

function inDialog() {
  return within(screen.getByRole('dialog'))
}

async function openMySlot(user: User) {
  await user.click(await inDialog().findByRole('button', { name: MY_SLOT }))
  await screen.findByRole('dialog', { name: '진격의 거인' })
}

async function confirmCancel(user: User) {
  await user.click(
    inDialog().getByRole('button', {
      name: ko['cowatch.schedule.cancel.button'],
    }),
  )
  expect(
    inDialog().getByText(ko['cowatch.schedule.cancel.confirm']),
  ).toHaveFocus()
  await user.click(
    within(inDialog().getByRole('group')).getByRole('button', {
      name: ko['cowatch.schedule.cancel.button'],
    }),
  )
}

/** 빈 칸에서 진격의 거인 첫 화를 편성하기로 보낸다. */
async function submitSlot(user: User, cell: string) {
  await user.click(await inDialog().findByRole('button', { name: cell }))
  await user.click(
    await inDialog().findByRole('combobox', {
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
  const submit = inDialog().getByRole('button', {
    name: ko['cowatch.schedule.form.submit'],
  })
  await waitFor(() => expect(submit).toBeEnabled())
  await user.click(submit)
}

describe('편성표 — 내 편성 취소', () => {
  it('내 편성을 누르면 작품·시각과 「편성 취소」가 보인다', async () => {
    const { user } = await openSchedule()

    await openMySlot(user)

    expect(inDialog().getByText('금 10/30 21:00~21:52')).toBeInTheDocument()
    expect(inDialog().getByText('1~2화 · 내 편성')).toBeInTheDocument()
    expect(
      inDialog().getByRole('button', {
        name: ko['cowatch.schedule.cancel.button'],
      }),
    ).toBeInTheDocument()
  })

  it('좁은 폭에서도 그날 탭의 내 편성을 누르면 내 편성 화면이 열린다', async () => {
    setMatchingMediaQueries([])
    const { user } = await openSchedule()

    await user.click(inDialog().getByRole('button', { name: '금 10/30' }))
    await openMySlot(user)

    expect(
      inDialog().getByRole('button', {
        name: ko['cowatch.schedule.cancel.button'],
      }),
    ).toBeInTheDocument()
  })

  it('편성 취소를 확인하면 편성이 사라지고 「편성을 취소했어요」가 보인다', async () => {
    const { user } = await openSchedule()
    // 이번 주 자리는 내 편성이 차지하고 있다.
    await submitSlot(user, '목 10/29 13:00 편성하기')
    expect(
      await inDialog().findByText(ko['cowatch.schedule.reject.slotLimit']),
    ).toBeInTheDocument()
    await user.click(
      inDialog().getByRole('button', {
        name: ko['cowatch.schedule.form.cancel'],
      }),
    )

    await openMySlot(user)
    await confirmCancel(user)

    const notice = await inDialog().findByText(
      ko['cowatch.schedule.cancel.done'],
    )
    expect(notice).toHaveFocus()
    expect(
      inDialog().queryByRole('button', { name: MY_SLOT }),
    ).not.toBeInTheDocument()

    // 자리가 돌아와 다시 편성할 수 있다.
    await submitSlot(user, '목 10/29 13:00 편성하기')
    expect(
      await inDialog().findByText(ko['cowatch.schedule.created']),
    ).toBeInTheDocument()
    expect(
      inDialog().getByRole('button', {
        name: '진격의 거인 13:00~13:26 내 편성',
      }),
    ).toBeInTheDocument()
  })

  it('시작 1시간 안의 내 편성은 「방이 열려 취소할 수 없어요」만 보인다', async () => {
    // 금 20:10 — 21:00 편성의 취소 마감(20:00)이 지났다.
    vi.setSystemTime(new Date('2026-10-30T11:10:00Z'))
    countScheduleReads(buildMockWeekSchedule(NOW))
    const { user } = await openSchedule()

    await openMySlot(user)

    expect(
      inDialog().getByText(ko['cowatch.schedule.cancel.closed']),
    ).toBeInTheDocument()
    expect(
      inDialog().queryByRole('button', {
        name: ko['cowatch.schedule.cancel.button'],
      }),
    ).not.toBeInTheDocument()
    expect(
      inDialog().queryByRole('button', {
        name: ko['cowatch.schedule.cancel.goToRoom'],
      }),
    ).not.toBeInTheDocument()
  })

  it('방이 열린 내 편성은 「방으로 가기」로 그 방에 간다', async () => {
    const week = buildMockWeekSchedule(NOW)
    countScheduleReads({
      ...week,
      slots: week.slots.map((slot) =>
        slot.scheduledBy?.userId === MOCK_REQUESTER.userId
          ? { ...slot, status: 'OPEN', roomId: MOCK_ROOM_R1_ID }
          : slot,
      ),
    })
    const { user, router } = await openSchedule()

    await openMySlot(user)
    expect(
      inDialog().getByText(ko['cowatch.schedule.cancel.closed']),
    ).toBeInTheDocument()
    await user.click(
      inDialog().getByRole('button', {
        name: ko['cowatch.schedule.cancel.goToRoom'],
      }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
      ),
    )
  })

  it('남의 편성·운영 편성에는 취소가 없다', async () => {
    const { dialog } = await openSchedule()

    expect(
      await within(dialog).findByRole('button', { name: MY_SLOT }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getAllByRole('button', { name: /내 편성$/ }),
    ).toHaveLength(1)
    for (const meta of ['3~4화 · 운영 편성', '5~8화 · 유나']) {
      expect(within(dialog).getByText(meta).closest('button')).toBeNull()
    }
    // 남의 LIVE 편성은 지금처럼 방 모달로 가는 버튼이다.
    expect(
      within(dialog).getByRole('button', { name: /진격의 거인.*LIVE.*민우/ }),
    ).toBeInTheDocument()
  })

  it('비회원에게는 내 편성이 없다', async () => {
    const { dialog } = await openSchedule({ signedIn: false })

    expect(await within(dialog).findByText('1~2화 · 의현')).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('button', { name: /내 편성$/ }),
    ).not.toBeInTheDocument()
  })

  it('취소 409면 안내 후 편성표를 다시 받는다', async () => {
    const reads = countScheduleReads()
    server.use(
      http.delete('*/v1/schedule/slots/:slotId', () =>
        problem(409, 'slot-cancel-closed'),
      ),
    )
    const { user } = await openSchedule()
    await openMySlot(user)
    const readsBefore = reads()

    await confirmCancel(user)

    const banner = await inDialog().findByText(
      ko['cowatch.schedule.cancel.tooLate'],
    )
    expect(banner).toHaveFocus()
    expect(
      inDialog().queryByRole('button', {
        name: ko['cowatch.schedule.cancel.button'],
      }),
    ).not.toBeInTheDocument()
    await waitFor(() => expect(reads()).toBeGreaterThan(readsBefore))
  })

  it.each(['slot-not-owner', 'schedule-slot-not-found'])(
    '취소가 %s면 편성표로 돌아가 「이미 없어진 편성이에요」를 보인다',
    async (type) => {
      const reads = countScheduleReads()
      server.use(
        http.delete('*/v1/schedule/slots/:slotId', () =>
          problem(type === 'slot-not-owner' ? 403 : 404, type),
        ),
      )
      const { user } = await openSchedule()
      await openMySlot(user)
      const readsBefore = reads()

      await confirmCancel(user)

      const notice = await inDialog().findByText(
        ko['cowatch.schedule.cancel.gone'],
      )
      expect(notice).toHaveFocus()
      expect(reads()).toBeGreaterThan(readsBefore)
      expect(
        screen.getByRole('dialog', { name: ko['cowatch.schedule.title'] }),
      ).toBeInTheDocument()
    },
  )

  it('세션을 잃어 취소가 401이면 편성 로그인 창이 뜬다', async () => {
    server.use(
      http.delete('*/v1/schedule/slots/:slotId', () =>
        problem(401, 'unauthenticated'),
      ),
    )
    const { user } = await openSchedule()
    await openMySlot(user)
    server.use(
      http.post('*/auth/refresh', () => problem(401, 'unauthenticated')),
    )

    await confirmCancel(user)

    expect(
      await screen.findByText(ko['auth.login.cowatchSchedule.title']),
    ).toBeInTheDocument()
  })
})
