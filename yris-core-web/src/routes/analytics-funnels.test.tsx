import { describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ndjsonResponse } from '@/mocks/chat'
import { setMockVisitorCookie } from '@/mocks/visitor'
import { errorLine, onChatSend, startLine } from '@/test/chat-fixtures'
import {
  ask,
  askFromBar,
  givenAnonymous,
  givenSignedIn,
  openPanel,
  renderGuide,
} from '@/test/chat-page'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import { useSignupFunnelStore } from '@/stores/signup-funnel-store'
import ko from '@/locales/ko.json'

/**
 * 방문 분석 퍼널 — 작품 추가 요청 · 회원가입 · 가이드 챗봇 · 랜딩의 단계 이벤트가 데이터 영역에 들어가는가
 * (트래킹 플랜 `yris-docs/story/fdh-115-seo-ga-세팅/seo-analytics-setup.md` §5).
 */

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

const LOGIN_START_KEY = 'yris.analytics.loginStart'
const VISITOR_ID = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'

describe('작품 추가 요청', () => {
  it('결과 없음에서 요청을 누르면 기다리던 검색을 먼저 보내고, 폼 열람과 접수에 출발점을 싣는다', async () => {
    server.use(http.get('*/v1/anime', () => HttpResponse.json({ items: [] })))
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/anime?q=원피스' })

    // 결과를 보자마자 누른다 — 1초 대기 중인 검색이 화면을 떠나며 취소되지 않아야 한다.
    await user.click(
      await screen.findByRole('button', {
        name: ko['anime.search.requestCta'],
      }),
    )

    expect(eventsNamed('search')).toEqual([
      { search_term: '원피스', result_count: 0, search_from: 'anime_list' },
    ])
    expect(eventsNamed('anime_request_click')).toEqual([
      { click_from: 'search_empty' },
    ])
    await waitFor(() => expect(router.state.location.pathname).toBe('/support'))
    await waitFor(() => {
      expect(eventsNamed('inquiry_form_view')).toEqual([
        {
          inquiry_category: 'anime-request',
          view_from: 'anime_list',
          title_prefilled: true,
        },
      ])
    })

    await user.click(
      screen.getByRole('button', { name: ko['support.submit.anime-request'] }),
    )
    await waitFor(() => {
      expect(eventsNamed('inquiry_submit')).toEqual([
        {
          inquiry_category: 'anime-request',
          view_from: 'anime_list',
          title_prefilled: true,
        },
      ])
    })
  })

  it('필수 칸을 비우고 제출하면 validation으로 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/support?category=anime-request' })

    await user.click(
      await screen.findByRole('button', {
        name: ko['support.submit.anime-request'],
      }),
    )

    expect(eventsNamed('inquiry_form_view')).toEqual([
      expect.objectContaining({ view_from: 'direct', title_prefilled: false }),
    ])
    expect(eventsNamed('inquiry_submit_fail')).toEqual([
      { inquiry_category: 'anime-request', fail_reason: 'validation' },
    ])
  })
})

describe('회원가입', () => {
  it('로그인 창을 열고 로그인하지 않고 닫으면 연 안내와 닫은 화면을 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/' })

    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: ko['common.close'],
      }),
    )

    expect(eventsNamed('login_modal_open')).toEqual([
      { entry_point: 'account_menu' },
    ])
    expect(eventsNamed('login_modal_close')).toEqual([{ modal_stage: 'login' }])
  })

  it('Google에서 돌아와 약관 동의 화면을 보면 시작한 안내를 싣고, 시작 표시는 지우지 않는다', async () => {
    window.sessionStorage.setItem(LOGIN_START_KEY, 'guide_chat')
    await renderApp({ initialPath: '/?auth=consent_required' })

    await screen.findByRole('dialog')
    expect(eventsNamed('signup_consent_view')).toEqual([
      { entry_point: 'guide_chat' },
    ])
    expect(window.sessionStorage.getItem(LOGIN_START_KEY)).toBe('guide_chat')
  })

  it('프로필 단계를 「나중에」로 그만두면 그 단계를 센다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    await renderApp({ initialPath: '/' })

    act(() => useSignupFunnelStore.getState().openIntro())
    await user.click(
      await screen.findByRole('button', { name: ko['funnel.intro.later'] }),
    )

    expect(eventsNamed('signup_profile_step')).toEqual([{ step: 'intro' }])
    expect(eventsNamed('signup_profile_dismiss')).toEqual([{ step: 'intro' }])
  })
})

describe('가이드 챗봇', () => {
  it('비회원이 입력바로 질문 하나를 보내고 다 쓰면 여는 방법과 한도 소진을 센다 — 질문은 글자 수만 싣는다', async () => {
    givenAnonymous()
    setMockVisitorCookie(VISITOR_ID)
    const user = userEvent.setup()
    await renderGuide()

    await askFromBar(user, '힘멜은 왜 웃어?')

    expect(
      await screen.findByText(ko['chat.visitor.limit']),
    ).toBeInTheDocument()
    expect(eventsNamed('chat_open')).toEqual([
      {
        chat_type: 'guide',
        anime_id: 501,
        open_method: 'question_submit',
        question_length: 9,
      },
    ])
    expect(eventsNamed('chat_send')).toHaveLength(1)
    expect(eventsNamed('chat_quota_exhausted')).toEqual([
      { chat_type: 'guide' },
    ])
  })

  it('답을 만들다 서버가 멈추면 aborted로 센다', async () => {
    givenSignedIn()
    onChatSend(() => ndjsonResponse([startLine(), errorLine(1)]))
    const user = userEvent.setup()
    await renderGuide()

    await openPanel(user)
    await ask(user, '힘멜은 왜 웃어?')

    await waitFor(() => {
      expect(eventsNamed('chat_answer_fail')).toEqual([
        { chat_type: 'guide', anime_id: 501, fail_reason: 'aborted' },
      ])
    })
    expect(eventsNamed('chat_open')).toEqual([
      expect.objectContaining({ open_method: 'empty_submit' }),
    ])
  })
})

