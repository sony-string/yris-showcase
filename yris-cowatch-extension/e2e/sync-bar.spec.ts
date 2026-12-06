import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import type {
  BrowserContext,
  Locator,
  Page,
  Route,
  WebSocketRoute,
  Worker,
} from '@playwright/test'
// [비공개] 넷플릭스 이름표와 가짜 재생 화면 픽스처(`e2e/fixtures/netflix-watch.html`)는 플랫폼 내부 구현이라
// 공개 저장소에서 제외했습니다. 아래 `serveNetflix`가 그 픽스처를 읽는다.
import { EPISODE_BLOCK_LABEL_GROUPS } from '../src/player/netflix-labels'
import { expect, sidepanelUrl, test } from './fixtures'

/**
 * 싱크 바 패널 결선 e2e(SPEC-FDH-233-sync-bar §4 케이스 101·102·109). 운영 빌드를 올리고 서버 없이 돈다.
 *
 * - cowatch-api: `https://cowatch.yris.live/**` REST(참여 목록·입장·방 조회·`GET …/sync`·채팅이 읽는 셋)와
 *   `wss://cowatch.yris.live/ws` STOMP를 Playwright가 가로채 답한다(CONNECTED·RECEIPT·MESSAGE만)
 * - 계정: 백그라운드 `chrome.storage.session`에 로그인 상태와 아직 유효한 AT를 둔다(재발급 없음)
 * - 방문자 번호: core 주소 `/v1`에 `yris_vid` 쿠키를 심는다. cowatch REST·CONNECT가 받은 번호를 적어 둔다
 * - 넷플릭스: `https://www.netflix.com/**`를 가짜 재생 화면(`e2e/fixtures/netflix-watch.html`, 60초 무음
 *   미디어)으로 돌려주고 방 짝(`rooms.byTab`)을 둔다 — 패널을 그 탭의 패널 주소로 열어 그 방을 고르고,
 *   패널 탭 통로가 그 탭에 잇는다
 *
 * 패널은 사이드 패널과 같은 `sidepanel.html`을 탭으로 열고 창 크기를 패널 크기로 둔다.
 */

const ROOM_ID = 'r_R'
const ME = 'U3'
const COWATCH = 'https://cowatch.yris.live'
const WATCH_URL = 'https://www.netflix.com/watch/81234567'
const NEXT_EPISODE = EPISODE_BLOCK_LABEL_GROUPS.nextEpisode[0]
/** 방 기준 위치 — 60초 미디어 안에서 12초 뒤로 물러날 자리를 남긴다. */
const ROOM_POSITION_MS = 30_000
const VISITOR_ID = '3f2504e0-4f89-41d3-9a0c-0305e82c3301'
const TOPICS = ['room', 'sync', 'chat'].map(
  (name) => `/topic/rooms/${ROOM_ID}/${name}`,
)

interface Person {
  userId: string
  nickname: string
  nicknameCode: string
}

const YEONGPYO: Person = {
  userId: ME,
  nickname: '영표',
  nicknameCode: '000412',
}
const MINWOO: Person = {
  userId: 'U1',
  nickname: '민우',
  nicknameCode: '001233',
}

// ── 넷플릭스 가짜 재생 화면 ──

/** 8kHz·8비트·모노 무음 WAV — 길이가 있는 미디어(찾음 조건)를 파일 없이 만든다. */
function silentWav(seconds: number): Buffer {
  const sampleRate = 8000
  const dataSize = seconds * sampleRate
  const wav = Buffer.alloc(44 + dataSize, 128)
  wav.write('RIFF', 0)
  wav.writeUInt32LE(36 + dataSize, 4)
  wav.write('WAVE', 8)
  wav.write('fmt ', 12)
  wav.writeUInt32LE(16, 16)
  wav.writeUInt16LE(1, 20) // PCM
  wav.writeUInt16LE(1, 22) // 모노
  wav.writeUInt32LE(sampleRate, 24)
  wav.writeUInt32LE(sampleRate, 28)
  wav.writeUInt16LE(1, 32)
  wav.writeUInt16LE(8, 34)
  wav.write('data', 36)
  wav.writeUInt32LE(dataSize, 40)
  return wav
}

async function serveNetflix(context: BrowserContext): Promise<void> {
  const html = readFileSync(
    resolve('e2e/fixtures/netflix-watch.html'),
    'utf8',
  ).replaceAll('__NEXT_EPISODE__', NEXT_EPISODE)
  const wav = silentWav(60)
  await context.route('https://www.netflix.com/**', (route) => {
    const { pathname } = new URL(route.request().url())
    if (pathname.startsWith('/watch/')) {
      return route.fulfill({
        contentType: 'text/html; charset=utf-8',
        body: html,
      })
    }
    if (pathname === '/yris-fixture/episode.wav')
      return fulfillMedia(route, wav)
    return route.fulfill({ status: 404, body: '' })
  })
}

