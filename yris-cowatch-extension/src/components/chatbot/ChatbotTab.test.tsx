import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import { server } from '@/mocks/server'
import { useChatbotStore } from '@/stores/chatbot-store'
import { resetSyncViewStore } from '@/sync/engine/sync-view-store'
import {
  CONVERSATION_ID,
  chatPage,
  chatProblem,
  chatTurn,
  controlledNdjson,
  deltaLine,
  doneLine,
  evidenceLine,
  ndjsonResponse,
  onChatList,
  onChatLoad,
  onChatSend,
  startLine,
  usageLine,
} from '@/test/chatbot-fixtures'
import {
  ANIME_ID,
  EP6,
  GUIDE,
  chatTab,
  chatbotBody,
  chatbotTab,
  mountRoom,
  question,
  watchEpisode,
} from '@/test/chatbot-panel'
import { setCookie } from '@/test/fake-chrome'
import { guest, signedIn, writeAccount } from '@/test/render-panel'
import { R } from '@/test/room-testbed'

/**
 * 방 화면 「챗봇」 탭의 본문 — SPEC-ext-chatbot-tab §4 C 케이스 13~17 · 19 · 20. 챗봇 화면 자체의 동작은
 * 웹(SPEC-FDH-12-fe-panel)이 정본이라, 여기서는 익스텐션에서 달라지는 것만 본다.
 */

afterEach(() => {
  server.events.removeAllListeners('request:start')
  resetSyncViewStore()
})

const ANSWER =
  '에렌은 5화에서 처음 거인이 돼요. 조사병단은 아직 그 사실을 몰라요.'

const body = () => within(chatbotBody() as HTMLElement)

/** 가이드 목록의 시즌 2가 0화부터다 — 5 · 6화를 4 · 5화로 적는다(FDH-371). */
const SHIFTED = {
  ...GUIDE,
  seasons: GUIDE.seasons.map((season) => ({
    ...season,
    episodes: season.episodes.map((episode) => ({
      ...episode,
      displayEpisodeNumber: episode.episodeNumber - 1,
    })),
  })),
}

/** 대화가 없는 계정 — 첫 질문이 새 대화를 만든다. */
function noConversations() {
  return onChatList(() =>
    HttpResponse.json({ conversations: [], nextCursor: null }),
  )
}

async function openChatbot() {
  await waitFor(() => expect(chatbotTab()).not.toHaveAttribute('aria-disabled'))
  await userEvent.click(chatbotTab())
}

async function ask(text: string) {
  await userEvent.type(question(), `${text}{Enter}`)
}

