import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { act, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  installTestExtension,
  sentOfType,
  setPingBehavior,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/install`의 1초 확인 — 간격, 겹치지 않음, 숨긴 탭, 돌아온 순간, W11에서 멈춤, 진행 중
 * 「다시 확인」(SPEC-FDH-234-web-install §4 · LD-2).
 *
 * setTimeout만 가짜로 두고 시계는 스스로 흐르지 않게 한다 — 확인이 나가는 순간을 테스트가 당긴다.
 */

const MISSING: ReplyBehavior = { kind: 'lastError' }
const SILENT: ReplyBehavior = { kind: 'silent' }
const READY: ReplyBehavior = {
  kind: 'reply',
  response: { installed: true, protocolVersion: 4 },
}

let visibility: DocumentVisibilityState = 'visible'

beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  visibility = 'visible'
  Object.defineProperty(document, 'visibilityState', {
    configurable: true,
    get: () => visibility,
  })
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  // Testing Library의 비동기 래퍼는 jest 시계만 당긴다 — vitest 시계를 같은 이름으로 이어 준다.
  vi.stubGlobal('jest', {
    advanceTimersByTime: (ms: number) => vi.advanceTimersByTime(ms),
  })
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  delete (document as unknown as { visibilityState?: unknown }).visibilityState
})

function setTabVisible(isVisible: boolean) {
  visibility = isVisible ? 'visible' : 'hidden'
  document.dispatchEvent(new Event('visibilitychange'))
}

async function advance(ms: number) {
  await act(() => vi.advanceTimersByTimeAsync(ms))
}

async function openInstall(ping: ReplyBehavior, path = '/cowatch/install') {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(ping)
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: path })
  return {
    ...rendered,
    user: userEvent.setup({
      advanceTimers: (ms) => vi.advanceTimersByTime(ms),
    }),
  }
}

function pings() {
  return sentOfType('ping').length
}

function title(key: keyof typeof ko) {
  return screen.queryByRole('heading', { level: 1, name: ko[key] })
}

describe('/cowatch/install 1초 확인', () => {
  // #6
  it('reason=missing에 확인이 무응답이면 판정 전에도 1초 뒤에도 설치 필요다', async () => {
    await openInstall(SILENT, '/cowatch/install?reason=missing')

    expect(title('cowatch.install.missing.title')).toBeVisible()

    await advance(1_000)

    expect(title('cowatch.install.missing.title')).toBeVisible()
  })

  // #14
  it('확장이 곧바로 오류를 주면 3초 동안 처음 한 번과 1초마다 세 번 확인한다', async () => {
    await openInstall(MISSING)
    expect(pings()).toBe(1)

    await advance(3_000)

    expect(pings()).toBe(4)
  })

  // #15
  it('무응답 확장에는 앞 확인이 끝난 뒤에만 다음 확인을 보낸다', async () => {
    await openInstall(SILENT)
    expect(pings()).toBe(1)

    // 첫 확인은 1초 상한에 끝나고, 그 뒤 1초를 쉰다 — 진행 중 확인은 늘 1건 이하다.
    await advance(1_999)
    expect(pings()).toBe(1)
    await advance(1)
    expect(pings()).toBe(2)
    await advance(1_000)
    expect(pings()).toBe(2)
  })

  // #16
  it('탭이 숨겨진 동안은 확인을 보내지 않는다', async () => {
    await openInstall(MISSING)
    const before = pings()

    setTabVisible(false)
    await advance(5_000)

    expect(pings()).toBe(before)
  })

  // #17
  it('숨긴 동안 확장을 설치하고 탭이 다시 보이면 곧바로 한 번 확인해 3초 안에 설치 확인이 된다', async () => {
    await openInstall(MISSING)
    setTabVisible(false)
    await advance(5_000)
    const before = pings()
    setPingBehavior(READY)

    await act(async () => {
      setTabVisible(true)
    })

    expect(pings()).toBe(before + 1)
    await advance(3_000)
    expect(title('cowatch.install.confirmed.title')).toBeVisible()
  })

  // #18
  it('설치 확인이 된 뒤에는 확인을 더 보내지 않는다', async () => {
    await openInstall(READY)
    expect(title('cowatch.install.confirmed.title')).toBeVisible()
    const before = pings()

    await advance(5_000)

    expect(pings()).toBe(before)
  })

  // #21
  it('확인이 진행 중일 때 다시 확인을 누르면 새로 보내지 않고 그 결과를 쓴다', async () => {
    const { user } = await openInstall(
      SILENT,
      '/cowatch/install?reason=missing',
    )
    expect(pings()).toBe(1)

    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    )
    expect(pings()).toBe(1)

    await advance(1_000)

    expect(
      await screen.findByText(ko['cowatch.install.notFound']),
    ).toBeVisible()
    expect(pings()).toBe(1)
  })
})