/**
 * 범위 요청(`Range: bytes=…`)에 206으로 답한다 — 범위를 못 받는 미디어는 크롬이 옮기지(seek) 못해,
 * 엔진의 입장 맞춤(`player/seek`)이 탭에 닿지 않는다.
 */
function fulfillMedia(route: Route, media: Buffer): Promise<void> {
  const range = /^bytes=(\d+)-(\d*)$/.exec(
    route.request().headers().range ?? '',
  )
  const headers = { 'Accept-Ranges': 'bytes' }
  if (!range) {
    return route.fulfill({ contentType: 'audio/wav', headers, body: media })
  }
  const start = Number(range[1])
  const end = range[2] ? Number(range[2]) : media.length - 1
  return route.fulfill({
    status: 206,
    contentType: 'audio/wav',
    headers: {
      ...headers,
      'Content-Range': `bytes ${start}-${end}/${media.length}`,
    },
    body: media.subarray(start, end + 1),
  })
}

// ── cowatch-api REST ──

/** 계약 4-1 방 스냅샷 — 5화(525) 방, `sync`는 위치 상태 여섯 칸(PLAYING, 버전 1). */
function roomSnapshot(host: Person) {
  const member = (person: Person) => ({
    ...person,
    isHost: person.userId === host.userId,
  })
  return {
    roomId: ROOM_ID,
    title: '프리렌 같이 봐요',
    status: 'LIVE',
    visibility: 'PUBLIC',
    anime: {
      cowatchTitleId: 17,
      animeId: 9,
      title: { ko: '장송의 프리렌', en: 'Frieren' },
      coverAssetUrl: null,
    },
    episodeRange: {
      start: { cowatchEpisodeId: 525, season: 1, episode: 5 },
      end: { cowatchEpisodeId: 532, season: 1, episode: 12 },
    },
    host: { ...host },
    hostVersion: 1,
    viewerCount: 2,
    me: { userId: ME, isHost: host.userId === ME },
    members: [member(host), member(host.userId === ME ? MINWOO : YEONGPYO)],
    memberVersion: 1,
    createdAt: '2026-10-06T00:00:00Z',
    endedAt: null,
    sync: syncPosition(),
    subscribe: TOPICS,
  }
}

