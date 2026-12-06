import { beforeAll, afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { setUserAgentData } from '@/test/fake-extension'
import { LOGIN_RETURN_STORAGE_KEY, saveLoginReturn } from '@/lib/login-return'
import ko from '@/locales/ko.json'

/**
 * 로그인 뒤 복귀 — 같이보기가 남긴 기록을 셸이 소비한다.
 *
 * 기록은 로그인이 확정되고, 인증 search param이 없고, 가입 퍼널이 닫혔을 때만 소비된다. 형식이 틀리거나
 * 수명을 넘긴 기록은 이동 없이 지워진다.
 */

const ROOM_PATH = `/cowatch/rooms/${MOCK_ROOM_R1_ID}`
const joinRequests: string[] = []

// 테스트 도중 같이보기 라우트로 옮겨 간다 — 그 청크의 첫 로드를 테스트 대기 밖에서 끝낸다.
beforeAll(async () => {
  await preloadCowatchRoutes()
})

beforeEach(() => {
  joinRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.method === 'POST' && request.url.endsWith('/join')) {
      joinRequests.push(request.url)
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

function writeRecord(record: unknown) {
  window.sessionStorage.setItem(
    LOGIN_RETURN_STORAGE_KEY,
    typeof record === 'string' ? record : JSON.stringify(record),
  )
}

describe('로그인 복귀', () => {
  it('착지에서 로그인이 확정되면 기록한 방 주소로 교체 이동해 모달을 열고 입장하지 않는다', async () => {
    setUserAgentData()
    saveLoginReturn(ROOM_PATH)
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() => expect(router.state.location.pathname).toBe(ROOM_PATH))
    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    // 착지(메인)를 교체했다 — 뒤로 가면 메인이 아니라 그 앞이다.
    expect(router.history.length).toBe(1)
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(joinRequests).toHaveLength(0)
  })

  it('auth param이 있는 동안은 이동하지 않고, 가입이 끝나면 퍼널을 기다리지 않고 기록한 방 주소로 옮기며 퍼널은 같이보기를 떠날 때까지 미룬다', async () => {
    const user = userEvent.setup()
    saveLoginReturn(ROOM_PATH)
    const { router } = await renderApp({
      initialPath: '/?auth=consent_required',
    })
    await screen.findByRole('dialog')

    // auth param이 있는 동안 — 동의 모달이 떠 있다.
    expect(router.state.location.pathname).toBe('/')
    expect(
      window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY),
    ).not.toBeNull()

    await user.type(screen.getByLabelText(/^생년월일/), '2001-04-16')
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.privacy']),
      }),
    )
    await user.click(
      screen.getByRole('checkbox', {
        name: (name) => name.startsWith(ko['auth.consent.item.terms']),
      }),
    )
    await user.click(
      screen.getByRole('button', { name: ko['auth.consent.submit'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe(ROOM_PATH))
    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.chatJoin'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: ko['funnel.intro.title'] }),
    ).not.toBeInTheDocument()
    expect(joinRequests).toHaveLength(0)

    await router.navigate({ to: '/' })

    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeInTheDocument()
  })

  it.each([
    [
      '11분 지난 기록',
      () =>
        writeRecord({
          v: 1,
          to: ROOM_PATH,
          savedAt: Date.now() - 11 * 60 * 1000,
        }),
    ],
    [
      '//evil.com 기록',
      () => writeRecord({ v: 1, to: '//evil.com', savedAt: Date.now() }),
    ],
    ['깨진 JSON 기록', () => writeRecord('{not json')],
  ])('%s은 이동 없이 지운다', async (_label, given) => {
    given()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY),
      ).toBeNull(),
    )
    expect(router.state.location.pathname).toBe('/')
  })

  it('auth=error로 돌아오면 기록을 지우기만 한다', async () => {
    saveLoginReturn(ROOM_PATH)
    const { router } = await renderApp({ initialPath: '/?auth=error' })

    await waitFor(() =>
      expect(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY),
      ).toBeNull(),
    )
    expect(router.state.location.pathname).toBe('/')
  })
})
