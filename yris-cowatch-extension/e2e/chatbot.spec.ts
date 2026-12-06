import type {
  BrowserContext,
  Locator,
  Page,
  WebSocketRoute,
  Worker,
} from '@playwright/test'
import { expect, sidepanelUrl, test } from './fixtures'

/**
 * 패널에서 가이드 챗봇에게 묻기 e2e(SPEC-ext-chatbot-tab §4 케이스 22)와 비회원 방 화면. 운영 빌드를 올리고
 * 서버 없이 돈다 — 준비는 `sync-bar.spec.ts`와 같은 방식이다.
 *
 * - cowatch-api: `https://cowatch.yris.live/**` REST(참여 목록 · 입장 · 방 조회 · `GET …/sync` · 채팅이 읽는 셋 ·
 *   작품 조회)와 `wss://cowatch.yris.live/ws` STOMP(CONNECTED · RECEIPT만)를 가로챈다
 * - core-api · 챗봇 서버: `https://api.yris.live/**`의 가이드 회차 목록과 `/v1/chat/*`를 가로챈다
 * - 계정 · 방 짝: 백그라운드 `chrome.storage.session`에 로그인 상태와 유효한 AT, 넷플릭스 탭과 방의 짝을 둔다.
 *   비회원은 계정을 두지 않고 비회원 쿠키 `yris_grt`만 심는다 — 백그라운드가 `POST /auth/guest`로 받는다
 * - 방문자 번호: core 주소 `/v1`에 `yris_vid` 쿠키를 심고, 가로챈 요청마다 `X-Yris-Visitor-Id`를 적어 둔다
 *
 * 패널은 사이드 패널과 같은 `sidepanel.html`을 그 탭의 패널 주소로 연다(창 크기 = 패널 크기).
 */

const ROOM_ID = 'r_R'
const ME = 'U3'
const COWATCH = 'https://cowatch.yris.live'
const CORE = 'https://api.yris.live'
const WATCH_URL = 'https://www.netflix.com/watch/81234567'
const ANIME_ID = 9
const CONVERSATION_ID = '0b7c5a52-4f0e-4a7e-9d51-3f1f0a5c2b10'
const QUESTION = '프리렌은 왜 여행을 다시 떠나?'
const ANSWER =
  '힘멜이 세상을 떠난 뒤 사람을 더 알고 싶어져서예요. 5화에서는 그 여정에 페른과 슈타르크가 함께해요.'

/** 방은 같이보기 시즌 1 · 5화(525)를 본다 — 가이드 시즌 1 · 5화(9105)에 이어져 있다. */
const ROOM_EPISODE = { cowatchEpisodeId: 525, season: 1, episode: 5 }

const VISITOR_ID = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'

/** 가로챈 요청 하나 — 주소와 방문자 번호·`Authorization` 헤더(없으면 `null`). */
interface SeenRequest {
  url: string
  visitorId: string | null
  authorization: string | null
}

function seen(request: { url(): string; headers(): Record<string, string> }) {
  return {
    url: request.url(),
    visitorId: request.headers()['x-yris-visitor-id'] ?? null,
    authorization: request.headers().authorization ?? null,
  }
}

function syncPosition() {
  return {
    episode: ROOM_EPISODE,
    playing: true,
    positionMs: 30_000,
    referenceAt: '2026-10-06T00:00:00.000Z',
    syncVersion: 1,
    ott: {
      provider: 'NETFLIX',
      videoId: '81234567',
      url: WATCH_URL,
      urlStatus: 'OK',
    },
  }
}