describe('랜딩', () => {
  it('섹션은 화면 가운데에 닿을 때 열람 한 번에 한 번씩 데모 작품 id와 함께 세고, 표지 버튼은 cta_id로 센다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/landing' })
    await screen.findAllByRole('link', {
      name: ko['landing.common.ctaGuide'],
    })

    act(() => setIntersecting(true))
    act(() => setIntersecting(true))
    expect(eventsNamed('landing_section_view')).toEqual([
      { section: 'hero', anime_id: 6, layout: 'pc' },
      { section: 'guide', anime_id: 6, layout: 'pc' },
      { section: 'cowatch', anime_id: 6, layout: 'pc' },
      { section: 'closing', anime_id: 6, layout: 'pc' },
    ])

    // 표지의 「가이드 둘러보기」가 첫 번째다(마무리에도 같은 이름의 버튼이 있다).
    const heroGuide = screen.getAllByRole('link', {
      name: ko['landing.common.ctaGuide'],
    })[0]
    if (heroGuide === undefined) throw new Error('표지 CTA가 없다')
    await user.click(heroGuide)
    expect(eventsNamed('landing_cta_click')).toEqual([
      { cta_id: 'hero_guide', layout: 'pc' },
    ])
  })

  it('마무리 같이보기 갈래의 흐르는 장면을 누르면 catalog_scene으로 센다', async () => {
    server.use(
      http.get('*/v1/cowatch/titles', () =>
        HttpResponse.json({
          items: [
            { cowatchTitleId: 3, animeId: 3, title: { ko: '진격', en: null } },
          ],
          page: 1,
          size: 20,
          total: 1,
        }),
      ),
    )
    const user = userEvent.setup()
    await renderApp({ initialPath: '/landing' })
    const closing = within(screen.getByRole('main'))
      .getAllByRole('region')
      .find((element) => element.id === 'closing')
    if (closing === undefined) throw new Error('마무리 영역이 없다')

    const [scene] = await within(closing).findAllByRole('link', {
      name: /같이 볼 방 찾기$/,
    })
    if (scene === undefined) throw new Error('장면 링크가 없다')
    await user.click(scene)

    expect(eventsNamed('landing_cta_click')).toEqual([
      { cta_id: 'catalog_scene', layout: 'pc' },
    ])
  })

  it('가이드 데모를 직접 옮기면 처음 선 회차마다 landing_demo_step(manual)을 한 번 보내고, 처음 서 있던 1화와 이미 선 회차는 다시 보내지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/landing' })
    const gate = screen.getByRole('group', { name: '스포일러 경계 데모' })

    await user.click(
      within(gate).getByRole('button', { name: '5화까지 봤어요' }),
    )
    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await user.click(
      within(gate).getByRole('button', { name: '5화까지 봤어요' }),
    )
    await user.click(
      within(gate).getByRole('button', { name: '1화까지 봤어요' }),
    )

    expect(eventsNamed('landing_demo_step')).toEqual([
      { episode: 5, select_method: 'manual', anime_id: 6, layout: 'pc' },
      { episode: 3, select_method: 'manual', anime_id: 6, layout: 'pc' },
    ])
  })

  it('데모가 화면에 닿아 저절로 연 2·3화는 landing_demo_step(auto)로 한 번씩 보내고, 그 뒤 직접 연 4화는 manual이다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/landing' })
    const gate = screen.getByRole('group', { name: '스포일러 경계 데모' })

    act(() => setIntersecting(true))
    await waitFor(
      () =>
        expect(
          within(gate).getByRole('button', { name: '4화까지 봤어요' }),
        ).toHaveTextContent('직접 눌러 보세요'),
      { timeout: 4000 },
    )
    await user.click(
      within(gate).getByRole('button', { name: '4화까지 봤어요' }),
    )

    expect(eventsNamed('landing_demo_step')).toEqual([
      { episode: 2, select_method: 'auto', anime_id: 6, layout: 'pc' },
      { episode: 3, select_method: 'auto', anime_id: 6, layout: 'pc' },
      { episode: 4, select_method: 'manual', anime_id: 6, layout: 'pc' },
    ])
  })

  it('띠의 「N화도 봤어요?」 칸으로 연 회차도 처음 선 회차마다 landing_demo_step(manual)을 한 번 보내고, 「이전 화」로 되돌아간 회차는 다시 보내지 않는다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/landing' })
    const gate = screen.getByRole('group', { name: '스포일러 경계 데모' })

    await user.click(
      within(gate).getByRole('button', { name: '2화까지 봤어요' }),
    )
    await user.click(
      within(gate).getByRole('button', { name: '3화까지 봤어요' }),
    )
    await user.click(within(gate).getByRole('button', { name: '이전 화' }))

    expect(eventsNamed('landing_demo_step')).toEqual([
      { episode: 2, select_method: 'manual', anime_id: 6, layout: 'pc' },
      { episode: 3, select_method: 'manual', anime_id: 6, layout: 'pc' },
    ])
  })
})
