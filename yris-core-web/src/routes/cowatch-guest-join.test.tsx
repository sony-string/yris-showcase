import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { setMockGuestCookie } from '@/mocks/guest'
import { MOCK_JOIN_CODE } from '@/mocks/cowatch-catalog'
import { MOCK_ROOM_R1_ID, MOCK_ROOM_R2_ID } from '@/mocks/cowatch-rooms'
import {
  givenReadyExtension,
  installTestExtension,
  sentOfType,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { resetApiClient } from '@/lib/api-client'
import { resetBootSession } from '@/lib/boot-session'
import { resetAccountSignal } from '@/lib/cowatch/account'
import { AUTO_JOIN_STORAGE_KEY } from '@/lib/cowatch-auto-join'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import { resetAuthModalStore } from '@/stores/auth-modal-store'
import { resetAuthStore } from '@/stores/auth-store'
import { resetGuestSessionStore } from '@/stores/guest-session-store'
import { makeAccessToken } from '@/test/cowatch/tokens'
import ko from '@/locales/ko.json'

/**
 * 같이보기 비회원 참여 — 방 모달의 나이 질문(「만 14세 이상인가요?」 — 네·아니요·이미 회원이에요? 로그인), 비회원
 * 쿠키로 묻지 않고 들어가기, 비번방, 방 주소 `login=1`, 설치 안내의 「채팅방만 이용하기」, 로비에 로그인 창이 뜨지 않음.
 *
 * 비회원 쿠키·토큰은 목 core가 흉내 낸다(`mocks/guest.ts`) — 첫 요청은 쿠키가 없어 나이 확인을 요구하고, 확인과
 * 함께 오면 비회원을 만든다.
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

const roomPath = (roomId: string) => `/cowatch/rooms/${roomId}`

/** 목 공개방 — 방장은 다른 사람이고 목 회원(U3)도 비회원도 참여하지 않은 방이다. */
const ROOM_NOT_JOINED = 'r_00000000000070008000000000000202'

/**
 * 같은 탭에서 Google을 다녀온 것처럼 다시 띄울 준비 — 화면을 걷고 새로 뜬 페이지라면 비어 있을 메모리(세션·
 * 비회원 토큰·부팅·로그인 창·계정 신호)를 비운다. 목 서버의 참여 기록·비회원 쿠키와 같은 탭 저장소(복귀 기록)는
 * 그대로다.
 */
function reloadPage() {
  cleanup()
  resetAuthStore()
  resetGuestSessionStore()
  resetBootSession()
  resetApiClient()
  resetAuthModalStore()
  resetAccountSignal()
}

function guestRequests() {
  return requests.filter(({ url }) => url.pathname === '/auth/guest')
}

function joinRequests() {
  return requests.filter(
    ({ method, url }) => method === 'POST' && url.pathname.endsWith('/join'),
  )
}

/** 요청에 실린 토큰이 비회원 토큰인가 — 목 비회원 토큰 본문의 `kind`를 읽는다. */
function isGuestBearer(request: Request): boolean {
  const payload = request.headers.get('Authorization')?.split('.')[1]
  if (payload === undefined) return false
  const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'))
  return (JSON.parse(json) as { kind?: string }).kind === 'GUEST'
}

async function openAsVisitor(path: string) {
  setMockSignedIn(false)
  const rendered = await renderApp({ initialPath: path })
  return { ...rendered, user: userEvent.setup() }
}

function ageDialog() {
  return screen.findByRole('dialog', { name: ko['cowatch.guest.age.title'] })
}

function confirmButton() {
  return screen.getByRole('button', { name: ko['cowatch.guest.age.confirm'] })
}

describe('방 모달 — 나이 질문', () => {
  it('비회원 쿠키가 없으면 본문 없이 비회원 토큰을 한 번 물어 보고 만 14세 이상인지 묻는다 — 제목에 포커스·네·아니요 순서의 버튼·약관 링크·이미 회원이에요 로그인', async () => {
    await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    const dialog = await ageDialog()
    expect(
      within(dialog).getByRole('heading', {
        name: ko['cowatch.guest.age.title'],
      }),
    ).toHaveFocus()
    expect(
      within(dialog).getByText(ko['cowatch.guest.age.description']),
    ).toBeInTheDocument()
    expect(
      within(dialog)
        .getAllByRole('button')
        .map((button) => button.textContent),
    ).toStrictEqual([
      ko['cowatch.guest.age.confirm'],
      ko['cowatch.guest.age.under'],
      ko['cowatch.guest.age.memberLogin'],
    ])
    expect(within(dialog).queryByRole('checkbox')).not.toBeInTheDocument()
    expect(
      within(dialog).getByRole('link', { name: ko['policy.terms.name'] }),
    ).toHaveAttribute('href', '/policies/terms')
    expect(
      within(dialog).getByRole('link', { name: ko['policy.privacy.name'] }),
    ).toHaveAttribute('href', '/policies/privacy-policy')
    expect(guestRequests()).toHaveLength(1)
    expect(await guestRequests()[0]?.request.text()).toBe('')
    expect(
      requests.some(
        ({ url }) => url.pathname === `/v1/rooms/${MOCK_ROOM_R1_ID}`,
      ),
    ).toBe(false)
  })

  it('나이 질문의 회원 로그인을 누르면 나이 질문 위에 같이보기 로그인 창이 뜨고, 닫으면 나이 질문이 남고 복귀 기록이 없다', async () => {
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    await ageDialog()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.memberLogin'] }),
    )

    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(
      JSON.parse(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY) ?? '{}',
      ).to,
    ).toBe(roomPath(MOCK_ROOM_R1_ID))

    await user.keyboard('{Escape}')

    await waitFor(() =>
      expect(
        screen.queryByText(ko['auth.login.cowatch.title']),
      ).not.toBeInTheDocument(),
    )
    expect(await ageDialog()).toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
  })

  it('네, 만 14세 이상이에요를 누르면 나이 확인과 함께 비회원 토큰을 받아 공개방에 곧바로 비회원으로 들어가 넘긴다', async () => {
    givenReadyExtension()
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    await ageDialog()

    await user.click(confirmButton())

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(await guestRequests().at(-1)?.request.json()).toStrictEqual({
      ageConfirmed: true,
    })
    const [join] = joinRequests()
    expect(joinRequests()).toHaveLength(1)
    expect(join !== undefined && isGuestBearer(join.request)).toBe(true)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('아니요, 만 14세 미만이에요를 누르면 같은 틀에 만 14세 이상만 참여할 수 있다는 제목·설명과 목록으로가 보이고 비회원 토큰을 요청하지 않으며, 목록으로를 누르면 로비로 간다', async () => {
    const { user, router } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    const dialog = await ageDialog()

    await user.click(
      within(dialog).getByRole('button', {
        name: ko['cowatch.guest.age.under'],
      }),
    )

    expect(
      within(dialog).getByRole('heading', {
        name: ko['cowatch.guest.age.underageTitle'],
      }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(ko['cowatch.guest.age.underageDescription']),
    ).toBeInTheDocument()
    const toList = within(dialog).getByRole('button', {
      name: ko['cowatch.roomModal.toList'],
    })
    expect(toList).toHaveFocus()
    expect(
      within(dialog).queryByRole('button', {
        name: ko['cowatch.guest.age.confirm'],
      }),
    ).not.toBeInTheDocument()
    expect(guestRequests()).toHaveLength(1)

    await user.click(toList)

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(guestRequests()).toHaveLength(1)
  })

  it('만 14세 미만이라는 답은 기억하지 않는다 — 방에 다시 들어오면 다시 묻는다', async () => {
    const { user, router } = await openAsVisitor('/cowatch')
    const joinOfR1 = await screen.findByRole('button', {
      name: /진격의 거인 2기 같이 봐요/,
    })
    await user.click(joinOfR1)
    await user.click(
      within(await ageDialog()).getByRole('button', {
        name: ko['cowatch.guest.age.under'],
      }),
    )
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.roomModal.toList'] }),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))

    await user.click(
      await screen.findByRole('button', { name: /진격의 거인 2기 같이 봐요/ }),
    )

    expect(
      within(await ageDialog()).getByRole('button', {
        name: ko['cowatch.guest.age.confirm'],
      }),
    ).toBeEnabled()
  })

  it('비회원 쿠키가 있으면 확인 없이 비회원으로 방 모달이 뜨고 참여하기로 넘긴다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('dialog', { name: ko['cowatch.guest.age.title'] }),
    ).not.toBeInTheDocument()
    expect(guestRequests()).toHaveLength(1)
    expect(await guestRequests()[0]?.request.text()).toBe('')
  })

  it('비회원도 비번방에 비밀번호로 들어간다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R2_ID))

    await user.type(
      await screen.findByLabelText(ko['cowatch.join.password']),
      MOCK_JOIN_CODE,
    )
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    const [join] = joinRequests()
    expect(await join?.request.json()).toStrictEqual({
      joinCode: MOCK_JOIN_CODE,
    })
    expect(join !== undefined && isGuestBearer(join.request)).toBe(true)
  })

  it('네를 눌렀는데 비회원 토큰을 받지 못하면 나이 질문에 다시 시도 안내가 뜨고 방에 들어가지 않는다', async () => {
    server.use(
      http.post('*/auth/guest', async ({ request }) =>
        (await request.text()) === ''
          ? HttpResponse.json(
              { type: 'age-confirmation-required', title: 'x', status: 400 },
              { status: 400 },
            )
          : HttpResponse.json(
              { type: 'server-busy', title: 'x', status: 503 },
              { status: 503 },
            ),
      ),
    )
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    await ageDialog()

    await user.click(confirmButton())

    expect(
      await within(await ageDialog()).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.error.retryLater'])
    expect(joinRequests()).toHaveLength(0)
  })

  it('비회원 입장이 401이면 회원 재발급 없이 비회원 쿠키로 다시 받아 한 번 더 입장한다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    server.use(
      http.post(
        '*/v1/rooms/:roomId/join',
        () =>
          HttpResponse.json(
            { type: 'unauthenticated', title: 'x', status: 401 },
            { status: 401 },
          ),
        { once: true },
      ),
    )
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(2)
    expect(guestRequests()).toHaveLength(2)
    expect(requests.some(({ url }) => url.pathname === '/auth/refresh')).toBe(
      false,
    )
  })
})