/** 계약 4-1 방 스냅샷 — 가이드 작품 9에 이어진 같이보기 작품 17의 방. */
function roomSnapshot() {
  const host = { userId: 'U1', nickname: '민우', nicknameCode: '001233' }
  const me = { userId: ME, nickname: '영표', nicknameCode: '000412' }
  return {
    roomId: ROOM_ID,
    title: '프리렌 같이 봐요',
    status: 'LIVE',
    visibility: 'PUBLIC',
    anime: {
      cowatchTitleId: 17,
      animeId: ANIME_ID,
      title: { ko: '장송의 프리렌', en: 'Frieren' },
      coverAssetUrl: null,
    },
    episodeRange: {
      start: ROOM_EPISODE,
      end: { cowatchEpisodeId: 532, season: 1, episode: 12 },
    },
    host,
    hostVersion: 1,
    viewerCount: 2,
    me: { userId: ME, isHost: false },
    members: [
      { ...host, isHost: true },
      { ...me, isHost: false },
    ],
    memberVersion: 1,
    createdAt: '2026-10-06T00:00:00Z',
    endedAt: null,
    sync: syncPosition(),
    subscribe: ['room', 'sync', 'chat'].map(
      (name) => `/topic/rooms/${ROOM_ID}/${name}`,
    ),
  }
}

async function serveCowatch(
  context: BrowserContext,
  requests: SeenRequest[],
): Promise<void> {
  const snapshot = roomSnapshot()
  await context.route(`${COWATCH}/**`, (route) => {
    requests.push(seen(route.request()))
    const { pathname } = new URL(route.request().url())
    const json = (body: unknown) =>
      route.fulfill({ contentType: 'application/json', json: body })
    if (pathname === '/v1/participations') {
      return json({ items: [{ roomId: ROOM_ID }] })
    }
    if (pathname === `/v1/rooms/${ROOM_ID}/join`) return json(snapshot)
    if (pathname === `/v1/rooms/${ROOM_ID}`) return json(snapshot)
    if (pathname === `/v1/rooms/${ROOM_ID}/sync`) {
      return json({
        ...syncPosition(),
        status: 'PLAYING',
        completed: false,
        finalEpisode: false,
        changeVersion: 1,
        reportSeq: 1,
        reportIntervalMs: 5_000,
        hostReporting: true,
        hostGraceMs: 60_000,
        cause: null,
      })
    }
    if (pathname === `/v1/rooms/${ROOM_ID}/messages`) {
      return json({ messages: [] })
    }
    if (pathname === '/v1/blocked-users') return json({ userIds: [] })
    if (pathname === '/v1/chat/settings/cleanbot') {
      return json({ enabled: false })
    }
    // 작품 조회(계약 6-1) — 회차마다 이은 가이드 회차 ID를 싣는다.
    if (pathname === '/v1/cowatch/titles/17') {
      return json({
        seasons: [
          {
            number: 1,
            episodes: [4, 5, 6].map((number) => ({
              cowatchEpisodeId: 520 + number,
              number,
              episodeId: 9100 + number,
              netflixVideoId: String(81234562 + number),
              netflixUrl: `https://www.netflix.com/watch/${81234562 + number}`,
              urlStatus: 'OK',
            })),
          },
        ],
      })
    }
    return route.fulfill({
      status: 404,
      contentType: 'application/problem+json',
      json: { type: 'not-found', title: '없음', status: 404 },
    })
  })
}

/**
 * core-api 회차 목록과 챗봇 서버 — 첫 질문이 새 대화를 만든다. 받은 전송 본문을 돌려주는 배열에 쌓는다.
 * `episodes`는 공개된 가이드 회차 번호다(마지막이 게시 상한).
 */
