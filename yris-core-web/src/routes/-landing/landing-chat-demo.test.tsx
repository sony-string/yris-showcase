import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { guideAnime } from '@/mocks/handlers'
import { setMockVisitorCookie } from '@/mocks/visitor'
import { LOGIN_RETURN_STORAGE_KEY } from '@/lib/login-return'
import { givenAnonymous } from '@/test/chat-page'
import { renderApp } from '@/test/test-utils'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { Language } from '@/lib/i18n'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'
import { CHAINSAW_MAN_DEMO } from './demos/chainsaw-man'
import { FRIEREN_DEMO } from './demos/frieren'

/**
 * 랜딩 가이드 챗봇 데모 (SPEC-FDH-306 §4 케이스 2~8 · 10~16 · 28~30) — 작품을 고르고 단추만 눌러 1화 기준
 * 저장 대화를 끝까지 보고, 끝 갈래로 그 작품 가이드나 작품 검색으로 넘어가 가이드 챗봇 패널을 연다.
 *
 * 챗봇 말(점 셋 0.6초)과 저장 답(대기 1.1초 · 40ms마다 3글자)은 타이머로 재생한다 — 흐름만 보는 케이스는
 * 움직임 줄이기로 바로 보이게 하고, 재생을 보는 케이스는 가짜 시계를 잘게 넘긴다.
 */

const GUIDE_EPISODE_1 = `/anime/${guideAnime.landingDemoId}/guide/1/1`
const DEMO_LABEL = ko['landing.guide.chat.panelLabel']
const FLOW = {
  pick: ko['landing.guide.chat.flow.pick'],
  more: ko['landing.guide.chat.flow.more'],
  confirm: '1화는 봤어요?',
  yes: '네, 1화 봤어요',
  notYet: ko['landing.guide.chat.flow.notYet'],
  pickAnother: ko['landing.guide.chat.flow.pickAnother'],
  findAnime: ko['landing.guide.chat.flow.findAnime'],
  restart: ko['landing.guide.chat.flow.restart'],
  guard: '1화 뒤 이야기는 꺼내지 않았어요. 본 화를 바꾸면 거기까지 답해요.',
}
const [FERN_QA, FRIEREN_SPOILER_QA] = FRIEREN_DEMO.questions
const FERN = FERN_QA.question.ko
const FERN_ANSWER = FERN_QA.answer.ko
const FRIEREN_SPOILER = FRIEREN_SPOILER_QA.question.ko
const FRIEREN_MORE = '프리렌 다른 화도 물어보기'

let requestPaths: string[]

beforeEach(() => {
  requestPaths = []
  server.events.on('request:start', ({ request }) => {
    requestPaths.push(new URL(request.url).pathname)
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
  setReducedMotion(false)
})

function chatRequests() {
  return requestPaths.filter((path) => path.includes('/v1/chat/'))
}

function setReducedMotion(isReduced: boolean) {
  window.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: isReduced && query === '(prefers-reduced-motion: reduce)',
      media: query,
      onchange: null,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    }) as MediaQueryList
}

function useFakeClock() {
  vi.useFakeTimers({
    shouldAdvanceTime: true,
    toFake: ['setTimeout', 'clearTimeout'],
  })
}

/** 가짜 시계를 잘게 넘긴다 — 재생은 한 걸음마다 다음 타이머를 렌더 뒤에 새로 건다. */
function advance(ms: number) {
  for (let elapsed = 0; elapsed < ms; elapsed += 20) {
    act(() => vi.advanceTimersByTime(20))
  }
}

async function renderDemo(language: Language = 'ko') {
  const app = await renderApp({ initialPath: '/landing', language })
  return { ...app, user: userEvent.setup() }
}

function panel() {
  return within(screen.getByRole('group', { name: DEMO_LABEL }))
}

function button(name: string) {
  return panel().getByRole('button', { name })
}

/** 작품 캐러셀 — 작품 카드와 「다른 작품도 찾아보기」(꺾쇠 단추는 뺀다). */
function carouselCards() {
  return within(
    panel().getByRole('region', {
      name: ko['landing.guide.chat.flow.carouselLabel'],
    }),
  )
    .getAllByRole('button')
    .filter((element) => !element.hasAttribute('aria-controls'))
}

/** 움직임 줄이기에서 고른 작품으로 대화 끝(끝 갈래)까지 간다. */
async function playToEnd(
  user: ReturnType<typeof userEvent.setup>,
  work = FRIEREN_DEMO,
) {
  await user.click(button(work.title.ko))
  await user.click(button(FLOW.yes))
  await user.click(button(work.questions[0].question.ko))
  await user.click(button(work.questions[1].question.ko))
}