function syncPosition() {
  return {
    episode: { cowatchEpisodeId: 525, season: 1, episode: 5 },
    playing: true,
    positionMs: ROOM_POSITION_MS,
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

/**
 * `GET …/sync` 응답·`sync.state` payload(B 본문, 계약 6-2) — 위치 상태 여섯 칸에 재생 상태·완료·종료 회차와
 * 방장 보고 칸 다섯(`changeVersion`·`reportSeq`·`reportIntervalMs`·`hostReporting`·`hostGraceMs`)·`cause`.
 */
function syncStateFull() {
  return {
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
  }
}

async function serveCowatch(
  context: BrowserContext,
  host: Person,
  visitorIds: (string | null)[],
): Promise<void> {
  const snapshot = roomSnapshot(host)
  await context.route(`${COWATCH}/**`, (route) => {
    const request = route.request()
    visitorIds.push(request.headers()['x-yris-visitor-id'] ?? null)
    const { pathname } = new URL(request.url())
    const json = (body: unknown) =>
      route.fulfill({ contentType: 'application/json', json: body })
    if (pathname === '/v1/participations') {
      return json({ items: [{ roomId: ROOM_ID }] })
    }
    if (pathname === `/v1/rooms/${ROOM_ID}/join`) return json(snapshot)
    if (pathname === `/v1/rooms/${ROOM_ID}`) return json(snapshot)
    if (pathname === `/v1/rooms/${ROOM_ID}/sync`) return json(syncStateFull())
    // 채팅(FDH-237~243)이 패널에서 읽는 것 — 최근 메시지·차단 목록·클린챗 설정.
    if (pathname === `/v1/rooms/${ROOM_ID}/messages`) {
      return json({ messages: [] })
    }
    if (pathname === '/v1/blocked-users') return json({ userIds: [] })
    if (pathname === '/v1/chat/settings/cleanbot') {
      return json({ enabled: false })
    }
    return route.fulfill({
      status: 404,
      contentType: 'application/problem+json',
      json: { type: 'not-found', title: '없음', status: 404 },
    })
  })
}

// ── cowatch-api STOMP ──

interface StompFrame {
  command: string
  headers: Record<string, string>
}

function parseFrames(data: string): StompFrame[] {
  return data
    .split('\0')
    .map((chunk) => chunk.replace(/^\n+/, ''))
    .filter((chunk) => chunk !== '')
    .map((chunk) => {
      const [head = ''] = chunk.split('\n\n', 1)
      const [command = '', ...lines] = head.split('\n')
      const headers: Record<string, string> = {}
      for (const line of lines) {
        const at = line.indexOf(':')
        if (at > 0) headers[line.slice(0, at)] = line.slice(at + 1)
      }
      return { command, headers }
    })
}

function stompFrame(
  command: string,
  headers: Record<string, string>,
  body = '',
): string {
  const lines = Object.entries(headers).map(([k, v]) => `${k}:${v}`)
  return `${[command, ...lines].join('\n')}\n\n${body}\0`
}

/** CONNECTED·RECEIPT만 답하고 시험이 MESSAGE를 보내는 가짜 STOMP 서버. */
class StompStub {
  private socket: WebSocketRoute | null = null
  private seq = 0
  /** 구독 확인(RECEIPT)을 보낸 방 목적지. */
  readonly subscribed = new Set<string>()
  /** 받은 CONNECT의 헤더. */
  readonly connects: Record<string, string>[] = []

  attach(socket: WebSocketRoute): void {
    this.socket = socket
    socket.onMessage((raw) => {
      for (const frame of parseFrames(String(raw))) this.handle(frame)
    })
  }

  private handle({ command, headers }: StompFrame): void {
    if (command === 'CONNECT' || command === 'STOMP') {
      this.connects.push(headers)
      this.send(
        stompFrame('CONNECTED', {
          version: '1.2',
          'heart-beat': '0,0',
          'user-name': ME,
        }),
      )
      return
    }
    const receipt = headers.receipt
    if (receipt) this.send(stompFrame('RECEIPT', { 'receipt-id': receipt }))
    if (command === 'SUBSCRIBE' && headers.destination) {
      this.subscribed.add(headers.destination)
    }
  }

  private send(frame: string): void {
    this.socket?.send(frame)
  }

  message(destination: string, body: unknown): void {
    this.seq += 1
    this.send(
      stompFrame(
        'MESSAGE',
        {
          destination,
          subscription: destination,
          'message-id': `m-${this.seq}`,
          'content-type': 'application/json',
        },
        JSON.stringify(body),
      ),
    )
  }
}

// ── 패널 준비 ──

interface WorkerChrome {
  storage: { session: { set(items: Record<string, unknown>): Promise<void> } }
  tabs: { query(query: { url: string }): Promise<{ id?: number }[]> }
}

/** 로그인 상태와 유효한 AT, 넷플릭스 탭과 방 짝을 둔다. 짝지은 넷플릭스 탭 ID를 돌려준다. */
async function seedSession(serviceWorker: Worker): Promise<number> {
  return serviceWorker.evaluate(
    async ({ uid, roomId }) => {
      const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
      const [tab] = await chrome.tabs.query({
        url: 'https://www.netflix.com/*',
      })
      if (tab?.id === undefined) throw new Error('넷플릭스 탭이 없다')
      await chrome.storage.session.set({
        auth: { accessToken: 'AT-e2e', expiresAt: Date.now() + 3_600_000 },
        account: { state: 'signed-in', uid },
        'rooms.byTab': { [String(tab.id)]: roomId },
      })
      return tab.id
    },
    { uid: ME, roomId: ROOM_ID },
  )
}

interface PanelSetup {
  host: Person
  width: number
}

/** 넷플릭스 탭을 열고 계정·방 짝을 둔 뒤 패널을 패널 크기로 연다. 싱크 바가 방 상태를 그릴 때까지. */
async function openPanel(
  {
    context,
    serviceWorker,
    extensionId,
  }: { context: BrowserContext; serviceWorker: Worker; extensionId: string },
  { host, width }: PanelSetup,
): Promise<{
  panel: Page
  netflix: Page
  stomp: StompStub
  visitorIds: (string | null)[]
}> {
  const stomp = new StompStub()
  const visitorIds: (string | null)[] = []
  await serveNetflix(context)
  await serveCowatch(context, host, visitorIds)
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
  ])
  await context.routeWebSocket(`wss://cowatch.yris.live/**`, (socket) =>
    stomp.attach(socket),
  )
  const netflix = await context.newPage()
  await netflix.goto(WATCH_URL)
  const netflixTabId = await seedSession(serviceWorker)
  const panel = await context.newPage()
  await panel.setViewportSize({ width, height: 560 })
  // 넷플릭스 탭에 붙은 패널처럼 연다 — 패널은 자기 탭과 짝지은 방만 고른다.
  await panel.goto(sidepanelUrl(extensionId, netflixTabId))
  await expect(shownBarOf(panel).getByText('시즌 1 · 5화')).toBeVisible()
  return { panel, netflix, stomp, visitorIds }
}

