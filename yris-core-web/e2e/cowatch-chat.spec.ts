import { expect, test } from '@playwright/test'
import type { Locator, Page, WebSocketRoute } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — JSON import에 import attribute가 필요하다.
import en from '../src/locales/en.json' with { type: 'json' }
import ko from '../src/locales/ko.json' with { type: 'json' }
import { MOCK_REQUESTER } from '../src/mocks/cowatch-catalog'

/**
 * 같이보기 웹 채팅 화면 E2E(SPEC-FDH-344-chat-web §4 케이스 17·18) — PC 배치의 두 열, 휴대폰 배치의 누르는 곳
 * 크기와 영어 글자 넘침은 레이아웃을 계산해야 보인다.
 *
 * 확장을 쓸 수 없는 환경은 `navigator.userAgentData`를 없앤 번들 Chromium이다(사파리·파이어폭스와 같다). 실시간
 * 서버는 `page.routeWebSocket`의 작은 STOMP 대역이 맡는다 — CONNECT·SUBSCRIBE에 답하고, 시험이 연결을 끊는다.
 * 목 세션은 새로고침에 사라진다 — 가입 여정으로 로그인한 뒤 앱 안에서만 이동한다.
 */

type Messages = typeof ko

const R1_TITLE = '진격의 거인 2기 같이 봐요'

function stompFrame(command: string, headers: Record<string, string>) {
  const lines = Object.entries(headers).map(([key, value]) => `${key}:${value}`)
  return `${command}\n${lines.join('\n')}\n\n\0`
}

/** STOMP 대역 — CONNECT에 CONNECTED(하트비트 없음), receipt가 달린 SUBSCRIBE에 RECEIPT로 답한다. */
async function routeRealtime(page: Page) {
  let current: WebSocketRoute | null = null
  await page.routeWebSocket(/\/ws$/, (socket) => {
    current = socket
    socket.onMessage((message) => {
      const [head = ''] = String(message).split('\n\n')
      const [command, ...lines] = head.split('\n')
      const headers = Object.fromEntries(
        lines.map((line) => {
          const colon = line.indexOf(':')
          return [line.slice(0, colon), line.slice(colon + 1)]
        }),
      )
      if (command === 'CONNECT') {
        socket.send(
          stompFrame('CONNECTED', {
            version: '1.2',
            'heart-beat': '0,0',
            'user-name': MOCK_REQUESTER.userId,
          }),
        )
      }
      if (command === 'SUBSCRIBE' && headers.receipt) {
        socket.send(stompFrame('RECEIPT', { 'receipt-id': headers.receipt }))
      }
    })
  })
  return {
    /** 서버가 연결을 닫는다(1008 — 다시 연결하지 않는다). */
    async refuse() {
      await current?.close({ code: 1008, reason: 'too-many-connections' })
    },
  }
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(Navigator.prototype, 'userAgentData', {
      configurable: true,
      get: () => undefined,
    })
  })
})