function chatPanel() {
  return screen.findByRole('complementary', { name: ko['chat.title'] })
}

/** 데이터 영역에 들어간 그 이름의 이벤트 매개변수 — 들어간 순서대로. */
function eventsNamed(name: string): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params]
      : [],
  )
}

describe('랜딩 챗봇 데모 — 작품 고르기와 대화', () => {
  it('케이스 2 — 처음 패널은 「아래 작품 중에 본 것 있어요?」와 작품 카드 넷(랜딩이 고른 작품이 첫째) · 「다른 작품도 찾아보기」뿐이고, 아래 칸 단추와 기준 배지가 없다', async () => {
    await renderDemo()

    expect(panel().getByText(FLOW.pick)).toBeInTheDocument()
    expect(carouselCards()).toStrictEqual(
      [
        '장송의 프리렌',
        '체인소 맨',
        '주술회전',
        '사이버펑크: 엣지러너',
        FLOW.more,
      ].map(button),
    )
    expect(
      panel().queryByRole('button', { name: FLOW.yes }),
    ).not.toBeInTheDocument()
    expect(panel().queryByText('S1 · 1화 기준')).not.toBeInTheDocument()
  })

  it('케이스 3 — 작품 카드를 누르면 그 작품 이름이 내 말로 남고 챗봇이 「1화는 봤어요?」를 묻고, 헤더에 작품 이름이 붙는다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await user.click(button(CHAINSAW_MAN_DEMO.title.ko))

    expect(panel().queryByRole('region')).not.toBeInTheDocument()
    expect(panel().getAllByText(CHAINSAW_MAN_DEMO.title.ko)).toHaveLength(2)
    expect(panel().getByText(FLOW.confirm)).toBeInTheDocument()
    expect(button(FLOW.yes)).toBeInTheDocument()
    expect(button(FLOW.notYet)).toBeInTheDocument()
  })

  it('케이스 4 — 끝까지 누르면 기준 줄이 서고, 저장 답 둘이 대기 줄 → 스트리밍 → 답 전문 · 「조각 n개 참조」 · 근거 칩으로 나온 뒤 막힘 안내와 끝 갈래가 서며, 챗봇 API는 부르지 않는다', async () => {
    useFakeClock()
    const { user } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    advance(700)
    await user.click(button(FLOW.yes))
    advance(700)
    for (const text of [
      'S1 · 1화 기준',
      '해당 화 내용까지 답변1',
      '데모는 1화 고정',
    ]) {
      expect(screen.getByRole('group', { name: DEMO_LABEL })).toHaveTextContent(
        text,
      )
    }
    expect(
      panel().queryByRole('button', { name: '회차 변경' }),
    ).not.toBeInTheDocument()

    await user.click(button(FERN))
    expect(
      panel().getByText('시즌 1 · 1화까지의 내용에서 찾고 있어요'),
    ).toBeInTheDocument()
    advance(1200)
    expect(
      panel().getByText('시즌 1 · 1화까지의 내용으로 답하는 중'),
    ).toBeInTheDocument()
    expect(panel().queryByText(FERN_ANSWER)).not.toBeInTheDocument()
    advance(4000)
    expect(panel().getByText(FERN_ANSWER)).toBeInTheDocument()
    expect(
      panel().getByText('시즌 1 · 1화 이하 조각 1개 참조'),
    ).toBeInTheDocument()
    expect(
      panel()
        .getAllByRole('link')
        .map((link) => link.textContent),
    ).toStrictEqual(['인물 관계도 · 1화'])

    await user.click(button(FRIEREN_SPOILER))
    advance(6000)
    expect(panel().getByText(FLOW.guard)).toBeInTheDocument()
    expect(button(FRIEREN_MORE)).toBeInTheDocument()
    expect(button(FLOW.findAnime)).toBeInTheDocument()
    expect(button(FLOW.restart)).toBeInTheDocument()
    expect(chatRequests()).toStrictEqual([])
  })

  it('케이스 5 — 「아직이요」면 1화를 봤다고 치고 이어 가며 인물 질문 곁에 「다른 작품 고르기」를 두고, 누르면 처음 패널로 돌아간다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    await user.click(button(FLOW.notYet))

    expect(
      panel().getByText(
        '그럼 1화를 봤다고 치고 해 볼게요. 1화까지만 보고 답해요.',
      ),
    ).toBeInTheDocument()
    expect(button(FERN)).toBeInTheDocument()

    await user.click(button(FLOW.pickAnother))
    expect(carouselCards()).toHaveLength(5)
  })

  it('케이스 6 — 챗봇이 말을 꺼내는 동안과 답을 흘리는 동안은 아래 칸 단추가 없고, 끝나면 다음 단계 단추가 선다', async () => {
    useFakeClock()
    const { user } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    expect(
      panel().queryByRole('button', { name: FLOW.yes }),
    ).not.toBeInTheDocument()
    advance(700)
    await user.click(button(FLOW.yes))
    advance(700)
    await user.click(button(FERN))
    advance(1200)
    expect(
      panel().queryByRole('button', { name: FRIEREN_SPOILER }),
    ).not.toBeInTheDocument()
    advance(4000)
    expect(button(FRIEREN_SPOILER)).toBeInTheDocument()
  })

  it('케이스 7 — 움직임 줄이기면 챗봇 말과 저장 답이 기다림 · 스트리밍 없이 바로 보인다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    expect(panel().getByText(FLOW.confirm)).toBeInTheDocument()
    await user.click(button(FLOW.yes))
    await user.click(button(FERN))

    expect(panel().getByText(FERN_ANSWER)).toBeInTheDocument()
  })

  it('케이스 8 — 표시 언어가 영어면 챗봇 말 · 단추 · 저장 문답이 영어 번들 값이다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo('en')
    const demo = within(
      screen.getByRole('group', { name: en['landing.guide.chat.panelLabel'] }),
    )

    expect(demo.getByText(en['landing.guide.chat.flow.pick'])).toBeVisible()
    await user.click(demo.getByRole('button', { name: FRIEREN_DEMO.title.en }))
    expect(demo.getByText('Have you watched Ep. 1?')).toBeInTheDocument()
    await user.click(demo.getByRole('button', { name: "Yes, I've seen Ep. 1" }))
    await user.click(demo.getByRole('button', { name: FERN_QA.question.en }))

    expect(demo.getByText(FERN_QA.answer.en)).toBeInTheDocument()
  })

  it('케이스 10 — 저장 답의 근거 칩을 누르면 그 작품 1화 가이드의 그 블록으로 옮긴다', async () => {
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    await user.click(button(FLOW.yes))
    await user.click(button(FERN))
    await user.click(panel().getByRole('link', { name: '인물 관계도 · 1화' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(GUIDE_EPISODE_1),
    )
    expect(router.state.location.hash).toBe('character-graph')
  })

  it('케이스 14 — 끝에서 「처음부터 다시」를 누르면 처음 패널로 돌아간다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FLOW.restart))

    expect(carouselCards()).toHaveLength(5)
    expect(panel().getAllByText(FLOW.pick)).toHaveLength(1)
  })

  it('케이스 15 — 첫 작품 카드만 회차 띠의 다음 칸처럼 통통 튄다(움직임 줄이기면 CSS가 끈다)', async () => {
    await renderDemo()

    const animated = carouselCards().map((card) =>
      card.classList.contains('motion-safe:animate-landing-hop'),
    )
    expect(animated).toStrictEqual([true, false, false, false, false])
  })
})

