import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'
import { act, screen, waitFor } from '@testing-library/react'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { givenReadyExtension, sentOfType } from '@/test/fake-extension'
import { LOGIN_RETURN_STORAGE_KEY, saveLoginReturn } from '@/lib/login-return'
import type * as CowatchLaunch from '@/lib/cowatch-launch'
import ko from '@/locales/ko.json'

/**
 * 공개 스위치가 꺼진 배포의 방 주소·만들기 주소·넘김 화면·로그인 복귀 — 준비중 페이지만 보이고
 * 같이보기 요청과 확장 확인이 하나도 나가지 않는다. 스위치는 이 파일에서만 끈다.
 */

vi.mock('@/lib/cowatch-launch', async (importOriginal) => ({
  ...(await importOriginal<typeof CowatchLaunch>()),
  isCowatchEnabled: () => false,
}))

const cowatchRequests: string[] = []

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  vi.useFakeTimers({
    toFake: ['setTimeout', 'clearTimeout'],
    shouldAdvanceTime: true,
  })
  cowatchRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (new URL(request.url).origin === 'http://localhost:3001') {
      cowatchRequests.push(request.url)
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
})

async function expectComingSoonOnly() {
  expect(
    await screen.findByRole('heading', { name: ko['cowatch.page.title'] }),
  ).toBeInTheDocument()
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  // 뒤늦게 나갈 수 있는 것(확장 확인의 시간 초과 등)까지 시계를 당겨 본다.
  await act(() => vi.advanceTimersByTimeAsync(1_000))
  expect(cowatchRequests).toHaveLength(0)
  expect(sentOfType('ping')).toHaveLength(0)
}

describe('공개 스위치 꺼짐', () => {
  it.each([
    ['방 주소', `/cowatch/rooms/${MOCK_ROOM_R1_ID}`],
    [
      '설치 안내 주소',
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    ],
    ['PC 크롬 계열 아님 주소', '/cowatch/unsupported?create=1'],
    ['끝난 방 주소', `/cowatch/ended?room=${MOCK_ROOM_R1_ID}`],
  ])('%s는 같이보기 준비중 페이지로 교체된다', async (_label, path) => {
    givenReadyExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: path })

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(router.history.length).toBe(1)
    await expectComingSoonOnly()
  })

  it('만들기 모달 주소는 준비중 페이지만 보이고 만들기 모달이 없다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch?create=1' })

    await expectComingSoonOnly()
  })

  // SPEC-FDH-28-auth-fe §4 케이스 55 — 스위치가 버리는 것은 같이보기 주소 기록뿐이다.
  it('가이드 회차 복귀 기록은 스위치가 꺼져 있어도 로그인 뒤 그 회차로 돌아간다', async () => {
    saveLoginReturn('/anime/501/guide/1/3')
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/501/guide/1/3'),
    )
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('복귀 기록이 있어도 이동하지 않고 기록만 지운다', async () => {
    givenReadyExtension()
    saveLoginReturn(`/cowatch/rooms/${MOCK_ROOM_R1_ID}`)
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY),
      ).toBeNull(),
    )
    expect(router.state.location.pathname).toBe('/')
    expect(cowatchRequests).toHaveLength(0)
  })
})