describe('방 모달 — 비회원 토큰 다시 받기 실패', () => {
  /** 첫 비회원 토큰은 20초 뒤 만료이고, 그 뒤 다시 받기는 모두 503이다. */
  function useExpiringGuestToken() {
    const now = Math.floor(Date.now() / 1000)
    const expiring = makeAccessToken({
      sub: 'guest-expiring',
      iat: now - 580,
      exp: now + 20,
    })
    let calls = 0
    server.use(
      http.post('*/auth/guest', () => {
        calls += 1
        return calls === 1
          ? HttpResponse.json({ accessToken: expiring })
          : HttpResponse.json(
              { type: 'server-busy', title: 'x', status: 503 },
              { status: 503 },
            )
      }),
    )
    return expiring
  }

  it('비회원 토큰이 만료 30초 안이고 다시 받기가 실패해도 들고 있는 토큰으로 입장해 넘긴다', async () => {
    givenReadyExtension()
    const expiring = useExpiringGuestToken()
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(joinRequests().at(-1)?.request.headers.get('Authorization')).toBe(
      `Bearer ${expiring}`,
    )
  })

  it('비회원 토큰을 다시 받지 못한 채 입장이 401이면 방 모달에 다시 시도 안내를 보인다', async () => {
    givenReadyExtension()
    useExpiringGuestToken()
    server.use(
      http.post('*/v1/rooms/:roomId/join', () =>
        HttpResponse.json(
          { type: 'unauthenticated', title: 'x', status: 401 },
          { status: 401 },
        ),
      ),
    )
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    const joinButton = await screen.findByRole('button', {
      name: ko['cowatch.room.join'],
    })

    await user.click(joinButton)

    expect(
      await within(await screen.findByRole('dialog')).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.error.retryLater'])
    expect(sentOfType('open-room')).toHaveLength(0)
    expect(
      screen.queryByRole('dialog', { name: ko['cowatch.guest.age.title'] }),
    ).not.toBeInTheDocument()
  })
})

describe('채팅 화면 「로그인」 뒤', () => {
  /** 비회원으로 그 방에 채팅으로 참여해 채팅 화면에 온다 — `search`는 방 모달 주소에 붙는다. */
  async function chatAsGuest(roomId: string, search = '') {
    setMockGuestCookie(true)
    const app = await openAsVisitor(`${roomPath(roomId)}${search}`)
    await app.user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.chatJoin'] }),
    )
    await waitFor(() =>
      expect(app.router.state.location.pathname).toBe(
        `${roomPath(roomId)}/chat`,
      ),
    )
    return app
  }

  /** 채팅 화면 카드의 「로그인」을 누르고, Google에서 로그인해 같은 탭으로 돌아온다 — 앱은 메인에 착지해 복귀 기록을 따라간다. */
  async function loginFromBand(user: ReturnType<typeof userEvent.setup>) {
    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.guest.band.login'],
        description: ko['cowatch.guest.band.message'],
      }),
    )
    await screen.findByText(ko['auth.login.cowatch.title'])
    reloadPage()
    setMockSignedIn(true)
    return renderApp({ initialPath: '/' })
  }

  it('카드의 로그인으로 로그인하고 돌아오면 공개방은 클릭 없이 회원으로 채팅에 참여해 채팅 화면으로 돌아오고 자동 참여 표시를 지운다', async () => {
    const guest = await chatAsGuest(ROOM_NOT_JOINED)
    await guest.user.click(
      within(
        await screen.findByRole('dialog', {
          name: ko['cowatch.chat.syncNotice.title'],
        }),
      ).getByRole('button', { name: ko['cowatch.chat.syncNotice.ok'] }),
    )

    const { router } = await loginFromBand(guest.user)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(ROOM_NOT_JOINED)}/chat`,
      ),
    )
    const memberJoin = joinRequests().at(-1)
    expect(memberJoin !== undefined && isGuestBearer(memberJoin.request)).toBe(
      false,
    )
    expect(joinRequests()).toHaveLength(2)
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
  })

  it('PC 크롬에서 채팅방만 이용하기로 온 비회원도 카드 로그인 뒤 chatOnly를 이어 채팅 화면으로 돌아오고 확장에 넘기지 않는다', async () => {
    givenReadyExtension()
    const guest = await chatAsGuest(ROOM_NOT_JOINED, '?chatOnly=1')

    const { router } = await loginFromBand(guest.user)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(ROOM_NOT_JOINED)}/chat`,
      ),
    )
    expect(router.state.location.search).toMatchObject({ chatOnly: 1 })
    expect(joinRequests()).toHaveLength(2)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('비번방 채팅 화면의 로그인으로 돌아오면 자동으로 들어가지 않고 비밀번호 칸에서 멈추며 표시를 지운다', async () => {
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        to: `${roomPath(MOCK_ROOM_R2_ID)}/chat`,
        savedAt: Date.now(),
      }),
    )
    window.sessionStorage.setItem(
      AUTO_JOIN_STORAGE_KEY,
      JSON.stringify({ v: 1, roomId: MOCK_ROOM_R2_ID, savedAt: Date.now() }),
    )
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(roomPath(MOCK_ROOM_R2_ID))
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(0)
  })

  /** 헤더의 「로그인」 — 셸 머리줄에 있다(채팅 화면은 제 머리줄도 `banner`다). */
  function headerLogin() {
    const found = screen
      .getAllByRole('banner')
      .map((banner) =>
        within(banner).queryByRole('button', { name: ko['auth.login.open'] }),
      )
      .find((button) => button !== null)
    if (found == null) throw new Error('헤더에 로그인이 없다')
    return found
  }

  /** 처음 가입하는 사람의 착지 — 동의 모달에서 생년월일과 필수 약관에 동의하고 가입한다. */
  async function signUpAtConsentLanding() {
    reloadPage()
    const app = await renderApp({ initialPath: '/?auth=consent_required' })
    const user = userEvent.setup()
    await screen.findByRole('dialog')
    await user.type(screen.getByLabelText(/^생년월일/), '2001-04-16')
    for (const item of [
      ko['auth.consent.item.privacy'],
      ko['auth.consent.item.terms'],
    ]) {
      await user.click(
        screen.getByRole('checkbox', {
          name: (name) => name.startsWith(item),
        }),
      )
    }
    await user.click(
      screen.getByRole('button', { name: ko['auth.consent.submit'] }),
    )
    return app
  }

  it('채팅 화면에서 헤더의 로그인을 눌러도 카드 로그인과 같아 로그인하고 돌아오면 클릭 없이 채팅 화면으로 돌아온다', async () => {
    const guest = await chatAsGuest(ROOM_NOT_JOINED, '?chatOnly=1')
    const chatHref = guest.router.state.location.href

    await guest.user.click(headerLogin())

    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(
      JSON.parse(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY) ?? '{}',
      ).to,
    ).toBe(chatHref)
    reloadPage()
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(ROOM_NOT_JOINED)}/chat`,
      ),
    )
    expect(router.state.location.search).toMatchObject({ chatOnly: 1 })
    expect(joinRequests()).toHaveLength(2)
  })

  it('메인에서 헤더의 로그인을 누르면 돌아갈 자리와 자동 참여 표시를 남기지 않는다', async () => {
    const { user } = await openAsVisitor('/')

    await user.click(await waitFor(() => headerLogin()))

    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
  })

  it('처음 가입하는 사람도 카드의 로그인 뒤 가입을 마치면 클릭 없이 채팅 화면으로 돌아오고 프로필 안내는 같이보기를 떠난 뒤에 뜬다', async () => {
    const guest = await chatAsGuest(ROOM_NOT_JOINED, '?chatOnly=1')
    await guest.user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.guest.band.login'],
        description: ko['cowatch.guest.band.message'],
      }),
    )
    await screen.findByText(ko['auth.login.cowatch.title'])

    const { router } = await signUpAtConsentLanding()

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(ROOM_NOT_JOINED)}/chat`,
      ),
    )
    expect(joinRequests()).toHaveLength(2)
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(
      screen.queryByRole('heading', { name: ko['funnel.intro.title'] }),
    ).not.toBeInTheDocument()

    await router.navigate({ to: '/' })

    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeInTheDocument()
  })

  it('처음 가입하는 사람이 비번방 채팅 화면의 로그인으로 왔으면 가입 뒤 비밀번호 칸에서 멈춘다', async () => {
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        to: `${roomPath(MOCK_ROOM_R2_ID)}/chat`,
        savedAt: Date.now(),
      }),
    )
    window.sessionStorage.setItem(
      AUTO_JOIN_STORAGE_KEY,
      JSON.stringify({ v: 1, roomId: MOCK_ROOM_R2_ID, savedAt: Date.now() }),
    )

    const { router } = await signUpAtConsentLanding()

    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(roomPath(MOCK_ROOM_R2_ID))
    expect(joinRequests()).toHaveLength(0)
  })

  it('가입이 10분을 넘겨 돌아갈 자리의 수명이 지났으면 메인에 남고 프로필 안내가 뜬다', async () => {
    const stale = Date.now() - 10 * 60 * 1000 - 1
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        to: `${roomPath(ROOM_NOT_JOINED)}/chat`,
        savedAt: stale,
      }),
    )
    window.sessionStorage.setItem(
      AUTO_JOIN_STORAGE_KEY,
      JSON.stringify({ v: 1, roomId: ROOM_NOT_JOINED, savedAt: stale }),
    )

    const { router } = await signUpAtConsentLanding()

    expect(
      await screen.findByRole('heading', { name: ko['funnel.intro.title'] }),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
    expect(joinRequests()).toHaveLength(0)
  })

  it('자동 참여 표시 없는 회원이 참여하지 않은 방의 채팅 화면 주소로 오면 지금처럼 방 모달에서 채팅으로 참여를 기다린다', async () => {
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `${roomPath(ROOM_NOT_JOINED)}/chat`,
    })

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.chatJoin'] }),
    ).toBeEnabled()
    expect(router.state.location.pathname).toBe(roomPath(ROOM_NOT_JOINED))
    expect(joinRequests()).toHaveLength(0)
  })
})