async function signUp(page: Page, messages: Messages) {
  await page.goto('/?auth=consent_required')
  await page
    .getByLabel(new RegExp(`^${messages['profile.field.birthDateLabel']}`))
    .fill('2001-04-16')
  await page
    .getByRole('checkbox', { name: messages['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: messages['auth.consent.item.terms'] })
    .check()
  await page
    .getByRole('button', { name: messages['auth.consent.submit'] })
    .click()
  await page
    .getByRole('button', { name: messages['funnel.intro.later'] })
    .click()
  await expect(page.getByRole('dialog')).toBeHidden()
}

/** 로비 R1 카드의 참여하기로 채팅 화면에 들어가 방 재생 위치가 보일 때까지 기다린다. */
async function openChat(page: Page, messages: Messages, viaMenu = false) {
  await signUp(page, messages)
  if (viaMenu)
    await page.getByRole('button', { name: messages['nav.menu'] }).click()
  await page
    .getByRole('link', { name: messages['nav.cowatch'] })
    .first()
    .click()
  // 로비가 그려질 때까지 기다린다 — 그 전에는 메인이 남아 있고, 메인 블록에도 같은 이름의 「참여하기」가 있다.
  // 메인에서 누른 참여는 메인이 내려가면 이동하지 않는다.
  await expect(
    page.getByRole('heading', {
      name: messages['cowatch.lobby.title'],
      exact: true,
    }),
  ).toBeVisible()
  await page
    .getByRole('button', {
      name: messages['cowatch.room.joinLabel'].replace('{{title}}', R1_TITLE),
    })
    .click()
  await expect(page).toHaveURL(/\/cowatch\/rooms\/r_[0-9a-f]{32}\/chat$/)
  // 영상 동기화 안내를 닫아야 연결한다.
  await page
    .getByRole('dialog', { name: messages['cowatch.chat.syncNotice.title'] })
    .getByRole('button', { name: messages['cowatch.chat.syncNotice.ok'] })
    .click()
  const card = page.getByRole('region', {
    name: messages['cowatch.chat.card.label'],
  })
  await expect(card.getByRole('timer')).toBeVisible()
  return card
}

async function boxOf(locator: Locator) {
  const box = await locator.boundingBox()
  if (box === null) throw new Error('보이지 않는 요소')
  return box
}

async function expectTouchTarget(locator: Locator) {
  const box = await boxOf(locator)
  expect(box.width).toBeGreaterThanOrEqual(44)
  expect(box.height).toBeGreaterThanOrEqual(44)
}

/** 글자가 상자를 넘치지 않는다 — 잘리거나 옆으로 밀린 글자가 없다. */
async function expectNoOverflow(locator: Locator) {
  const overflowing = await locator.evaluate((root) =>
    [root, ...root.querySelectorAll('*')]
      .filter((element) => element.scrollWidth > element.clientWidth + 1)
      .map((element) => element.textContent),
  )
  expect(overflowing).toStrictEqual([])
}

test.describe('PC 배치', () => {
  // 케이스 17
  test('마우스·폭 1440이면 왼쪽 열(방 정보·재생 카드)과 오른쪽 채팅 열(420px 이하)이 나란히 서고, 폭 900이면 위아래로 쌓인다', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      window.localStorage.setItem('yris.language', 'ko')
    })
    await page.setViewportSize({ width: 1440, height: 900 })
    await routeRealtime(page)
    const card = await openChat(page, ko)
    const info = page.getByRole('region', { name: R1_TITLE })
    const column = page.locator('[data-chat-column]')

    const wide = {
      info: await boxOf(info),
      card: await boxOf(card),
      column: await boxOf(column),
    }
    expect(wide.column.width).toBeLessThanOrEqual(420)
    expect(wide.card.y).toBeGreaterThan(wide.info.y)
    expect(wide.column.x).toBeGreaterThanOrEqual(wide.card.x + wide.card.width)
    expect(Math.abs(wide.column.y - wide.info.y)).toBeLessThan(80)
    await expect(page.getByRole('banner')).toBeVisible()

    await page.setViewportSize({ width: 900, height: 900 })

    const narrow = {
      card: await boxOf(card),
      column: await boxOf(column),
    }
    expect(narrow.column.y).toBeGreaterThanOrEqual(
      narrow.card.y + narrow.card.height,
    )
    expect(narrow.column.width).toBeLessThanOrEqual(420)
  })
})

test.describe('PC 배치 — 상담 버튼', () => {
  /**
   * 폭마다 스크롤을 처음부터 끝까지 20px씩 옮기며 상담 버튼(둘레 11px 여유 포함 — 간격 12px 안팎)과 채팅 열이 겹친
   * 가장 큰 넓이(px²)를 잰다.
   */
  async function largestOverlap(page: Page) {
    return page.evaluate(async (label) => {
      const column = document.querySelector('[data-chat-column]')
      const launcher = document.querySelector(`button[aria-label="${label}"]`)
      if (column === null || launcher === null) return -1
      const end = document.documentElement.scrollHeight - window.innerHeight
      let largest = 0
      for (let y = 0; ; y = Math.min(y + 20, end)) {
        window.scrollTo(0, y)
        await new Promise((resolve) => requestAnimationFrame(resolve))
        const a = column.getBoundingClientRect()
        const b = launcher.getBoundingClientRect()
        const width =
          Math.min(a.right, b.right + 11) - Math.max(a.left, b.left - 11)
        const height =
          Math.min(a.bottom, b.bottom + 11) - Math.max(a.top, b.top - 11)
        largest = Math.max(largest, Math.max(0, width) * Math.max(0, height))
        if (y >= end) return largest
      }
    }, ko['channelTalk.launcher'])
  }

  test('상담 버튼이 떠 있어도 폭 1024·1280·1366·1440·1920 어디서든 스크롤 처음부터 끝까지 채팅 열과 겹치지 않는다', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      window.localStorage.setItem('yris.language', 'ko')
    })
    await page.setViewportSize({ width: 1440, height: 900 })
    await routeRealtime(page)
    await openChat(page, ko)
    // 상담 버튼은 채널톡 부팅이 끝나야 선다 — 목 환경에는 채널톡이 없어 저장소만 켠다.
    await page.evaluate(async () => {
      const path = '/src/stores/channel-talk-store.ts'
      const store = (await import(/* @vite-ignore */ path)) as {
        useChannelTalkStore: { setState(state: { status: string }): void }
      }
      store.useChannelTalkStore.setState({ status: 'booted' })
    })
    await expect(
      page.getByRole('button', { name: ko['channelTalk.launcher'] }),
    ).toBeVisible()

    for (const [width, height] of [
      [1024, 768],
      [1280, 800],
      [1366, 768],
      [1440, 900],
      [1920, 1080],
    ] as const) {
      await page.setViewportSize({ width, height })
      expect(await largestOverlap(page), `폭 ${width}`).toBe(0)
    }
  })
})