async function serveCore(
  context: BrowserContext,
  episodes: number[],
  requests: SeenRequest[],
): Promise<unknown[]> {
  const sends: unknown[] = []
  const conversation = {
    conversationId: CONVERSATION_ID,
    animeId: ANIME_ID,
    title: QUESTION,
    answerBasis: { season: 1, episode: 5 },
    lastTurnAt: '2026-10-06T00:00:10Z',
  }
  await context.route(`${CORE}/**`, (route) => {
    const request = route.request()
    requests.push(seen(request))
    const { pathname } = new URL(request.url())
    const json = (body: unknown) =>
      route.fulfill({ contentType: 'application/json', json: body })
    if (pathname === '/auth/guest') {
      guestIssues.push({
        method: request.method(),
        body: request.postData() ?? '',
      })
      return json({ accessToken: accessToken(ME) })
    }
    if (pathname === `/v1/anime/${ANIME_ID}/episodes`) {
      return json({
        seasons: [
          {
            seasonNumber: 1,
            episodes: episodes.map((episodeNumber) => ({
              episodeNumber,
              title: null,
              absoluteNumber: episodeNumber,
              episodeId: 9100 + episodeNumber,
            })),
          },
        ],
        publishedCeiling: { seasonNumber: 1, episodeNumber: episodes.at(-1) },
      })
    }
    if (pathname === `/v1/chat/conversation/${ANIME_ID}`) {
      return json({
        conversations: sends.length === 0 ? [] : [conversation],
        nextCursor: null,
        // 토큰 없는 요청은 방문자(비회원)다 — 챗봇 서버는 목록에 입력 가능 여부를 싣는다.
        ...(request.headers().authorization ? {} : { usage: { canAsk: true } }),
      })
    }
    if (pathname === `/v1/chat/newChat/${ANIME_ID}/send`) {
      sends.push(request.postDataJSON())
      const lines = [
        { event: 'start', conversationId: CONVERSATION_ID, turnId: 1 },
        { event: 'delta', seq: 1, text: ANSWER },
        {
          event: 'evidence',
          seq: 2,
          items: [
            { layer: 1, season: 1, episode: 5, blockType: 'episode-summary' },
          ],
        },
        {
          event: 'usage',
          seq: 3,
          remainingRatio: 0.94,
          resetAt: null,
          answerBasis: { season: 1, episode: 5 },
        },
        { event: 'done', seq: 4, result: 'answered' },
      ]
      return route.fulfill({
        contentType: 'application/x-ndjson; charset=utf-8',
        body: lines.map((line) => `${JSON.stringify(line)}\n`).join(''),
      })
    }
    if (pathname === `/v1/chat/${CONVERSATION_ID}`) {
      return json({
        conversation,
        turns: [
          {
            turnId: 1,
            question: QUESTION,
            answer: ANSWER,
            evidence: [
              { layer: 1, season: 1, episode: 5, blockType: 'episode-summary' },
            ],
            result: 'answered',
            status: 'done',
            answerBasis: { season: 1, episode: 5 },
            createdAt: '2026-10-06T00:00:10Z',
          },
        ],
        nextCursor: null,
        usage: { remainingRatio: 0.94, resetAt: null },
      })
    }
    return route.fulfill({
      status: 404,
      contentType: 'application/problem+json',
      json: { type: 'not-found', title: '없음', status: 404 },
    })
  })
  return sends
}

/** 백그라운드가 보낸 비회원 토큰 받기(`POST /auth/guest`) — 방법과 본문. */
const guestIssues: { method: string; body: string }[] = []