describe('방 주소 login=1', () => {
  it('비회원이면 방 모달 위에 같이보기 로그인 창을 띄우고 그 방의 자동 참여 표시를 남기며, 창을 닫으면 주소에서 login을 걷고 표시를 지우고 아무 데도 들어가지 않는다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    const { user, router } = await openAsVisitor(
      `${roomPath(MOCK_ROOM_R1_ID)}?login=1`,
    )

    expect(
      await screen.findByText(ko['auth.login.cowatch.title']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    expect(
      JSON.parse(
        window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY) ?? '{}',
      ).to,
    ).toBe(roomPath(MOCK_ROOM_R1_ID))
    expect(
      JSON.parse(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY) ?? '{}')
        .roomId,
    ).toBe(MOCK_ROOM_R1_ID)

    await user.keyboard('{Escape}')

    await waitFor(() => expect(router.state.location.searchStr).toBe(''))
    expect(router.state.location.pathname).toBe(roomPath(MOCK_ROOM_R1_ID))
    expect(
      screen.getByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    expect(window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)).toBeNull()
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(0)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('회원이면 로그인 창 없이 주소에서 login을 걷고 방 모달이 남는다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `${roomPath(MOCK_ROOM_R1_ID)}?login=1`,
    })

    await waitFor(() => expect(router.state.location.searchStr).toBe(''))
    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['auth.login.cowatch.title']),
    ).not.toBeInTheDocument()
  })

  it('나이 질문의 회원 로그인으로 로그인하고 돌아오면 자동으로 들어가지 않고 그 방 모달에서 참여하기 한 번으로 넘긴다', async () => {
    givenReadyExtension()
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({
        v: 1,
        to: roomPath(MOCK_ROOM_R1_ID),
        savedAt: Date.now(),
      }),
    )
    setMockSignedIn(true)
    const { router } = await renderApp({ initialPath: '/' })
    const user = userEvent.setup()

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(roomPath(MOCK_ROOM_R1_ID)),
    )
    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(1)
  })

  /** `login=1`이 남긴 것과 같은 일회용 자동 참여 표시. */
  function givenAutoJoinIntent(roomId: string, savedAt = Date.now()) {
    window.sessionStorage.setItem(
      AUTO_JOIN_STORAGE_KEY,
      JSON.stringify({ v: 1, roomId, savedAt }),
    )
  }

  /** 확장 띠 「로그인」으로 로그인하고 같은 탭으로 돌아온 착지 — 복귀 기록과 그 방의 자동 참여 표시가 있다. */
  async function returnFromBandLogin(roomId: string) {
    window.sessionStorage.setItem(
      LOGIN_RETURN_STORAGE_KEY,
      JSON.stringify({ v: 1, to: roomPath(roomId), savedAt: Date.now() }),
    )
    givenAutoJoinIntent(roomId)
    setMockSignedIn(true)
    const app = await renderApp({ initialPath: '/' })
    await waitFor(() =>
      expect(app.router.state.location.pathname).toBe(roomPath(roomId)),
    )
    return app
  }

  it('확장 띠 로그인에서 돌아오면 공개방은 참여하기를 누르지 않아도 한 번 입장해 넘기고 자동 참여 표시를 지운다', async () => {
    givenReadyExtension()
    await returnFromBandLogin(MOCK_ROOM_R1_ID)

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
  })

  it('확장 띠 로그인에서 돌아온 자동 참여는 사용자 활성화가 없어도 확장에 방을 한 번 넘기고 인계 완료 화면이다', async () => {
    givenReadyExtension()
    setUserActivation(false)
    await returnFromBandLogin(MOCK_ROOM_R1_ID)

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(1)
    expect(
      screen.queryByRole('button', {
        name: ko['cowatch.handoff.expired_NETFLIX'],
      }),
    ).not.toBeInTheDocument()
  })

  it('일반 참여하기는 사용자 활성화가 없으면 넘기지 않고 넷플릭스에서 열기를 보인다', async () => {
    givenReadyExtension()
    setUserActivation(false)
    setMockSignedIn(true)
    await renderApp({ initialPath: roomPath(MOCK_ROOM_R1_ID) })
    const user = userEvent.setup()

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.handoff.expired_NETFLIX'],
      }),
    ).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('나이 질문에 네라고 답한 뒤의 자동 참여는 사용자 활성화가 없으면 넘기지 않는다', async () => {
    givenReadyExtension()
    setUserActivation(false)
    const { user } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))
    await ageDialog()

    await user.click(confirmButton())

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.handoff.expired_NETFLIX'],
      }),
    ).toBeInTheDocument()
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('확장 띠 로그인에서 돌아와도 비번방은 자동으로 들어가지 않고 비밀번호 칸에서 멈춘다', async () => {
    givenReadyExtension()
    await returnFromBandLogin(MOCK_ROOM_R2_ID)

    expect(
      await screen.findByLabelText(ko['cowatch.join.password']),
    ).toBeInTheDocument()
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(0)
  })

  it('자동 참여가 실패하면 참여하기 실패와 같은 안내를 방 모달에 보이고 다시 시도하지 않는다', async () => {
    givenReadyExtension()
    server.use(
      http.post('*/v1/rooms/:roomId/join', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'x', status: 500 },
          { status: 500 },
        ),
      ),
    )
    await returnFromBandLogin(MOCK_ROOM_R1_ID)

    expect(
      await within(await screen.findByRole('dialog')).findByRole('alert'),
    ).toHaveTextContent(ko['cowatch.error.retryLater'])
    expect(
      screen.getByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('자동 참여 뒤 같은 방 주소를 새로 열어도 다시 자동으로 들어가지 않는다', async () => {
    givenReadyExtension()
    const { router } = await returnFromBandLogin(MOCK_ROOM_R1_ID)
    await screen.findByText(ko['cowatch.handoff.done_NETFLIX'])
    const here = router.state.location.href

    // 같은 탭 새로고침 — 메모리는 비고 같은 탭 저장소의 표시는 이미 지워졌다.
    reloadPage()
    setMockSignedIn(true)
    await renderApp({ initialPath: here })

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(1)
  })

  it('회원이 autoJoin=1 주소를 직접 열면 자동으로 들어가지 않는다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    await renderApp({
      initialPath: `${roomPath(MOCK_ROOM_R1_ID)}?autoJoin=1`,
    })

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(joinRequests()).toHaveLength(0)
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it('자동 참여 표시가 다른 방 것이면 들어가지 않고 표시를 지운다', async () => {
    givenReadyExtension()
    givenAutoJoinIntent(MOCK_ROOM_R2_ID)
    setMockSignedIn(true)
    await renderApp({ initialPath: roomPath(MOCK_ROOM_R1_ID) })

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(0)
  })

  it('자동 참여 표시가 10분을 넘겼으면 들어가지 않고 표시를 지운다', async () => {
    givenReadyExtension()
    givenAutoJoinIntent(MOCK_ROOM_R1_ID, Date.now() - 10 * 60 * 1000 - 1)
    setMockSignedIn(true)
    await renderApp({ initialPath: roomPath(MOCK_ROOM_R1_ID) })

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(window.sessionStorage.getItem(AUTO_JOIN_STORAGE_KEY)).toBeNull()
    expect(joinRequests()).toHaveLength(0)
  })

  it('비회원은 그 방의 자동 참여 표시가 있어도 자동으로 들어가지 않는다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    givenAutoJoinIntent(MOCK_ROOM_R1_ID)
    await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    ).toBeEnabled()
    expect(joinRequests()).toHaveLength(0)
  })
})