/** 싱크 바 바깥 상자 — P01 `RoomFrame`의 `syncBar` 자리(윗줄 「시즌 1 · 5화」를 품은 직계 자식). */
function syncBarOf(panel: Page): Locator {
  return panel
    .getByRole('region', { name: 'P01' })
    .locator(':scope > div > div')
    .filter({ has: panel.getByText('시즌 1 · 5화') })
}

/** 싱크 바에 보이는 부분 — 화면 낭독기용 알림 자리(`sync-bar-announcer`)를 뺀 직계 자식. */
function shownBarOf(panel: Page): Locator {
  return syncBarOf(panel).locator(
    ':scope > :not([data-testid="sync-bar-announcer"])',
  )
}

async function topOf(locator: Locator): Promise<number> {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('보이지 않는 요소')
  return box.y
}

async function boxOf(locator: Locator) {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('보이지 않는 요소')
  return box
}

test('패널 380×560에서 12초 뒤(Drift)를 접으면 채팅 머리 → 싱크 바 → 목록 → 입력창이고, 접힌 싱크 바는 45px±2, 목록이 남은 높이를 가진다 — #101', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { panel, netflix } = await openPanel(
    { context, serviceWorker, extensionId },
    { host: MINWOO, width: 380 },
  )
  // 입장 맞춤(방 기준 30초 근처로 이동)이 끝나 방 기준을 따라 재생하는 중에 12초 뒤로 물러난다.
  await expect(shownBarOf(panel).getByText(/^재생 중/)).toBeVisible()
  await expect
    .poll(() =>
      netflix.evaluate(() => document.querySelector('video')?.currentTime ?? 0),
    )
    .toBeGreaterThan(ROOM_POSITION_MS / 1000 - 1)
  await netflix.evaluate(() => {
    const video = document.querySelector('video')
    if (video) video.currentTime = Math.max(0, video.currentTime - 12)
  })
  await expect(
    shownBarOf(panel).getByText(/^방 기준보다 1[1-3]초 뒤예요$/),
  ).toBeVisible()

  await panel.getByRole('button', { name: '싱크 바 접기' }).click()
  await expect(
    panel.getByRole('button', { name: '싱크 바 펼치기' }),
  ).toHaveAttribute('aria-expanded', 'false')
  await expect(
    shownBarOf(panel).getByText(/^재생 중 · 1[1-3]초 뒤$/),
  ).toBeVisible()
  await expect(shownBarOf(panel).getByText(/방 기준보다/)).toHaveCount(0)

  const chatHeader = panel.getByRole('heading', { level: 1 })
  const syncBar = syncBarOf(panel)
  const list = panel.getByRole('log', { name: '채팅 메시지' })
  const composer = panel.getByRole('textbox', { name: '메시지 보내기' })
  const tops = [
    await topOf(chatHeader),
    await topOf(syncBar),
    await topOf(list),
    await topOf(composer),
  ]
  const bar = await boxOf(syncBar)
  const frame = await boxOf(panel.getByRole('region', { name: 'P01' }))
  const body = await boxOf(
    panel
      .getByRole('region', { name: 'P01' })
      .locator(':scope > div > div')
      .last(),
  )

  expect(tops).toStrictEqual([...tops].sort((a, b) => a - b))
  expect(new Set(tops).size).toBe(tops.length)
  expect(bar.height).toBeGreaterThanOrEqual(43)
  expect(bar.height).toBeLessThanOrEqual(47)
  // 본문(목록·입력창)이 싱크 바 아래부터 P01 끝까지 남은 높이를 다 가진다.
  expect(body.y).toBeCloseTo(bar.y + bar.height, 0)
  expect(body.y + body.height).toBeCloseTo(frame.y + frame.height, 0)
})