describe('랜딩 챗봇 데모 — 끝 갈래', () => {
  it('케이스 11 — 「<작품> 다른 화도 물어보기」를 누르면 그 작품 가이드로 옮기고 챗봇 패널이 열려 있다', async () => {
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FRIEREN_MORE))

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(GUIDE_EPISODE_1),
    )
    expect(await chatPanel()).toBeInTheDocument()
  })

  it('케이스 12 — 「다른 애니메이션 찾아보기」를 누르면 가이드 목록 검색 칸에 초점이 가고, 그 뒤 처음 연 가이드에서만 챗봇 패널이 열린다', async () => {
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FLOW.findAnime))

    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
    await waitFor(() => expect(document.activeElement?.tagName).toBe('INPUT'))
    expect(useChatPanelStore.getState().openAnimeId).toBeNull()

    await act(() => router.navigate({ to: GUIDE_EPISODE_1 }))
    expect(await chatPanel()).toBeInTheDocument()

    act(() => useChatPanelStore.getState().close())
    await act(() =>
      router.navigate({
        to: `/anime/${guideAnime.landingDemoId}/guide/1/2`,
      }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/anime/${guideAnime.landingDemoId}/guide/1/2`,
      ),
    )
    expect(useChatPanelStore.getState().openAnimeId).toBeNull()
  })

  it('케이스 13 — 질문 하나를 이미 쓴 방문자가 끝 갈래로 연 패널에는 로그인 카드가 서고, 「로그인」을 누르면 지금 회차 주소로 복귀 기록을 남기고 가이드 맥락의 로그인 창을 연다', async () => {
    givenAnonymous()
    setMockVisitorCookie('6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b')
    server.use(
      http.get('*/v1/chat/conversation/:animeId', () =>
        HttpResponse.json({
          conversations: [],
          nextCursor: null,
          usage: { canAsk: false },
        }),
      ),
    )
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FRIEREN_MORE))
    const opened = within(await chatPanel())
    await opened.findByText(ko['chat.visitor.limit'])

    await user.click(
      opened.getByRole('button', { name: ko['chat.login.button'] }),
    )
    const saved = window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)
    expect(saved === null ? null : JSON.parse(saved).to).toBe(
      router.state.location.pathname,
    )
    expect(
      await screen.findByText(
        (_, element) =>
          element?.tagName === 'H2' &&
          element.textContent === ko['auth.login.guide.title'],
      ),
    ).toBeInTheDocument()
  })

  it('케이스 16 — 가이드로 옮긴 뒤 뒤로 가면 데모는 처음 패널부터 다시 시작한다', async () => {
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FRIEREN_MORE))
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(GUIDE_EPISODE_1),
    )
    act(() => router.history.back())

    await waitFor(() => expect(carouselCards()).toHaveLength(5))
  })
})

describe('랜딩 챗봇 데모 — GA', () => {
  it('케이스 28 — 작품 카드 · 질문 단추는 landing_cta_click(chat_pick_<작품> · chat_who · chat_spoiler)을 한 번씩 보내고, 「네, 1화 봤어요」는 보내지 않는다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await playToEnd(user, CHAINSAW_MAN_DEMO)

    expect(eventsNamed('landing_cta_click')).toStrictEqual([
      { cta_id: 'chat_pick_chainsaw-man', layout: 'pc' },
      { cta_id: 'chat_who', layout: 'pc' },
      { cta_id: 'chat_spoiler', layout: 'pc' },
    ])
  })

  it('케이스 28 — 「다른 작품도 찾아보기」는 landing_cta_click(chat_pick_more)을 보내고 가이드 목록으로 옮긴다', async () => {
    const { user, router } = await renderDemo()

    await user.click(button(FLOW.more))

    expect(eventsNamed('landing_cta_click')).toStrictEqual([
      { cta_id: 'chat_pick_more', layout: 'pc' },
    ])
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))
  })

  it('케이스 29 — 「<작품> 다른 화도 물어보기」는 누를 때 landing_cta_click(chat_more_episodes)을, 가이드에서 패널이 열릴 때 chat_open(landing_demo)을 한 번 보낸다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FRIEREN_MORE))

    expect(eventsNamed('landing_cta_click').at(-1)).toStrictEqual({
      cta_id: 'chat_more_episodes',
      layout: 'pc',
    })
    await chatPanel()
    expect(eventsNamed('chat_open')).toStrictEqual([
      {
        chat_type: 'guide',
        anime_id: FRIEREN_DEMO.animeId,
        open_method: 'landing_demo',
      },
    ])
  })

  it('케이스 29 — 「다른 애니메이션 찾아보기」는 landing_cta_click(chat_find_anime)을 보내고, chat_open(landing_demo)은 그 뒤 가이드가 열릴 때 한 번 보낸다', async () => {
    setReducedMotion(true)
    const { user, router } = await renderDemo()

    await playToEnd(user)
    await user.click(button(FLOW.findAnime))
    await waitFor(() => expect(router.state.location.pathname).toBe('/anime'))

    expect(eventsNamed('landing_cta_click').at(-1)).toStrictEqual({
      cta_id: 'chat_find_anime',
      layout: 'pc',
    })
    expect(eventsNamed('chat_open')).toStrictEqual([])

    await act(() => router.navigate({ to: GUIDE_EPISODE_1 }))
    await chatPanel()
    expect(eventsNamed('chat_open')).toStrictEqual([
      {
        chat_type: 'guide',
        anime_id: guideAnime.landingDemoId,
        open_method: 'landing_demo',
      },
    ])
  })

  it('케이스 30 — 저장 답의 근거 칩을 누르면 landing_cta_click(chat_evidence)을 보낸다', async () => {
    setReducedMotion(true)
    const { user } = await renderDemo()

    await user.click(button(FRIEREN_DEMO.title.ko))
    await user.click(button(FLOW.yes))
    await user.click(button(FERN))
    await user.click(panel().getByRole('link', { name: '인물 관계도 · 1화' }))

    expect(eventsNamed('landing_cta_click').at(-1)).toStrictEqual({
      cta_id: 'chat_evidence',
      layout: 'pc',
    })
  })
})