describe('로비 — 비회원', () => {
  it('비회원이 로비에 들어와도 로그인 창이 뜨지 않는다', async () => {
    await openAsVisitor('/cowatch')
    await screen.findAllByRole('article')

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('비회원 쿠키가 있으면 로비 카드의 참여하기가 확인 없이 비회원으로 들어가 넘긴다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    const { user } = await openAsVisitor('/cowatch')
    const cards = await screen.findAllByRole('article')
    const first = cards[0]
    if (first === undefined) throw new Error('로비 카드가 없다')

    await user.click(within(first).getByRole('button', { name: /참여하기/ }))

    expect(
      await screen.findByText(ko['cowatch.handoff.done_NETFLIX']),
    ).toBeInTheDocument()
    const [join] = joinRequests()
    expect(join !== undefined && isGuestBearer(join.request)).toBe(true)
  })
})

describe('설치 안내 — 채팅방만 이용하기', () => {
  /** PC 크롬인데 확장이 없다 — 설치 안내(W10)가 뜨는 환경이다. */
  function givenMissingExtension() {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({ kind: 'lastError' })
  }

  /** 문서 순서대로인가 — 화면 위에서 아래로 놓인 순서다. */
  function expectInOrder(elements: HTMLElement[]) {
    elements.slice(1).forEach((element, index) => {
      const before = elements[index]
      expect(
        before !== undefined &&
          Boolean(
            before.compareDocumentPosition(element) &
            Node.DOCUMENT_POSITION_FOLLOWING,
          ),
      ).toBe(true)
    })
  }

  it('PC 크롬에서 확장이 없으면 설치 버튼 줄 바로 아래에 또는·채팅방만 이용하기·설명이 오고 크롬 최적화 안내는 맨 아래다', async () => {
    givenMissingExtension()
    await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )

    const chatOnly = await screen.findByRole('button', {
      name: ko['cowatch.install.chatOnly.button'],
    })
    expectInOrder([
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
      screen.getByText(ko['cowatch.install.chatOnly.or']),
      chatOnly,
      screen.getByText(ko['cowatch.install.chatOnly.description']),
      screen.getByText(ko['cowatch.install.missing.footnote']),
    ])
  })

  it('다시 확인 결과 줄은 설치 버튼 줄 바로 아래, 또는보다 위에 생긴다', async () => {
    givenMissingExtension()
    const { user } = await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )
    const recheck = await screen.findByRole('button', {
      name: ko['cowatch.install.missing.recheck'],
    })

    await user.click(recheck)

    expectInOrder([
      recheck,
      await screen.findByText(ko['cowatch.install.notFound']),
      screen.getByText(ko['cowatch.install.chatOnly.or']),
    ])
  })

  /**
   * 확장이 이 규약 번호로 답한다 — 1은 비회원을 모르는 예전 확장(웹 규약 3에서는 누구에게나 업데이트 대상), 2는
   * 비회원을 아는 확장, 5는 웹보다 두 단계 앞선 확장이다.
   */
  function givenExtensionVersion(protocolVersion: number) {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({
      kind: 'reply',
      response: { installed: true, protocolVersion },
    })
  }

  it('비회원이 규약 1 예전 확장으로 오면 업데이트 안내이고 또는·채팅방만 이용하기도 보인다', async () => {
    givenExtensionVersion(1)
    await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )

    expect(
      await screen.findByRole('button', {
        name: ko['cowatch.install.update.now'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['cowatch.install.chatOnly.or']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    ).toBeInTheDocument()
  })

  it('업데이트 안내 맨 아래는 비회원에게는 로그인 문장 없이 패널이 잠깐 닫힌다는 안내만, 회원에게는 지금 그대로다', async () => {
    givenExtensionVersion(1)
    await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )
    expect(
      await screen.findByText(ko['cowatch.install.update.footnoteGuest']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.install.update.footnote']),
    ).not.toBeInTheDocument()

    cleanup()
    givenExtensionVersion(-1)
    setMockSignedIn(true)
    reloadPage()
    await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=update`,
    })
    expect(
      await screen.findByText(ko['cowatch.install.update.footnote']),
    ).toBeInTheDocument()
  })

  it('업데이트 실패의 다시 로그인할 필요는 없어요 알약은 비회원에게는 없고 회원에게는 있다', async () => {
    givenExtensionVersion(-1)
    const visitor = await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=update`,
    )
    await visitor.user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.install.update.now'],
      }),
    )
    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.install.updateFailed.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.install.updateFailed.signedIn']),
    ).not.toBeInTheDocument()

    cleanup()
    reloadPage()
    givenExtensionVersion(-1)
    setMockSignedIn(true)
    await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=update`,
    })
    await userEvent.setup().click(
      await screen.findByRole('button', {
        name: ko['cowatch.install.update.now'],
      }),
    )
    expect(
      await screen.findByText(ko['cowatch.install.updateFailed.signedIn']),
    ).toBeInTheDocument()
  })

  it('새로고침 필요 안내의 로그인 문장은 비회원에게는 빠지고 회원에게는 그대로다 — 방 대상이면 비회원에게는 들어가려던 방 문장만 남는다', async () => {
    // 웹이 뒤처졌다 — 확장 규약이 웹보다 두 단계 앞서 새로고침 필요(R)에 머문다.
    givenExtensionVersion(5)
    await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=reload`,
    )
    expect(
      await screen.findByText(ko['cowatch.install.reload.footnoteGuest']),
    ).toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.install.reload.footnote']),
    ).not.toBeInTheDocument()

    cleanup()
    reloadPage()
    givenExtensionVersion(5)
    await openAsVisitor('/cowatch/install?create=1&reason=reload')
    await screen.findByRole('heading', {
      level: 1,
      name: ko['cowatch.install.reload.title'],
    })
    expect(
      screen.queryByText(ko['cowatch.install.reload.footnoteOther']),
    ).not.toBeInTheDocument()

    cleanup()
    reloadPage()
    givenExtensionVersion(5)
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch/install?create=1&reason=reload' })
    expect(
      await screen.findByText(ko['cowatch.install.reload.footnoteOther']),
    ).toBeInTheDocument()
  })

  it('비회원이 규약 1 예전 확장으로 방에서 참여하면 넘기지 않고 업데이트 안내로 간다', async () => {
    givenExtensionVersion(1)
    setMockGuestCookie(true)
    const { user, router } = await openAsVisitor(roomPath(MOCK_ROOM_R1_ID))

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/install'),
    )
    expect(router.state.location.search).toMatchObject({ reason: 'update' })
    expect(sentOfType('open-room')).toHaveLength(0)
  })

  it.each([
    ['회원', true],
    ['비회원', false],
  ])(
    '비회원을 아는 규약 2 확장이면 %s도 설치 확인이 된다',
    async (_label, isMember) => {
      givenExtensionVersion(2)
      if (isMember) setMockSignedIn(true)
      else setMockGuestCookie(true)
      await renderApp({
        initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
      })

      expect(
        await screen.findByRole('heading', {
          level: 1,
          name: ko['cowatch.install.confirmed.title'],
        }),
      ).toBeInTheDocument()
    },
  )

  it('회원도 규약 1 예전 확장이면 웹 규약 3과 두 단계 차이라 업데이트 안내이고 채팅방만 이용하기가 없다(cowatch-extension#66)', async () => {
    givenExtensionVersion(1)
    setMockSignedIn(true)
    await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    })

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.install.update.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    ).not.toBeInTheDocument()
  })

  it('회원의 업데이트 필요 화면과 방이 아닌 대상인 만들던 방의 설치 안내에는 채팅방만 이용하기가 없다', async () => {
    givenExtensionVersion(-1)
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=update`,
    })
    await screen.findByRole('button', {
      name: ko['cowatch.install.update.now'],
    })
    expect(
      screen.queryByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByText(ko['cowatch.install.chatOnly.or']),
    ).not.toBeInTheDocument()

    givenMissingExtension()
    await router.navigate({ href: '/cowatch/install?create=1&reason=missing' })
    await screen.findByRole('button', {
      name: ko['cowatch.install.missing.recheck'],
    })
    expect(
      screen.queryByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    ).not.toBeInTheDocument()
  })

  it('비회원이 채팅방만 이용하기를 누르면 나이 질문에 네라고 답한 뒤 그 방에 들어가 채팅 화면으로 가고, 새로고침해도 채팅 화면이다', async () => {
    givenMissingExtension()
    const { user, router } = await openAsVisitor(
      `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    )

    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    )
    await ageDialog()
    expect(router.state.location.search).toMatchObject({ chatOnly: 1 })
    await user.click(confirmButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(MOCK_ROOM_R1_ID)}/chat`,
      ),
    )
    expect(router.state.location.search).toMatchObject({ chatOnly: 1 })
    expect(
      await screen.findByRole('log', { name: ko['panel.chat.list'] }),
    ).toBeInTheDocument()
    expect(joinRequests()).toHaveLength(1)
    expect(sentOfType('open-room')).toHaveLength(0)

    await router.invalidate()

    expect(router.state.location.pathname).toBe(
      `${roomPath(MOCK_ROOM_R1_ID)}/chat`,
    )
  })

  it('채팅방만 이용하기로 온 채팅 화면 주소는 새로 열어도 영상 동기화 안내 없이 채팅을 보인다', async () => {
    givenMissingExtension()
    setMockSignedIn(true)
    await renderApp({
      initialPath: `${roomPath(MOCK_ROOM_R1_ID)}/chat?chatOnly=1`,
    })

    expect(
      await screen.findByRole('log', { name: ko['panel.chat.list'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('dialog', {
        name: ko['cowatch.chat.syncNotice.title'],
      }),
    ).not.toBeInTheDocument()
  })

  it('확장을 쓸 수 없는 브라우저의 일반 채팅 화면 진입은 영상 동기화 안내를 먼저 띄운다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: `${roomPath(MOCK_ROOM_R1_ID)}/chat` })

    expect(
      await screen.findByRole('dialog', {
        name: ko['cowatch.chat.syncNotice.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('log', { name: ko['panel.chat.list'] }),
    ).not.toBeInTheDocument()
  })

  it('회원이 채팅방만 이용하기를 누르면 방 카드의 방에 확장 확인 없이 들어가 채팅 화면으로 간다', async () => {
    givenMissingExtension()
    setMockSignedIn(true)
    const { router } = await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    })
    const user = userEvent.setup()
    const button = await screen.findByRole('button', {
      name: ko['cowatch.install.chatOnly.button'],
    })
    // 방 카드가 방을 받은 뒤에 누른다.
    await screen.findByRole('heading', { level: 2 })

    await user.click(button)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(MOCK_ROOM_R1_ID)}/chat`,
      ),
    )
    expect(router.state.location.search).toMatchObject({ chatOnly: 1 })
    expect(joinRequests()).toHaveLength(1)
  })

  it('PC 크롬에서 chatOnly 없이 채팅 화면 주소로 오면 방 모달로 돌려보낸다', async () => {
    givenMissingExtension()
    setMockGuestCookie(true)
    const { router } = await openAsVisitor(`${roomPath(MOCK_ROOM_R1_ID)}/chat`)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(roomPath(MOCK_ROOM_R1_ID)),
    )
  })

  it('chatOnly로 연 방 모달은 PC 크롬이라도 채팅으로 참여 버튼과 확장 없이 참여한다는 안내를 보인다', async () => {
    givenReadyExtension()
    setMockGuestCookie(true)
    await openAsVisitor(`${roomPath(MOCK_ROOM_R1_ID)}?chatOnly=1`)

    expect(
      await screen.findByRole('button', { name: ko['cowatch.room.chatJoin'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['cowatch.install.chatOnly.description']),
    ).toBeInTheDocument()
  })
})