test('방장 닉네임 30자·패널 폭 320px이면 방장 이름만 말줄임하고 회차·상태 문구는 온전하며 가로 스크롤이 없다 — #102', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const longHost: Person = {
    ...MINWOO,
    nickname: '가나다라마바사아자차카타파하가나다라마바사아자차카타파하거너',
  }
  const { panel } = await openPanel(
    { context, serviceWorker, extensionId },
    { host: longHost, width: 320 },
  )
  const shown = shownBarOf(panel)
  await expect(shown.getByText(/^재생 중/)).toBeVisible()

  const syncBar = syncBarOf(panel)
  const episode = shown.getByText('시즌 1 · 5화')
  const hostName = shown.getByText(`방장 ${longHost.nickname}`)
  const status = shown.getByText(/^재생 중/)
  const fits = (locator: Locator) =>
    locator.evaluate((node) => node.scrollWidth <= node.clientWidth)

  expect(await fits(episode)).toBe(true)
  expect(await fits(status)).toBe(true)
  expect(await fits(hostName)).toBe(false)
  expect(
    await hostName.evaluate((node) => getComputedStyle(node).textOverflow),
  ).toBe('ellipsis')
  const bar = await boxOf(syncBar)
  expect(bar.x + bar.width).toBeLessThanOrEqual(320)
  expect(
    await panel.evaluate(
      () =>
        document.documentElement.scrollWidth <=
        document.documentElement.clientWidth,
    ),
  ).toBe(true)
})

test('방장 PLAYING에서 방이 끝나면 채팅 머리 → 종료 띠 → 싱크 바 윗줄 「방 종료」 → 목록 → 입력창이다 — #109', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { panel, stomp } = await openPanel(
    { context, serviceWorker, extensionId },
    { host: YEONGPYO, width: 380 },
  )
  // 방장 싱크 바 — 첫 보고 맞춤 중(HostAligning)이거나 보고 중(Host)이다. 조작 버튼은 없다.
  await expect(
    shownBarOf(panel).getByText(/^(재생 중|방 위치에 맞추는 중…)$/),
  ).toBeVisible()

  stomp.message(`/topic/rooms/${ROOM_ID}/room`, {
    eventId: 'e_end',
    type: 'room.ended',
    roomId: ROOM_ID,
    at: '2026-10-06T00:10:00Z',
    payload: { reason: 'HOST_ENDED' },
  })
  const band = panel.getByRole('status').filter({ hasText: '방이 끝났어요' })
  await expect(band).toBeVisible()
  const syncBar = syncBarOf(panel)
  await expect(shownBarOf(panel).getByText('방 종료')).toBeVisible()

  const tops = [
    await topOf(panel.getByRole('heading', { level: 1 })),
    await topOf(band),
    await topOf(syncBar),
    await topOf(panel.getByRole('log', { name: '채팅 메시지' })),
    await topOf(panel.getByRole('textbox', { name: '메시지 보내기' })),
  ]

  expect(tops).toStrictEqual([...tops].sort((a, b) => a - b))
  expect(new Set(tops).size).toBe(tops.length)
  await expect(syncBar.getByRole('button')).toHaveCount(0)
})

test('채팅 설정에서 영어로 바꾸고 패널 페이지를 새로 열어도 영어다 — #68', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { panel } = await openPanel(
    { context, serviceWorker, extensionId },
    { host: MINWOO, width: 380 },
  )
  await panel.getByRole('button', { name: '채팅 메뉴' }).click()
  await panel.getByRole('menuitem', { name: '설정' }).click()
  // 크롬 표시 언어가 한국어라 첫 값은 한국어다(SD-16).
  await panel.getByRole('button', { name: '언어: 한국어' }).click()
  await panel.getByRole('option', { name: 'English' }).click()
  await expect(
    panel.getByRole('button', { name: 'Language: English' }),
  ).toBeVisible()

  await panel.reload()

  await expect(panel.locator('html')).toHaveAttribute('lang', 'en')
  await panel.getByRole('button', { name: 'Chat menu' }).click()
  await panel.getByRole('menuitem', { name: 'Settings' }).click()
  await expect(
    panel.getByRole('button', { name: 'Language: English' }),
  ).toBeVisible()
})

test('cowatch REST와 STOMP CONNECT가 쿠키의 방문자 번호를 X-Yris-Visitor-Id로 싣는다', async ({
  context,
  serviceWorker,
  extensionId,
}) => {
  const { stomp, visitorIds } = await openPanel(
    { context, serviceWorker, extensionId },
    { host: MINWOO, width: 380 },
  )

  expect(visitorIds.length).toBeGreaterThan(0)
  expect(visitorIds).toEqual(visitorIds.map(() => VISITOR_ID))
  await expect.poll(() => stomp.connects.length).toBeGreaterThan(0)
  expect(stomp.connects.map((headers) => headers['X-Yris-Visitor-Id'])).toEqual(
    stomp.connects.map(() => VISITOR_ID),
  )
})