/** 서명 없는 AT — 확장은 본문(`sub`·`iat`·`exp`)만 읽는다. */
function accessToken(sub: string): string {
  const iat = Math.floor(Date.now() / 1000)
  const encode = (value: object) =>
    Buffer.from(JSON.stringify(value)).toString('base64url')
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub, iat, exp: iat + 600, kind: 'GUEST' })}.signature`
}

/** CONNECTED와 RECEIPT만 답하는 가짜 STOMP 서버 — 방 연결이 `ready`가 되면 된다. */
function answerStomp(socket: WebSocketRoute): void {
  const send = (
    command: string,
    headers: Record<string, string>,
    body = '',
  ) => {
    const lines = Object.entries(headers).map(([k, v]) => `${k}:${v}`)
    socket.send(`${[command, ...lines].join('\n')}\n\n${body}\0`)
  }
  socket.onMessage((raw) => {
    for (const chunk of String(raw).split('\0')) {
      const [head = ''] = chunk.replace(/^\n+/, '').split('\n\n', 1)
      const [command = '', ...lines] = head.split('\n')
      if (command === 'CONNECT' || command === 'STOMP') {
        send('CONNECTED', {
          version: '1.2',
          'heart-beat': '0,0',
          'user-name': ME,
        })
        continue
      }
      const receipt = lines.find((line) => line.startsWith('receipt:'))
      if (receipt) {
        send('RECEIPT', { 'receipt-id': receipt.slice('receipt:'.length) })
      }
    }
  })
}

interface WorkerChrome {
  storage: { session: { set(items: Record<string, unknown>): Promise<void> } }
  tabs: { query(query: { url: string }): Promise<{ id?: number }[]> }
}

/**
 * 넷플릭스 탭과 방의 짝을 둔다. 회원이면 로그인 상태와 유효한 AT도 둔다 — 비회원은 계정을 두지 않아
 * 백그라운드가 비회원 쿠키로 받게 한다. 짝지은 넷플릭스 탭 ID를 돌려준다.
 */
async function seedSession(
  serviceWorker: Worker,
  { guest }: { guest: boolean },
): Promise<number> {
  return serviceWorker.evaluate(
    async ({ uid, roomId, guest }) => {
      const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
      const [tab] = await chrome.tabs.query({
        url: 'https://www.netflix.com/*',
      })
      if (tab?.id === undefined) throw new Error('넷플릭스 탭이 없다')
      await chrome.storage.session.set({
        ...(guest
          ? {}
          : {
              auth: {
                accessToken: 'AT-e2e',
                expiresAt: Date.now() + 3_600_000,
              },
              account: { state: 'signed-in', uid },
            }),
        'rooms.byTab': { [String(tab.id)]: roomId },
      })
      return tab.id
    },
    { uid: ME, roomId: ROOM_ID, guest },
  )
}

/**
 * 넷플릭스 탭(빈 재생 화면)을 열고 계정 · 방 짝을 둔 뒤 그 탭의 패널을 패널 크기로 연다.
 * 공개된 가이드 회차는 따로 주지 않으면 4 · 5화다(5화까지 공개).
 */
async function openPanel(
  {
    context,
    serviceWorker,
    extensionId,
  }: {
    context: BrowserContext
    serviceWorker: Worker
    extensionId: string
  },
  {
    episodes = [4, 5],
    guest = false,
  }: { episodes?: number[]; guest?: boolean } = {},
): Promise<{ panel: Page; sends: unknown[]; requests: SeenRequest[] }> {
  await context.route('https://www.netflix.com/**', (route) =>
    route.fulfill({
      contentType: 'text/html; charset=utf-8',
      body: '<!doctype html><title>Netflix</title>',
    }),
  )
  const requests: SeenRequest[] = []
  await serveCowatch(context, requests)
  const sends = await serveCore(context, episodes, requests)
  // core-api가 심는 방문자 번호 쿠키(api 호스트 전용 · `Path=/v1`).
  await context.addCookies([
    {
      name: 'yris_vid',
      value: VISITOR_ID,
      domain: 'api.yris.live',
      path: '/v1',
      httpOnly: true,
      secure: true,
      sameSite: 'Lax',
    },
    // 웹이 나이 확인을 받고 만든 비회원 쿠키(api 호스트 · `Path=/auth`).
    ...(guest
      ? [
          {
            name: 'yris_grt',
            value: 'grt-e2e',
            domain: 'api.yris.live',
            path: '/auth',
            httpOnly: true,
            secure: true,
            sameSite: 'Lax' as const,
          },
        ]
      : []),
  ])
  await context.routeWebSocket('wss://cowatch.yris.live/**', answerStomp)
  const netflix = await context.newPage()
  await netflix.goto(WATCH_URL)
  const netflixTabId = await seedSession(serviceWorker, { guest })
  const panel = await context.newPage()
  await panel.setViewportSize({ width: 380, height: 560 })
  await panel.goto(sidepanelUrl(extensionId, netflixTabId))
  await expect(panel.getByRole('region', { name: 'P01' })).toBeVisible()
  return { panel, sends, requests }
}

test('방 화면에서 「챗봇」 탭을 열어 묻으면 방이 보는 회차 기준으로 답변이 보인다 — #22', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { panel, sends, requests } = await openPanel({
    context,
    serviceWorker,
    extensionId,
  })
  const chatTab = panel.getByRole('tab', { name: '채팅' })
  const chatbotTab = panel.getByRole('tab', { name: '챗봇' })
  const chatInput = panel.getByRole('textbox', { name: '메시지 보내기' })

  // 처음에는 「채팅」이고, 판정이 끝나면 「챗봇」을 누를 수 있다.
  await expect(chatTab).toHaveAttribute('aria-selected', 'true')
  await expect(chatInput).toBeVisible()
  await expect(chatbotTab).not.toHaveAttribute('aria-disabled', 'true')
  expect(sends).toHaveLength(0)

  await chatbotTab.click()

  await expect(chatbotTab).toHaveAttribute('aria-selected', 'true')
  await expect(chatInput).toBeHidden()
  await expect(panel.getByText('S1 · 5화 기준')).toBeVisible()
  // 머리줄(방 제목)과 싱크 바(방 회차)는 그대로다.
  await expect(panel.getByRole('heading', { level: 1 })).toContainText(
    '프리렌 같이 봐요',
  )
  await expect(panel.getByText('시즌 1 · 5화', { exact: true })).toBeVisible()

  const question = panel.getByRole('textbox', { name: '질문' })
  await question.fill(QUESTION)
  await question.press('Enter')

  await expect(panel.getByText(ANSWER)).toBeVisible()
  await expect(
    panel.getByRole('meter', { name: '남은 대화 94%' }),
  ).toBeVisible()
  await expect(
    panel.getByRole('button', { name: '회차별 요약 · 5화' }),
  ).toBeVisible()
  expect(sends).toHaveLength(1)
  expect(sends[0]).toMatchObject({
    question: QUESTION,
    lang: 'ko',
    basis: { season: 1, episode: 5, kind: 'view' },
  })

  // 「채팅」으로 돌아가면 채팅이 그대로 있고, 다시 오면 답변이 남아 있다.
  await chatTab.click()
  await expect(chatInput).toBeVisible()
  await expect(panel.getByText(ANSWER)).toBeHidden()
  await chatbotTab.click()
  await expect(panel.getByText(ANSWER)).toBeVisible()

  // 챗봇·cowatch 요청은 같은 방문자 번호를 싣고, core-api 회차 목록에는 싣지 않는다.
  const chatbotRequests = requests.filter((r) =>
    new URL(r.url).pathname.startsWith('/v1/chat/'),
  )
  const cowatchRequests = requests.filter((r) => r.url.startsWith(COWATCH))
  expect(chatbotRequests.length).toBeGreaterThan(0)
  expect(cowatchRequests.length).toBeGreaterThan(0)
  expect(
    [...chatbotRequests, ...cowatchRequests].map((r) => r.visitorId),
  ).toEqual([...chatbotRequests, ...cowatchRequests].map(() => VISITOR_ID))
  expect(
    requests
      .filter((r) => new URL(r.url).pathname.endsWith('/episodes'))
      .map((r) => r.visitorId),
  ).not.toContain(VISITOR_ID)
})

async function boxOf(
  locator: Locator,
): Promise<{ top: number; bottom: number }> {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('보이지 않는 요소')
  return { top: box.y, bottom: box.y + box.height }
}

test('다크 모드에서 「회차 변경」의 회차 목록은 패널 색으로 뜨고, 닫기 버튼 아래 · 챗봇 본문 안에 든다', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { panel } = await openPanel(
    { context, serviceWorker, extensionId },
    { episodes: Array.from({ length: 12 }, (_, index) => index + 1) },
  )
  // 패널 테마는 `<html data-theme>`이다(`lib/theme.ts`) — 채팅 설정의 「다크 모드」 스위치가 거는 값.
  await panel.evaluate(() => {
    document.documentElement.dataset.theme = 'dark'
  })
  await panel.getByRole('tab', { name: '챗봇' }).click()
  await panel.getByRole('button', { name: '회차 변경' }).click()
  const dialog = panel.getByRole('dialog', { name: '어디까지 답변할까요?' })
  const field = dialog.getByRole('button', { name: '회차: 5화' })
  const list = dialog.getByRole('listbox', { name: '회차' })

  // 패널 높이 560 — 선택란 아래에 다섯 줄 반이 안 들어가 위로 편다.
  await field.click()
  // 네이티브 select의 시스템 메뉴는 OS 테마를 따랐다 — 패널이 그린 목록은 패널의 다크 토큰이다.
  await expect(list).toHaveCSS('background-color', 'rgb(45, 45, 45)')
  await expect(
    list.getByRole('option', { name: '5화', exact: true }),
  ).toBeFocused()
  // 방이 보는 5화보다 앞은 고를 수 없다.
  await expect(
    list.getByRole('option', { name: '4화', exact: true }),
  ).toBeDisabled()
  const close = await boxOf(dialog.getByRole('button', { name: '닫기' }))
  const up = await boxOf(list)
  expect(up.bottom).toBeLessThanOrEqual((await boxOf(field)).top)
  expect(up.top).toBeGreaterThanOrEqual(close.bottom)

  // 패널 높이 720 — 아래에 다 들어가 아래로 편다.
  await panel.keyboard.press('Escape')
  await expect(list).toBeHidden()
  await panel.setViewportSize({ width: 380, height: 720 })
  await field.click()
  const down = await boxOf(list)
  expect(down.top).toBeGreaterThanOrEqual((await boxOf(field)).bottom)
  expect(down.bottom).toBeLessThanOrEqual(
    (await boxOf(panel.locator('[data-chatbot-body]'))).bottom,
  )
})

test('비회원 쿠키만 있으면 비회원으로 방에 들어가 채팅 위 안내 카드를 보고, 「챗봇」은 방문자로 묻는다', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  guestIssues.length = 0
  await context.route('https://yris.live/**', (route) =>
    route.fulfill({
      contentType: 'text/html; charset=utf-8',
      body: '<!doctype html><title>YRIS</title>',
    }),
  )
  const { panel, requests } = await openPanel(
    { context, serviceWorker, extensionId },
    { guest: true },
  )

  // 백그라운드가 본문 없이 비회원 토큰을 받았고, 회원 재발급은 부르지 않았다.
  expect(guestIssues).toEqual([{ method: 'POST', body: '' }])
  expect(
    requests.some((r) => new URL(r.url).pathname === '/auth/refresh'),
  ).toBe(false)
  const band = panel.getByRole('note')
  await expect(band).toContainText(
    '로그인하면 원하는 닉네임으로 채팅할 수 있어요',
  )
  await expect(
    panel.getByRole('textbox', { name: '메시지 보내기' }),
  ).toBeVisible()
  // 비회원은 차단 목록을 부르지 않는다.
  expect(
    requests.some((r) => new URL(r.url).pathname === '/v1/blocked-users'),
  ).toBe(false)

  // 「챗봇」 — 비회원도 챗봇 서버의 방문자 한도로 묻는다. 물을 수 있으면 입력창이 열린다.
  const chatbotTab = panel.getByRole('tab', { name: '챗봇' })
  await expect(chatbotTab).not.toHaveAttribute('aria-disabled', 'true')
  await chatbotTab.click()
  await expect(panel.getByRole('textbox', { name: '질문' })).toBeEnabled()
  // 비회원 토큰은 cowatch만 받는다 — core(가이드 회차 목록 · 챗봇)에는 토큰 없이 가고, 챗봇은 방문자
  // 번호로 판정받는다.
  const coreRequests = requests.filter((r) => r.url.startsWith(CORE))
  const paths = coreRequests.map((r) => new URL(r.url).pathname)
  expect(paths).toContain(`/v1/anime/${ANIME_ID}/episodes`)
  expect(paths).toContain(`/v1/chat/conversation/${ANIME_ID}`)
  expect(coreRequests.map((r) => r.authorization)).toEqual(
    coreRequests.map(() => null),
  )
  expect(
    coreRequests
      .filter((r) => new URL(r.url).pathname.startsWith('/v1/chat/'))
      .map((r) => r.visitorId),
  ).toEqual([VISITOR_ID])
  expect(
    requests
      .filter((r) => r.url.startsWith(COWATCH))
      .every((r) => r.authorization?.startsWith('Bearer ')),
  ).toBe(true)

  // 띠의 「로그인」은 보던 방의 웹 페이지를 로그인 창과 함께 새 탭으로 연다.
  await panel.getByRole('tab', { name: '채팅' }).click()
  const opened = context.waitForEvent('page')
  await band.getByRole('button', { name: '로그인' }).click()
  expect((await opened).url()).toBe(
    `https://yris.live/cowatch/rooms/${ROOM_ID}?login=1`,
  )
})