test.describe('휴대폰 배치', () => {
  test.use({
    viewport: { width: 390, height: 844 },
    hasTouch: true,
    isMobile: true,
  })

  // 케이스 18
  test('영어에서 뒤로·⋯·보내기·열기·다시 연결·시트 항목이 44×44 이상이고, 재생 카드·버튼 글자가 넘치지 않는다', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      window.localStorage.setItem('yris.language', 'en')
    })
    const realtime = await routeRealtime(page)
    const card = await openChat(page, en, true)

    // 사이트 헤더·푸터는 숨는다 — 채팅 화면이 창 전체를 쓴다.
    await expect(page.getByRole('banner')).toBeHidden()
    await expect(page.getByRole('contentinfo')).toBeHidden()
    await expectTouchTarget(
      page.getByRole('link', { name: en['panel.toLobby'] }),
    )
    await expectTouchTarget(
      page.getByRole('button', { name: en['panel.room.menu'] }),
    )
    await expectTouchTarget(
      page.getByRole('button', { name: en['panel.chat.send'] }),
    )
    await expectTouchTarget(
      card.getByRole('link', { name: /^Open in Netflix/ }),
    )
    await expectNoOverflow(card)

    await page.getByRole('button', { name: en['panel.room.menu'] }).click()
    const sheet = page.getByRole('dialog', { name: en['panel.room.menu'] })
    // 스위치 줄은 라벨을 눌러도 켜고 끈다 — 라벨이 누르는 곳이다.
    await expectTouchTarget(
      sheet.locator('label', { hasText: en['panel.chat.cleanbot.name'] }),
    )
    await expectTouchTarget(
      sheet.locator('label', { hasText: en['panel.chat.darkMode.name'] }),
    )
    await expectTouchTarget(
      sheet.getByRole('button', {
        name: new RegExp(en['panel.chat.viewers.title']),
      }),
    )
    await expectNoOverflow(sheet)
    await page.keyboard.press('Escape')
    await expect(sheet).toBeHidden()

    await realtime.refuse()
    const reconnect = card.getByRole('button', {
      name: en['cowatch.sync.button.reconnect'],
    })
    await expect(reconnect).toBeVisible()
    await expectTouchTarget(reconnect)
    await expectNoOverflow(card)
  })
})

test.describe('채팅 띄우기', () => {
  // SPEC-FDH-344-popout 케이스 10
  test('「새 창으로 띄우기」를 누르면 새 창에 채팅·큰 카드가 서고, 새 창을 닫으면 원래 탭에 채팅이 돌아온다', async ({
    page,
  }) => {
    await page.addInitScript(() => {
      window.localStorage.setItem('yris.language', 'ko')
    })
    await page.setViewportSize({ width: 1440, height: 900 })
    await routeRealtime(page)
    await openChat(page, ko)

    const [popup] = await Promise.all([
      page.waitForEvent('popup'),
      page
        .getByRole('button', { name: ko['cowatch.chat.popout.window'] })
        .click(),
    ])

    // 빈 채팅 목록은 높이가 0이라 입력창으로 본다.
    await expect(
      popup.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
    ).toBeVisible()
    await expect(
      popup
        .getByRole('region', { name: ko['cowatch.chat.card.label'] })
        .getByRole('timer'),
    ).toBeVisible()
    await expect(popup).toHaveTitle(R1_TITLE)
    await expect(
      page.getByText(ko['cowatch.chat.popout.inWindowTitle']),
    ).toBeVisible()

    await popup.close()

    await expect(
      page.getByRole('textbox', { name: ko['panel.chat.placeholder'] }),
    ).toBeVisible()
    await expect(
      page.getByText(ko['cowatch.chat.popout.inWindowTitle']),
    ).toBeHidden()
  })
})
