import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { MOCK_GUEST, setMockGuestCookie } from '@/mocks/guest'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { getMockCowatchRooms, MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { i18n } from '@/lib/i18n'
import { pageTypeOf } from '@/lib/page-view'
import { useAuthStore } from '@/stores/auth-store'
import {
  clearUserAgentData,
  givenReadyExtension,
  installTestExtension,
  setUserActivation,
  setUserAgentData,
} from '@/test/fake-extension'
import {
  chatSnapshot,
  connectChat,
  fullState,
  HOST,
  openChat,
  OTHER,
  positionOf,
  restMessage,
} from '@/test/cowatch/chat-screen'
import { createFakePopup, removeFakePopups } from '@/test/cowatch/fake-popup'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { setMatchingMediaQueries } from '@/test/match-media'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import ko from '@/locales/ko.json'

/**
 * 같이보기 방문 분석(seo-analytics-setup.md §5 「같이보기」) — 참여 경로·참여 신원·참여 방식, 방 모달 나이 질문,
 * 웹 채팅 화면의 화면 조회·영상 동기화 안내·메시지·넷플릭스 열기·띄우기·신고·차단.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  removeFakePopups()
  delete window.documentPictureInPicture
  vi.restoreAllMocks()
})

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

const roomPath = (roomId: string) => `/cowatch/rooms/${roomId}`

function joinName(roomId: string) {
  const room = getMockCowatchRooms().find(
    (candidate) => candidate.roomId === roomId,
  )
  if (room === undefined) throw new Error(`목에 방 ${roomId}가 없다`)
  return i18n.t('cowatch.room.joinLabel', { title: room.title })
}

function bannerRegion() {
  return screen.getByRole('region', { name: ko['mainBanner.label'] })
}

/** 메인 공지 배너(lg 이상) 방 장의 「참여하기」. */
function bigCardJoin(roomId: string) {
  return within(bannerRegion()).getByRole('button', { name: joinName(roomId) })
}

/** 메인을 열고 방 장이 뜰 때까지 기다린다 — 마우스를 올려 두어 자동 넘김이 앞 장을 바꾸지 않게 한다. */
async function openMain({ signedIn = true } = {}) {
  setMockSignedIn(signedIn)
  if (!signedIn) useAuthStore.getState().clear()
  setMatchingMediaQueries([BANNER_WIDE_QUERY])
  const rendered = await renderApp({ initialPath: '/' })
  const user = userEvent.setup()
  await user.hover(
    await screen.findByRole('region', { name: ko['mainBanner.label'] }),
  )
  await within(bannerRegion()).findAllByRole('button', {
    name: joinName(MOCK_ROOM_R1_ID),
  })
  return { ...rendered, user }
}

function ageDialog() {
  return screen.findByRole('dialog', { name: ko['cowatch.guest.age.title'] })
}

describe('참여 — 방문 분석', () => {
  it('메인 카드로 온 처음 비회원이 나이 질문에 네라고 답해 들어가면 참여 경로는 메인(home)이고 비회원·확장 참여로 센다', async () => {
    givenReadyExtension()
    const { user } = await openMain({ signedIn: false })

    await user.click(bigCardJoin(MOCK_ROOM_R1_ID))
    await ageDialog()
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.confirm'] }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_room_join')).toHaveLength(1),
    )
    expect(eventsNamed('cowatch_room_join')[0]).toMatchObject({
      join_from: 'home',
      participant: 'guest',
      join_mode: 'extension',
    })
    expect(eventsNamed('cowatch_age_gate')).toStrictEqual([
      { result_status: 'shown' },
      { result_status: 'confirm' },
    ])
  })

  it('메인 큰 카드 본문으로 방 모달에 가서 참여하기를 눌러도 참여 경로는 메인(home)이다', async () => {
    givenReadyExtension()
    const { user } = await openMain()
    const room = getMockCowatchRooms().find(
      (candidate) => candidate.roomId === MOCK_ROOM_R1_ID,
    )
    if (room === undefined) throw new Error('목에 방 R1이 없다')

    await user.click(
      within(bannerRegion()).getByRole('link', { name: room.title }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('button', { name: ko['cowatch.room.join'] }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_room_join')).toHaveLength(1),
    )
    expect(eventsNamed('cowatch_room_join')[0]).toMatchObject({
      join_from: 'home',
      participant: 'member',
    })
  })

  it('PC 크롬 밖의 회원이 메인 카드로 들어가면 웹 채팅 참여(chat_web)로 센다', async () => {
    givenReadyExtension()
    clearUserAgentData()
    const { user, router } = await openMain()

    await user.click(bigCardJoin(MOCK_ROOM_R1_ID))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(MOCK_ROOM_R1_ID)}/chat`,
      ),
    )
    expect(eventsNamed('cowatch_room_join')).toHaveLength(1)
    expect(eventsNamed('cowatch_room_join')[0]).toMatchObject({
      join_from: 'home',
      participant: 'member',
      join_mode: 'chat_web',
    })
  })

  it('설치 안내의 채팅방만 이용하기로 들어간 비회원은 참여 경로가 설치 안내이고 채팅방만 이용(chat_only)으로 센다', async () => {
    setUserAgentData()
    setUserActivation(true)
    installTestExtension({ kind: 'lastError' })
    setMockSignedIn(false)
    const { router } = await renderApp({
      initialPath: `/cowatch/install?room=${MOCK_ROOM_R1_ID}&reason=missing`,
    })
    const user = userEvent.setup()

    await user.click(
      await screen.findByRole('button', {
        name: ko['cowatch.install.chatOnly.button'],
      }),
    )
    await ageDialog()
    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.confirm'] }),
    )

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `${roomPath(MOCK_ROOM_R1_ID)}/chat`,
      ),
    )
    expect(eventsNamed('cowatch_room_join')).toHaveLength(1)
    expect(eventsNamed('cowatch_room_join')[0]).toMatchObject({
      join_from: 'install',
      participant: 'guest',
      join_mode: 'chat_only',
    })
  })

  it('표시 없이 연 방 주소에서 들어가면 참여 경로는 room_link다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    await renderApp({ initialPath: roomPath(MOCK_ROOM_R1_ID) })
    const user = userEvent.setup()

    await user.click(
      await screen.findByRole('button', { name: ko['cowatch.room.join'] }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_room_join')).toHaveLength(1),
    )
    expect(eventsNamed('cowatch_room_join')[0]).toMatchObject({
      join_from: 'room_link',
      participant: 'member',
      join_mode: 'extension',
    })
  })
})

describe('나이 질문 — 방문 분석', () => {
  async function openAgeQuestion() {
    setMockSignedIn(false)
    await renderApp({ initialPath: roomPath(MOCK_ROOM_R1_ID) })
    await ageDialog()
    return userEvent.setup()
  }

  it('아니요를 누르면 질문이 뜬 것과 만 14세 미만을 센다', async () => {
    const user = await openAgeQuestion()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.under'] }),
    )

    expect(eventsNamed('cowatch_age_gate')).toStrictEqual([
      { result_status: 'shown' },
      { result_status: 'underage' },
    ])
  })

  it('네를 눌렀는데 비회원 토큰을 받지 못하면 실패로 센다', async () => {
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
    const user = await openAgeQuestion()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.confirm'] }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_age_gate')).toStrictEqual([
        { result_status: 'shown' },
        { result_status: 'fail' },
      ]),
    )
  })

  it('이미 회원이에요? 로그인을 누르면 회원 로그인으로 세고 로그인 창의 진입점은 나이 질문이다', async () => {
    const user = await openAgeQuestion()

    await user.click(
      screen.getByRole('button', { name: ko['cowatch.guest.age.memberLogin'] }),
    )

    expect(eventsNamed('cowatch_age_gate')).toStrictEqual([
      { result_status: 'shown' },
      { result_status: 'member_login' },
    ])
    expect(eventsNamed('login_modal_open')).toStrictEqual([
      { entry_point: 'cowatch_age_gate' },
    ])
  })
})

describe('웹 채팅 화면 — 방문 분석', () => {
  const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })

  it('채팅 화면 조회는 page_type cowatch_chat이고, 영상 동기화 안내의 확인을 센다', async () => {
    const { router } = await openChat()

    expect(pageTypeOf(router)).toBe('cowatch_chat')
    expect(eventsNamed('cowatch_sync_notice')).toStrictEqual([
      { result_status: 'confirm' },
    ])
  })

  it('영상 동기화 안내에서 뒤로를 누르면 back으로 센다', async () => {
    await openChat({ closeSyncNotice: false })
    const notice = await screen.findByRole('dialog', {
      name: ko['cowatch.chat.syncNotice.title'],
    })

    await userEvent.click(
      within(notice).getByRole('button', {
        name: ko['panel.toLobby'],
      }),
    )

    expect(eventsNamed('cowatch_sync_notice')).toStrictEqual([
      { result_status: 'back' },
    ])
  })

  it('메시지를 보내면 회원 메시지로 한 번 세고 글은 싣지 않는다', async () => {
    const user = userEvent.setup()
    await openChat()
    await connectChat()

    await user.type(
      screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
      '이 장면 좋다{Enter}',
    )

    expect(eventsNamed('cowatch_chat_send')).toStrictEqual([
      { participant: 'member' },
    ])
  })

  it('넷플릭스에서 열기를 누르면 cowatch_ott_open(netflix)을 보낸다', async () => {
    const state = fullState()
    await openChat({
      sync: state,
      snapshot: chatSnapshot({ sync: positionOf(state) }),
    })
    await connectChat()
    const card = screen.getByRole('region', {
      name: ko['cowatch.chat.card.label'],
    })
    await within(card).findByRole('timer')
    const preventNavigation = (event: Event) => event.preventDefault()
    document.addEventListener('click', preventNavigation)

    await userEvent.click(within(card).getByRole('link'))

    document.removeEventListener('click', preventNavigation)
    expect(eventsNamed('cowatch_ott_open')).toStrictEqual([
      { link_provider: 'netflix' },
    ])
  })

  it('PiP로 띄우면 열림으로, 새 창이 막히면 막힘으로 센다', async () => {
    const popup = createFakePopup()
    window.documentPictureInPicture = {
      requestWindow: vi.fn(async () => popup.window),
    }
    vi.spyOn(window, 'open').mockReturnValue(null)
    await openChat()
    await connectChat()
    await screen.findByRole('timer')

    await userEvent.click(
      screen.getByRole('button', { name: ko['cowatch.chat.popout.window'] }),
    )
    await userEvent.click(
      screen.getByRole('button', { name: ko['cowatch.chat.popout.pip'] }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_chat_popout')).toStrictEqual([
        { open_method: 'window', open_result: 'blocked' },
        { open_method: 'pip', open_result: 'opened' },
      ]),
    )
  })

  it('메시지를 신고하고 사용자를 차단하면 신고 한 번 · 차단 한 번을 센다', async () => {
    const user = userEvent.setup()
    await openChat({
      messages: { messages: [restMessage(1, OTHER, '오프닝 좋다')] },
    })
    await connectChat()
    await within(log()).findByText('오프닝 좋다')

    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    await user.click(
      within(screen.getByRole('menu')).getByRole('menuitem', {
        name: ko['panel.chat.report.menu'],
      }),
    )
    const report = await screen.findByRole('dialog', {
      name: ko['panel.chat.report.title'],
    })
    await user.click(
      within(report).getByRole('radio', {
        name: ko['panel.chat.report.reason.SPOILER'],
      }),
    )
    await user.click(
      within(report).getByRole('button', {
        name: ko['panel.chat.report.submit'],
      }),
    )
    await waitFor(() =>
      expect(eventsNamed('cowatch_chat_report')).toStrictEqual([{}]),
    )

    await user.keyboard('{Escape}')
    await user.click(
      within(log()).getByRole('button', { name: OTHER.nickname }),
    )
    await user.click(
      within(screen.getByRole('menu')).getByRole('menuitem', {
        name: ko['panel.chat.block.menu'],
      }),
    )
    const block = await screen.findByRole('dialog', {
      name: ko['panel.chat.block.title'],
    })
    await user.click(
      within(block).getByRole('button', {
        name: ko['panel.chat.block.confirm'],
      }),
    )

    await waitFor(() =>
      expect(eventsNamed('cowatch_chat_block')).toStrictEqual([{}]),
    )
  })
  it('비회원이 채팅 화면 안내 카드의 로그인을 누르면 메시지는 비회원으로 세고 로그인 창의 진입점은 채팅 화면이다', async () => {
    const user = userEvent.setup()
    setMockGuestCookie(true)
    await openChat({
      signedIn: false,
      snapshot: chatSnapshot({
        me: { userId: MOCK_GUEST.userId, isHost: false },
        members: [
          HOST,
          OTHER,
          {
            userId: MOCK_GUEST.userId,
            nickname: MOCK_GUEST.nickname,
            nicknameCode: MOCK_GUEST.nicknameCode,
          },
        ],
      }),
    })
    await connectChat(undefined, '0,0', MOCK_GUEST.userId)
    await screen.findByText(ko['cowatch.guest.band.message'])

    await user.type(
      screen.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
      '안녕하세요{Enter}',
    )
    await user.click(
      screen.getByRole('button', {
        name: ko['cowatch.guest.band.login'],
        description: ko['cowatch.guest.band.message'],
      }),
    )

    expect(eventsNamed('cowatch_chat_send')).toStrictEqual([
      { participant: 'guest' },
    ])
    expect(eventsNamed('login_modal_open')).toStrictEqual([
      { entry_point: 'cowatch_chat' },
    ])
  })
})