describe('챗봇 탭 본문', () => {
  it('「챗봇」을 누르면 챗봇 화면이 보이고 기준 회차가 판정 결과와 같다 — #13', async () => {
    noConversations()
    await mountRoom()
    const syncBarEpisode = screen.getByText('시즌 2 · 5화')

    await openChatbot()

    expect(chatbotTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotBody()).toBeVisible()
    expect(body().getByText('S2 · 5화 기준')).toBeVisible()
    expect(
      await body().findByText('시즌 2 · 5화까지의 내용을 물어보세요'),
    ).toBeVisible()
    // 머리줄(방 제목)과 싱크 바는 그대로다 — 본문 자리만 바뀐다.
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(
      '진격거 2기 정주행',
    )
    expect(syncBarEpisode).toBeVisible()
    expect(chatbotBody()).not.toContainElement(syncBarEpisode)
    // 웹에 있던 닫기 버튼과 로그인 안내는 없다.
    expect(body().queryByRole('button', { name: /닫기/ })).toBeNull()
    expect(body().queryByRole('button', { name: '로그인' })).toBeNull()
  })

  it('질문을 보내면 판정한 회차를 view 기준으로 싣고 답변과 게이지를 그린다 — #14', async () => {
    noConversations()
    const sends = onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '에렌은 5화에서 처음 거인이 돼요. '),
        deltaLine(2, '조사병단은 아직 그 사실을 몰라요.'),
        evidenceLine(3, [
          { layer: 1, season: 2, episode: 5, blockType: 'battle-record' },
        ]),
        usageLine(4, 0.62, { season: 2, episode: 5 }),
        doneLine(5),
      ]),
    )
    onChatLoad(() =>
      HttpResponse.json(
        chatPage({
          turns: [
            chatTurn({
              question: '에렌은 언제 거인이 돼?',
              answer: ANSWER,
              answerBasis: { season: 2, episode: 5 },
            }),
          ],
          usage: { remainingRatio: 0.62, resetAt: null },
        }),
      ),
    )
    await mountRoom()
    await openChatbot()

    await ask('에렌은 언제 거인이 돼?')

    expect(await body().findByText(ANSWER)).toBeVisible()
    expect(sends).toHaveLength(1)
    expect(sends[0]?.path).toBe(`newChat/${ANIME_ID}/send`)
    expect(sends[0]?.body).toMatchObject({
      question: '에렌은 언제 거인이 돼?',
      lang: 'ko',
      basis: { season: 2, episode: 5, kind: 'view' },
    })
    expect(
      await body().findByRole('meter', { name: '남은 대화 62%' }),
    ).toBeVisible()
    expect(question()).toHaveValue('')
  })

  it('방이 다음 화로 넘어가면 다음 질문의 기준 회차가 따라간다 — #15', async () => {
    noConversations()
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    onChatLoad(() => HttpResponse.json(chatPage({ turns: [] })))
    await mountRoom()
    await openChatbot()
    expect(body().getByText('S2 · 5화 기준')).toBeVisible()

    watchEpisode(EP6)

    expect(body().getByText('S2 · 6화 기준')).toBeVisible()
    await ask('그 다음은?')
    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.body.basis).toStrictEqual({
      season: 2,
      episode: 6,
      kind: 'view',
    })
  })

  it('답변이 나오는 중 「채팅」에 다녀와도 스트림이 이어지고 쓰던 글이 남는다 — #16', async () => {
    noConversations()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    onChatLoad(() => HttpResponse.json(chatPage({ turns: [] })))
    const { fake } = await mountRoom()
    await openChatbot()
    await ask('에렌은 언제 거인이 돼?')
    stream.push(startLine())
    stream.push(deltaLine(1, '에렌은 5화에서 처음 거인이 돼요. '))
    expect(
      await body().findByText('에렌은 5화에서 처음 거인이 돼요.'),
    ).toBeVisible()
    await userEvent.type(question(), '다음에 물을 것')

    await userEvent.click(chatTab())

    // 챗봇 본문은 숨기만 한다 — 내려가면 스트림이 끊기고 입력하던 글이 사라진다.
    expect(chatbotBody()).toBeInTheDocument()
    expect(chatbotBody()).not.toBeVisible()
    await userEvent.type(
      screen.getByRole('textbox', { name: '메시지 보내기' }),
      '채팅에 쓰던 글',
    )
    stream.push(deltaLine(2, '조사병단은 아직 그 사실을 몰라요.'))
    stream.push(doneLine(3))
    stream.close()

    await userEvent.click(chatbotTab())

    expect(await body().findByText(ANSWER)).toBeVisible()
    expect(question()).toHaveValue('다음에 물을 것')
    // 채팅 쪽도 살아 있었다 — 쓰던 글이 남고 그대로 보낼 수 있다.
    await userEvent.click(chatTab())
    const chatInput = screen.getByRole('textbox', { name: '메시지 보내기' })
    expect(chatInput).toHaveValue('채팅에 쓰던 글')
    await userEvent.type(chatInput, '{Enter}')
    expect(fake.sent.map((sent) => sent.body)).toStrictEqual([
      { text: '채팅에 쓰던 글' },
    ])
  })

  it('근거 칩을 누르면 지금 보는 회차의 웹 가이드를 새 탭으로 한 번 연다 — #17', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    noConversations()
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '답.'),
        evidenceLine(2, [
          { layer: 1, season: 2, episode: 5, blockType: 'battle-record' },
          // 다른 회차의 근거와 층 2는 칩이 되지 않는다(PRD-FDH-12 SD-10).
          { layer: 1, season: 2, episode: 4, blockType: 'world-memo' },
          { layer: 2, season: 2, episode: 5, blockType: null },
        ]),
        doneLine(3),
      ]),
    )
    onChatLoad(() => HttpResponse.error())
    await mountRoom()
    await openChatbot()
    await ask('전투는 어떻게 됐어?')

    const chip = await body().findByRole('button', { name: '전투 기록 · 5화' })
    expect(chip).toBeEnabled()
    expect(body().queryByRole('button', { name: /세계관 메모/ })).toBeNull()
    await userEvent.click(chip)

    expect(createTab).toHaveBeenCalledTimes(1)
    expect(createTab).toHaveBeenCalledWith({
      url: `http://localhost:5173/anime/${ANIME_ID}/guide/2/5`,
    })
  })

  it('시즌이 0화부터면 문구의 회차는 표시 번호이고, 보내는 기준 · 칩 주소는 시즌 안 번호다 — FDH-371 #11', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    noConversations()
    const sends = onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '답.'),
        evidenceLine(2, [
          { layer: 1, season: 2, episode: 5, blockType: 'battle-record' },
        ]),
        usageLine(3, 0.62, { season: 2, episode: 5 }),
        doneLine(4),
      ]),
    )
    onChatLoad(() => HttpResponse.error())
    const { gets } = await mountRoom({
      guide: () => HttpResponse.json(SHIFTED),
    })
    await openChatbot()

    expect(body().getByText('S2 · 4화 기준')).toBeVisible()
    expect(
      await body().findByText('시즌 2 · 4화까지의 내용을 물어보세요'),
    ).toBeVisible()

    await ask('전투는 어떻게 됐어?')
    expect(
      await body().findByText('시즌 2 · 4화 이하 조각 1개 참조'),
    ).toBeVisible()
    expect(sends[0]?.body).toMatchObject({
      basis: { season: 2, episode: 5, kind: 'view' },
    })
    await userEvent.click(
      body().getByRole('button', { name: '전투 기록 · 4화' }),
    )
    expect(createTab).toHaveBeenCalledWith({
      url: `http://localhost:5173/anime/${ANIME_ID}/guide/2/5`,
    })
    expect(gets.guide).toBe(1)
  })

  it('「회차 변경」은 회차를 표시 번호로 보이고 고른 값은 시즌 안 번호다 — FDH-371 #14', async () => {
    noConversations()
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({ items: [] }),
      ),
    )
    await mountRoom({ guide: () => HttpResponse.json(SHIFTED) })
    await openChatbot()
    await userEvent.click(body().getByRole('button', { name: '회차 변경' }))
    const dialog = await screen.findByRole('dialog', {
      name: '어디까지 답변할까요?',
    })
    await userEvent.click(
      within(dialog).getByRole('button', { name: '회차: 4화' }),
    )
    await userEvent.click(within(dialog).getByRole('option', { name: '5화' }))
    await userEvent.click(
      within(dialog).getByRole('button', { name: '이 회차까지로 변경' }),
    )

    expect(body().getByText('S2 · 5화 기준')).toBeVisible()
    expect(useChatbotStore.getState().pickedBasis[ANIME_ID]).toMatchObject({
      season: 2,
      episode: 6,
    })
  })

  it('대화 조회가 실패하면 챗봇 본문에만 실패와 「다시 시도」를 그리고 채팅은 그대로다 — #19', async () => {
    const lists = onChatList(
      () => chatProblem(500, 'internal-error'),
      () => HttpResponse.json({ conversations: [], nextCursor: null }),
    )
    const { fake } = await mountRoom()
    await openChatbot()

    expect(await body().findByText('대화를 불러오지 못했어요')).toBeVisible()
    expect(body().getByText('채팅은 그대로 쓸 수 있어요')).toBeVisible()
    expect(question()).toBeDisabled()

    await userEvent.click(chatTab())
    await userEvent.type(
      screen.getByRole('textbox', { name: '메시지 보내기' }),
      '챗봇이 안 되네{Enter}',
    )
    expect(fake.sent.map((sent) => sent.body)).toStrictEqual([
      { text: '챗봇이 안 되네' },
    ])
    expect(
      within(screen.getByRole('log')).getByText('챗봇이 안 되네'),
    ).toBeVisible()

    await userEvent.click(chatbotTab())
    await userEvent.click(body().getByRole('button', { name: '다시 시도' }))

    expect(
      await body().findByText('시즌 2 · 5화까지의 내용을 물어보세요'),
    ).toBeVisible()
    expect(lists).toHaveLength(2)
  })

  it('다른 계정이 로그인하면 챗봇의 화면 상태와 조회 캐시를 비운다 — #20', async () => {
    noConversations()
    onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    onChatLoad(() => HttpResponse.json(chatPage({ turns: [chatTurn()] })))
    await mountRoom()
    await openChatbot()
    await ask('에렌은 언제 거인이 돼?')
    await waitFor(() =>
      expect(useChatbotStore.getState().conversationIds).toStrictEqual({
        [ANIME_ID]: CONVERSATION_ID,
      }),
    )
    await userEvent.type(question(), '쓰던 질문')
    act(() =>
      useChatbotStore
        .getState()
        .pickBasis(ANIME_ID, { season: 2, episode: 6, source: 'manual' }),
    )
    expect(chatbotQueryClient.getQueryCache().getAll()).not.toHaveLength(0)

    await act(() => writeAccount(signedIn('U9')))

    expect(useChatbotStore.getState()).toMatchObject({
      draft: '',
      conversationIds: {},
      pickedBasis: {},
    })
    expect(chatbotQueryClient.getQueryCache().getAll()).toHaveLength(0)
    expect(chatbotBody()).toBeNull()
  })

  it('「회차 변경」의 회차 목록은 패널이 그린다 — 고르면 선택란 값이 바뀌고, Esc는 목록만 닫는다', async () => {
    noConversations()
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({ items: [] }),
      ),
    )
    await mountRoom()
    await openChatbot()
    await userEvent.click(body().getByRole('button', { name: '회차 변경' }))
    const dialog = await screen.findByRole('dialog', {
      name: '어디까지 답변할까요?',
    })
    // 네이티브 select가 없다 — 펼침 목록이 OS 테마가 아니라 패널 테마를 따른다.
    expect(dialog.querySelector('select')).toBeNull()

    await userEvent.click(
      within(dialog).getByRole('button', { name: '회차: 5화' }),
    )
    const list = within(dialog).getByRole('listbox', { name: '회차' })
    expect(list).toHaveClass('bg-elevated')
    expect(
      within(list).getByRole('option', { name: '5화', selected: true }),
    ).toHaveFocus()

    await userEvent.keyboard('{Escape}')
    expect(within(dialog).queryByRole('listbox')).toBeNull()
    expect(dialog).toBeInTheDocument()

    await userEvent.keyboard('{ArrowDown}{ArrowDown}{Enter}')
    expect(
      within(dialog).getByRole('button', { name: '회차: 6화' }),
    ).toHaveFocus()
    expect(within(dialog).queryByRole('listbox')).toBeNull()
  })

  it('「회차 변경」 대화 상자는 챗봇 본문 안에만 뜨고 닫히면 포커스가 챗봇으로 돌아간다', async () => {
    noConversations()
    server.use(
      http.get('*/v1/users/me/reading-history', () =>
        HttpResponse.json({ items: [] }),
      ),
    )
    const { gets } = await mountRoom()
    await openChatbot()

    await userEvent.click(body().getByRole('button', { name: '회차 변경' }))

    const dialog = await screen.findByRole('dialog', {
      name: '어디까지 답변할까요?',
    })
    expect(chatbotBody()).toContainElement(dialog)
    // 회차 목록은 판정이 받아 둔 응답을 쓴다 — 지금의 기준 회차가 골라져 있다.
    expect(
      within(dialog).getByRole('button', { name: '회차: 5화' }),
    ).toBeVisible()
    expect(gets.guide).toBe(1)
    // 머리줄 · 탭 줄은 대화 상자 밖이라 그대로 누를 수 있다.
    expect(chatTab().closest('[inert]')).toBeNull()

    await userEvent.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).toBeNull()
    expect(chatbotBody()).toContainElement(
      document.activeElement as HTMLElement,
    )
    expect(document.activeElement).not.toBe(document.body)
  })

  it('대화 목록의 작품 이름은 방 스냅샷에서 패널 언어로 고르고, 그 언어 값이 없으면 다른 언어 값이다', async () => {
    noConversations()
    await mountRoom({
      snapshot: {
        anime: {
          cowatchTitleId: 17,
          animeId: ANIME_ID,
          title: { ko: null, en: 'Attack on Titan' },
          coverAssetUrl: null,
        },
      },
    })
    await openChatbot()

    await userEvent.click(body().getByRole('button', { name: '대화 목록' }))

    expect(
      await body().findByText('Attack on Titan에서 나눈 대화'),
    ).toBeVisible()
  })

  it('패널 언어를 바꿔도 탭이 잠기지 않고 챗봇 본문이 남는다', async () => {
    noConversations()
    const { gets } = await mountRoom()
    await openChatbot()
    await userEvent.type(question(), '쓰던 질문')

    await userEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    await userEvent.click(screen.getByRole('menuitem', { name: '설정' }))
    await userEvent.click(screen.getByRole('button', { name: '언어: 한국어' }))
    await userEvent.click(screen.getByRole('option', { name: 'English' }))

    // 회차 목록은 새 언어로 한 번 더 받지만(조회 키에 언어가 있다) 그동안 앞 응답으로 판정한다.
    await waitFor(() => expect(gets.guide).toBe(2))
    expect(
      screen.getByRole('tab', { name: 'Chatbot', selected: true }),
    ).toBeVisible()
    expect(screen.getByRole('textbox', { name: 'Question' })).toHaveValue(
      '쓰던 질문',
    )
  })
})

