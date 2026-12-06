import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import { browserNavigation } from '@/lib/navigation'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/install`의 업데이트 필요(U1)·업데이트하는 중(U2)·새 버전을 받지 못함(U3)·새로고침 필요(R)
 * (SPEC-FDH-234-web-install §4 · SD-12 · LD-3).
 *
 * setTimeout만 가짜로 두고 시계는 스스로 흐르지 않게 한다 — 15초 상한과 1초 확인을 테스트가 당긴다.
 */

const R1 = MOCK_ROOM_R1_ID

function protocol(version: number): ReplyBehavior {
  return {
    kind: 'reply',
    response: { installed: true, protocolVersion: version },
  }
}

function updateReply(status: string, delayMs?: number): ReplyBehavior {
  return { kind: 'reply', response: { status }, delayMs }
}

const OUTDATED = protocol(-1)
const READY = protocol(4)

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.stubGlobal('jest', {
    advanceTimersByTime: (ms: number) => vi.advanceTimersByTime(ms),
  })
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

async function advance(ms: number) {
  await act(() => vi.advanceTimersByTimeAsync(ms))
}

async function openUpdate(
  update: ReplyBehavior,
  { ping = OUTDATED, path = '/cowatch/install?reason=update' } = {},
) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(ping, update)
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: path })
  return {
    ...rendered,
    user: userEvent.setup({
      advanceTimers: (ms) => vi.advanceTimersByTime(ms),
    }),
  }
}

function title(key: keyof typeof ko) {
  return screen.queryByRole('heading', { level: 1, name: ko[key] })
}

function updateRequests() {
  return sentOfType('request-update')
}

async function clickUpdateNow(user: ReturnType<typeof userEvent.setup>) {
  await user.click(
    screen.getByRole('button', { name: ko['cowatch.install.update.now'] }),
  )
}

/** 단계 칸 하나 — 제목 글자로 찾는다. */
function stepOf(titleKey: keyof typeof ko) {
  const item = screen.getByText(ko[titleKey]).closest('li')
  if (item === null) throw new Error(`단계 칸 ${titleKey}가 없다`)
  return item
}

describe('/cowatch/install 지금 업데이트', () => {
  // #51
  it('지금 업데이트를 누르면 곧바로 업데이트하는 중이 되고 업데이트 요청을 한 번 보내며 버튼은 막힌다', async () => {
    const { user } = await openUpdate({ kind: 'silent' })
    expect(title('cowatch.install.update.title')).toBeVisible()

    await clickUpdateNow(user)

    expect(title('cowatch.install.updating.title')).toBeVisible()
    expect(updateRequests()).toHaveLength(1)
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.install.updating.button'],
      }),
    ).toBeDisabled()
  })

  // #52
  it('새 버전을 받았다는 답 뒤 확장이 지금 규약으로 답하면 첫 단계가 끝났어요가 되고 새로고침 없이 설치 확인이 된다', async () => {
    const reload = vi
      .spyOn(browserNavigation, 'reload')
      .mockImplementation(() => {})
    const { user } = await openUpdate(updateReply('update_available'))

    await clickUpdateNow(user)

    expect(
      await within(stepOf('cowatch.install.updating.step1.title')).findByText(
        ko['cowatch.install.updating.step1.bodyAcknowledged'],
      ),
    ).toBeVisible()

    await advance(2_000)
    setPingBehavior(READY)
    await advance(1_000)

    expect(title('cowatch.install.confirmed.title')).toBeVisible()
    expect(reload).not.toHaveBeenCalled()
  })

  // #53
  it.each([['no_update'], ['throttled']])(
    '업데이트 답이 %s면 곧바로 새 버전을 받지 못함이다',
    async (status) => {
      const { user } = await openUpdate(updateReply(status))

      await clickUpdateNow(user)

      expect(
        await screen.findByRole('heading', {
          level: 1,
          name: ko['cowatch.install.updateFailed.title'],
        }),
      ).toBeVisible()
    },
  )

  // #54
  it.each([
    ['콜백 오류', { kind: 'lastError' } as ReplyBehavior],
    ["{status: 'x'}", updateReply('x')],
  ])(
    '업데이트 요청이 닿지 않으면 — %s — 곧바로 새 버전을 받지 못함이다',
    async (_label, update) => {
      const { user } = await openUpdate(update)

      await clickUpdateNow(user)

      expect(
        await screen.findByRole('heading', {
          level: 1,
          name: ko['cowatch.install.updateFailed.title'],
        }),
      ).toBeVisible()
    },
  )

  // #55 #56
  it.each([
    ['새 버전을 받았다 하고도 계속 뒤처지면', updateReply('update_available')],
    ['업데이트 요청에 답이 없으면', { kind: 'silent' } as ReplyBehavior],
  ])('%s 클릭 15초에 새 버전을 받지 못함이 된다', async (_label, update) => {
    const { user } = await openUpdate(update)

    await clickUpdateNow(user)
    await advance(14_999)

    expect(title('cowatch.install.updating.title')).toBeVisible()

    await advance(1)

    expect(title('cowatch.install.updateFailed.title')).toBeVisible()
  })

  // #57
  it('업데이트하는 중에 확장이 재시작으로 세 번 답하지 않아도 업데이트하는 중 그대로다', async () => {
    const { user } = await openUpdate(updateReply('update_available'))
    await clickUpdateNow(user)
    setPingBehavior({ kind: 'lastError' })
    const before = sentOfType('ping').length

    await advance(3_000)

    expect(sentOfType('ping').length).toBe(before + 3)
    expect(title('cowatch.install.updating.title')).toBeVisible()
  })

  // #58
  it('새 버전을 받지 못함이 된 뒤 늦게 온 업데이트 답은 버린다', async () => {
    const { user } = await openUpdate(updateReply('update_available', 20_000))

    await clickUpdateNow(user)
    await advance(15_000)
    expect(title('cowatch.install.updateFailed.title')).toBeVisible()

    await advance(5_000)

    expect(title('cowatch.install.updateFailed.title')).toBeVisible()
  })

  // #64
  it('업데이트 필요에 10초 머물러도 업데이트 요청을 스스로 보내지 않는다', async () => {
    await openUpdate(updateReply('update_available'))

    await advance(10_000)

    expect(title('cowatch.install.update.title')).toBeVisible()
    expect(updateRequests()).toHaveLength(0)
  })
})

describe('/cowatch/install 다시 확인', () => {
  // #59
  it('새 버전을 받지 못함에서 다시 확인해도 뒤처져 있으면 그대로 두고 아직 새 버전이 아니라고 알린다', async () => {
    const { user } = await openUpdate(updateReply('no_update'))
    await clickUpdateNow(user)
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.updateFailed.title'],
    })

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.install.recheck'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.install.stillOutdated']),
    ).toHaveAttribute('role', 'status')
    expect(title('cowatch.install.updateFailed.title')).toBeVisible()
  })

  // #60
  it('업데이트 필요에서 다시 확인해도 뒤처져 있으면 그대로 두고 다른 줄을 더하지 않는다', async () => {
    const { user } = await openUpdate(updateReply('no_update'))

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.install.recheck'] }),
    )
    await advance(0)

    expect(title('cowatch.install.update.title')).toBeVisible()
    expect(
      screen.queryByText(ko['cowatch.install.stillOutdated']),
    ).not.toBeInTheDocument()
  })
})

describe('/cowatch/install 새 버전을 받지 못함', () => {
  // #61
  it('삭제·재설치 단계 셋과 다시 로그인할 필요 없다는 알약, 스토어 링크와 다시 확인을 보인다', async () => {
    const { user } = await openUpdate(updateReply('no_update'))
    await clickUpdateNow(user)
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.updateFailed.title'],
    })

    const steps = screen.getAllByRole('listitem')
    expect(steps).toHaveLength(3)
    const stepTitles = [
      'cowatch.install.updateFailed.step1.title',
      'cowatch.install.updateFailed.step2.title',
      'cowatch.install.updateFailed.step3.title',
    ] as const
    stepTitles.forEach((key, index) => {
      expect(within(steps[index]).getByText(ko[key])).toBeVisible()
    })
    expect(
      screen.getByText(ko['cowatch.install.updateFailed.signedIn']),
    ).toBeVisible()
    expect(
      screen.getByRole('link', { name: ko['cowatch.install.store'] }),
    ).toBeVisible()
    expect(
      screen.getByRole('button', { name: ko['cowatch.install.recheck'] }),
    ).toBeVisible()
  })

  // #62 #63
  it('확장 삭제를 알아채면 같은 방 대상으로 설치 필요가 되고 재설치 뒤 설치 확인이 된다', async () => {
    const r1 = getMockCowatchRooms().find((room) => room.roomId === R1)
    const { user } = await openUpdate(updateReply('no_update'), {
      path: `/cowatch/install?room=${R1}&reason=update`,
    })
    await clickUpdateNow(user)
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.updateFailed.title'],
    })

    setPingBehavior({ kind: 'lastError' })
    await advance(1_000)

    expect(title('cowatch.install.missing.title')).toBeVisible()
    expect(
      screen.getByRole('heading', { level: 2, name: r1?.title }),
    ).toBeVisible()

    setPingBehavior(READY)
    await advance(1_000)

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.install.confirmed.title'],
      }),
    ).toBeVisible()
  })
})

describe('/cowatch/install 새로고침 필요', () => {
  // #65
  it('새로고침을 누르면 페이지를 한 번 새로고침한다', async () => {
    const reload = vi
      .spyOn(browserNavigation, 'reload')
      .mockImplementation(() => {})
    const { user } = await openUpdate(updateReply('no_update'), {
      ping: protocol(5),
      path: '/cowatch/install?reason=reload',
    })
    expect(title('cowatch.install.reload.title')).toBeVisible()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.install.reload.button'] }),
    )

    expect(reload).toHaveBeenCalledTimes(1)
  })
})