describe('비회원 — 챗봇 서버의 방문자 한도로 묻는다', () => {
  const VISITOR_ID = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
  const LIMIT = '이어서 물어보려면 로그인해 주세요'
  const UNIDENTIFIED = '이 브라우저에서는 로그인 없이 질문할 수 없어요'

  /** 챗봇 서버(`/v1/chat/*`, core 주소)로 간 요청의 `Authorization`과 방문자 번호. */
  function recordChatHeaders() {
    const seen: { authorization: string | null; visitorId: string | null }[] =
      []
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      if (url.origin !== 'http://localhost:8080') return
      if (!url.pathname.startsWith('/v1/chat/')) return
      seen.push({
        authorization: request.headers.get('Authorization'),
        visitorId: request.headers.get('X-Yris-Visitor-Id'),
      })
    })
    return seen
  }

  /** 대화가 없는 방문자 — 목록 응답에 입력 가능 여부가 온다. */
  function visitorList(canAsk: boolean) {
    return onChatList(() =>
      HttpResponse.json({
        conversations: [],
        nextCursor: null,
        usage: { canAsk },
      }),
    )
  }

  async function mountGuest() {
    // core-api가 심은 방문자 번호 쿠키(api 호스트 · `Path=/v1`).
    setCookie('yris_vid', VISITOR_ID, { path: '/v1' })
    await mountRoom({ account: guest('U3') })
    await openChatbot()
  }

  it('물을 수 있으면(canAsk true) 게이지 없이 입력창이 열리고, 요청은 Authorization 없이 방문자 번호를 싣는다', async () => {
    const headers = recordChatHeaders()
    visitorList(true)
    const sends = onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, ANSWER),
        { event: 'usage', seq: 2, canAsk: false },
        doneLine(3),
      ]),
    )
    onChatLoad(() =>
      HttpResponse.json(
        chatPage({
          turns: [
            chatTurn({ question: '에렌은 언제 거인이 돼?', answer: ANSWER }),
          ],
          usage: { canAsk: false },
        }),
      ),
    )
    await mountGuest()

    expect(question()).toBeEnabled()
    expect(body().queryByRole('meter')).toBeNull()
    await ask('에렌은 언제 거인이 돼?')

    expect(await body().findByText(ANSWER)).toBeVisible()
    expect(sends).toHaveLength(1)
    // 질문 하나를 쓰면(`usage` canAsk false) 입력창 자리가 로그인 안내로 바뀐다.
    expect(await body().findByRole('status')).toHaveTextContent(LIMIT)
    expect(headers.length).toBeGreaterThan(1)
    expect(headers).toEqual(
      headers.map(() => ({ authorization: null, visitorId: VISITOR_ID })),
    )
  })

  it('다 썼으면(canAsk false) 입력창 자리에 로그인 안내 카드이고, 「로그인」은 보던 방의 웹 페이지를 연다', async () => {
    visitorList(false)
    // 앞 케이스(#17)가 건 감시가 남아 있을 수 있다 — 이 케이스의 호출만 센다.
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    createTab.mockClear()
    await mountGuest()

    expect(await body().findByRole('status')).toHaveTextContent(LIMIT)
    expect(body().queryByRole('textbox', { name: '질문' })).toBeNull()
    await userEvent.click(body().getByRole('button', { name: '로그인' }))
    expect(createTab).toHaveBeenCalledExactlyOnceWith({
      url: `http://localhost:5173/cowatch/rooms/${R}?login=1`,
    })
  })

  it('보냈더니 한도 초과(429 visitor-limit-reached)면 질문을 입력창 몫으로 되돌리고 로그인 안내로 바뀐다', async () => {
    visitorList(true)
    onChatSend(() => chatProblem(429, 'visitor-limit-reached'))
    await mountGuest()

    await ask('에렌은 언제 거인이 돼?')

    expect(await body().findByRole('status')).toHaveTextContent(LIMIT)
    expect(useChatbotStore.getState().draft).toBe('에렌은 언제 거인이 돼?')
  })

  it('방문자 번호가 없으면(400 visitor-unidentified) 번호 없음 안내이고 「다시 시도」가 없다', async () => {
    onChatList(() => chatProblem(400, 'visitor-unidentified'))
    await mountGuest()

    expect(await body().findByText(UNIDENTIFIED)).toBeVisible()
    expect(body().queryByRole('button', { name: '다시 시도' })).toBeNull()
    expect(body().getByRole('button', { name: '로그인' })).toBeInTheDocument()
  })

  it('비회원은 「회차 변경」에서 진행도(읽음 이력)를 읽지 않는다', async () => {
    const headers: string[] = []
    server.events.on('request:start', ({ request }) => {
      headers.push(new URL(request.url).pathname)
    })
    visitorList(true)
    await mountGuest()

    await userEvent.click(body().getByRole('button', { name: '회차 변경' }))

    await screen.findByRole('dialog', { name: '어디까지 답변할까요?' })
    expect(headers).not.toContain('/v1/users/me/reading-history')
  })
})
