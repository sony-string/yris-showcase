import type { BrowserContext, Page, Worker } from '@playwright/test'
import { expect, test } from './fixtures'

/**
 * 웹 → 확장 인계 e2e(SPEC-FDH-234-ext-handoff §4 케이스 72·73)와 탭 전용 패널. 서버 없이 돈다.
 *
 * - 시험 페이지: 운영 빌드의 외부 연결 주소 `https://yris.live/*`를 Playwright가 가로채 준다 —
 *   웹 출처로 메시지를 보낸다
 * - 넷플릭스·TVING: 확장이 `chrome.tabs.create`로 연 탭의 첫 문서 요청은 Playwright 가로채기에 잡히지
 *   않는다(실측). 그래서 이름 풀이를 막아 실제 OTT로 나가지 않게 하고, 탭 수는 확장이 보는
 *   탭 주소(`chrome.tabs.query`)로 센다
 */

const WEB_ORIGIN = 'https://yris.live'
const TEST_PAGE = `${WEB_ORIGIN}/e2e/handoff`
const NETFLIX_URL = 'https://www.netflix.com/watch/81234567'

test.use({
  launchArgs: [
    '--host-resolver-rules=MAP www.netflix.com ~NOTFOUND, MAP www.tving.com ~NOTFOUND',
  ],
})

/** 시험 페이지의 `chrome.runtime` — 외부 연결 주소에만 열린다. */
interface PageRuntime {
  sendMessage(
    extensionId: string,
    message: unknown,
    callback: (response: unknown) => void,
  ): void
  lastError?: unknown
}

/** 서비스 워커의 `chrome` 중 여기서 읽는 것. */
interface WorkerChrome {
  tabs: {
    query(query: { url: string }): Promise<{ id?: number; url?: string }[]>
    get(tabId: number): Promise<{ url?: string }>
    update(tabId: number, properties: { active: boolean }): Promise<unknown>
  }
  storage: {
    session: { get(key: string): Promise<Record<string, unknown>> }
  }
  sidePanel: {
    getOptions(options: {
      tabId: number
    }): Promise<{ path?: string; enabled?: boolean }>
  }
  runtime: {
    getContexts(filter: {
      contextTypes: string[]
    }): Promise<{ documentId?: string; documentUrl?: string }[]>
  }
}

async function routeTestPage(context: BrowserContext): Promise<void> {
  await context.route(`${WEB_ORIGIN}/**`, (route) =>
    route.fulfill({
      contentType: 'text/html; charset=utf-8',
      body: '<!doctype html><title>YRIS e2e</title><button id="open">방 입장하기</button>',
    }),
  )
}

/** 「방 입장하기」를 누르면 웹처럼 응답을 기다리지 않고 open-room을 보낸다(계약 4-3). */
async function armOpenRoom(
  page: Page,
  extensionId: string,
  room: { roomId: string; ottUrl: string } = {
    roomId: 'R',
    ottUrl: NETFLIX_URL,
  },
): Promise<void> {
  await page.evaluate(
    ({ id, roomId, ottUrl }) => {
      const runtime = (
        globalThis as unknown as { chrome: { runtime: PageRuntime } }
      ).chrome.runtime
      // 한 번만 보낸다 — 방을 바꿔 다시 걸면 앞 방이 따라 나가지 않게.
      const button = document.getElementById('open') as HTMLButtonElement
      button.onclick = () => {
        runtime.sendMessage(id, { type: 'open-room', roomId, ottUrl }, () => {
          void runtime.lastError
        })
      }
    },
    { id: extensionId, ...room },
  )
}

/** 확장이 보는 넷플릭스 탭 수. */
async function netflixTabCount(serviceWorker: Worker): Promise<number> {
  return serviceWorker.evaluate(async () => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    const tabs = await chrome.tabs.query({ url: 'https://www.netflix.com/*' })
    return tabs.length
  })
}

/** 백그라운드가 쓴 넘김 시각들(탭마다 `rooms.handoffs`의 `at`). */
async function handoffTimes(serviceWorker: Worker): Promise<number[]> {
  return serviceWorker.evaluate(async () => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    const stored = await chrome.storage.session.get('rooms.handoffs')
    const handoffs = (stored['rooms.handoffs'] ?? {}) as Record<
      string,
      { at: number }
    >
    return Object.values(handoffs).map((handoff) => handoff.at)
  })
}

/** 방과 짝지은 넷플릭스 탭 ID(`rooms.byTab`). 아직 없으면 `null`. */
async function pairedTabId(
  serviceWorker: Worker,
  roomId: string,
): Promise<number | null> {
  return serviceWorker.evaluate(async (room) => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    const stored = await chrome.storage.session.get('rooms.byTab')
    const byTab = (stored['rooms.byTab'] ?? {}) as Record<string, string>
    const entry = Object.entries(byTab).find(([, value]) => value === room)
    return entry ? Number(entry[0]) : null
  }, roomId)
}

/** 그 탭에 켜진 패널 주소. 켜지 않았으면 `null`. */
async function panelPathOf(
  serviceWorker: Worker,
  tabId: number,
): Promise<string | null> {
  return serviceWorker.evaluate(async (id) => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    const options = await chrome.sidePanel.getOptions({ tabId: id })
    return options.enabled ? (options.path ?? null) : null
  }, tabId)
}

/** 살아 있는 패널 문서들 — 주소의 `?tabId=…`와 문서 ID. */
async function panelDocuments(
  serviceWorker: Worker,
): Promise<{ query: string; documentId: string }[]> {
  return serviceWorker.evaluate(async () => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    const contexts = await chrome.runtime.getContexts({
      contextTypes: ['SIDE_PANEL'],
    })
    return contexts
      .map((context) => ({
        // 막 뜬 패널은 주소가 아직 비어 있다.
        query: context.documentUrl ? new URL(context.documentUrl).search : '',
        documentId: context.documentId ?? '',
      }))
      .sort((a, b) => a.query.localeCompare(b.query))
  })
}

/** 그 탭을 그 창의 활성 탭으로. */
async function activateTab(serviceWorker: Worker, tabId: number) {
  await serviceWorker.evaluate(async (id) => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    await chrome.tabs.update(id, { active: true })
  }, tabId)
}

/**
 * 그 탭에서 크롬 툴바의 확장 아이콘을 누른다 — CDP `Extensions.triggerAction`. 크롬을
 * `--enable-unsafe-extension-debugging`으로 띄워야 한다. 대상은 주소로 찾은 탭 타깃이다.
 */
async function clickToolbarIcon(
  context: BrowserContext,
  serviceWorker: Worker,
  extensionId: string,
  tabId: number,
): Promise<void> {
  const url = await serviceWorker.evaluate(async (id) => {
    const chrome = (globalThis as unknown as { chrome: WorkerChrome }).chrome
    return (await chrome.tabs.get(id)).url
  }, tabId)
  const browser = context.browser()
  if (!browser) throw new Error('브라우저 CDP 세션을 열 수 없다')
  const session = await browser.newBrowserCDPSession()
  try {
    const { targetInfos } = await session.send('Target.getTargets', {
      filter: [{ type: 'tab' }],
    })
    const target = targetInfos.find((info) => info.url === url)
    if (!target) throw new Error(`탭 타깃이 없다: ${url}`)
    await session.send('Extensions.triggerAction', {
      id: extensionId,
      targetId: target.targetId,
    })
  } finally {
    await session.detach()
  }
}

test('빌드한 확장에 시험 페이지가 ping을 보내면 규약 3으로 답한다 — #72 · FDH-409 #63', async ({
  page,
  context,
  extensionId,
}) => {
  await routeTestPage(context)
  await page.goto(TEST_PAGE)

  const response = await page.evaluate(
    (id) =>
      new Promise((resolve) => {
        const runtime = (
          globalThis as unknown as { chrome: { runtime: PageRuntime } }
        ).chrome.runtime
        runtime.sendMessage(id, { type: 'ping' }, resolve)
      }),
    extensionId,
  )

  expect(response).toEqual({ installed: true, protocolVersion: 4 })
})

test('시험 페이지에서 같은 방 넘김을 두 번 눌러도 넷플릭스 탭은 하나다 — #73', async ({
  page,
  context,
  extensionId,
  serviceWorker,
}) => {
  await routeTestPage(context)
  await page.goto(TEST_PAGE)
  await armOpenRoom(page, extensionId)

  await page.getByRole('button', { name: '방 입장하기' }).click()
  await expect.poll(() => netflixTabCount(serviceWorker)).toBe(1)
  await expect.poll(() => handoffTimes(serviceWorker)).toHaveLength(1)
  const [firstAt] = await handoffTimes(serviceWorker)

  await page.bringToFront()
  await page.getByRole('button', { name: '방 입장하기' }).click()
  await expect
    .poll(async () => (await handoffTimes(serviceWorker))[0])
    .not.toBe(firstAt)

  expect(await netflixTabCount(serviceWorker)).toBe(1)
})

test.describe('탭 전용 패널', () => {
  test('넘겨받은 방의 패널은 그 넷플릭스 탭에만 켜지고, 웹 탭으로 돌아가도 패널 문서는 살아 있다', async ({
    page,
    context,
    extensionId,
    serviceWorker,
  }) => {
    const warnings: string[] = []
    serviceWorker.on('console', (message) => {
      if (message.type() === 'warning') warnings.push(message.text())
    })
    await routeTestPage(context)
    await page.goto(TEST_PAGE)
    await armOpenRoom(page, extensionId)

    await page.getByRole('button', { name: '방 입장하기' }).click()

    await expect.poll(() => pairedTabId(serviceWorker, 'R')).not.toBeNull()
    const netflixTabId = (await pairedTabId(serviceWorker, 'R')) ?? -1
    expect(await panelPathOf(serviceWorker, netflixTabId)).toBe(
      `sidepanel.html?tabId=${netflixTabId}`,
    )
    // 넷플릭스 탭이 앞으로 오면 그 탭의 패널 문서가 뜬다 — 클릭 활성화 안에서 열렸다는 뜻이다.
    await expect
      .poll(async () =>
        (await panelDocuments(serviceWorker)).map((panel) => panel.query),
      )
      .toEqual([`?tabId=${netflixTabId}`])
    const [opened] = await panelDocuments(serviceWorker)

    // 웹 탭으로 돌아간다 — 패널은 숨지만 같은 문서가 살아 있어 실시간 연결이 끊기지 않는다.
    await page.bringToFront()
    await page.waitForTimeout(500)

    expect(await panelDocuments(serviceWorker)).toEqual([opened])
    expect(
      warnings.filter((text) => text.includes('패널을 열지 못했다')),
    ).toEqual([])
  })

  test('방 둘을 넘겨받으면 넷플릭스 탭마다 그 탭의 패널 문서가 따로 뜬다', async ({
    page,
    context,
    extensionId,
    serviceWorker,
  }) => {
    await routeTestPage(context)
    await page.goto(TEST_PAGE)

    await armOpenRoom(page, extensionId)
    await page.getByRole('button', { name: '방 입장하기' }).click()
    await expect.poll(() => pairedTabId(serviceWorker, 'R')).not.toBeNull()
    await expect.poll(() => panelDocuments(serviceWorker)).toHaveLength(1)

    await page.bringToFront()
    await armOpenRoom(page, extensionId, {
      roomId: 'S',
      ottUrl: 'https://www.netflix.com/watch/87654321',
    })
    await page.getByRole('button', { name: '방 입장하기' }).click()
    await expect.poll(() => pairedTabId(serviceWorker, 'S')).not.toBeNull()

    const tabR = await pairedTabId(serviceWorker, 'R')
    const tabS = await pairedTabId(serviceWorker, 'S')
    expect(tabR).not.toBe(tabS)
    await expect
      .poll(async () =>
        (await panelDocuments(serviceWorker)).map((panel) => panel.query),
      )
      .toEqual([`?tabId=${tabR}`, `?tabId=${tabS}`].sort())
    expect(await netflixTabCount(serviceWorker)).toBe(2)
  })

  test.describe('툴바 아이콘으로 끄기', () => {
    // 툴바 아이콘 클릭(CDP `Extensions.triggerAction`)은 이 플래그가 있어야 열린다.
    test.use({
      launchArgs: [
        '--host-resolver-rules=MAP www.netflix.com ~NOTFOUND',
        '--enable-unsafe-extension-debugging',
      ],
    })

    test('한 넷플릭스 탭의 패널을 툴바 아이콘으로 닫아도 다른 탭의 패널은 그대로 남는다 — #33', async ({
      page,
      context,
      extensionId,
      serviceWorker,
    }) => {
      await routeTestPage(context)
      await page.goto(TEST_PAGE)
      await armOpenRoom(page, extensionId)
      await page.getByRole('button', { name: '방 입장하기' }).click()
      await expect.poll(() => pairedTabId(serviceWorker, 'R')).not.toBeNull()
      await expect.poll(() => panelDocuments(serviceWorker)).not.toEqual([])

      await page.bringToFront()
      await armOpenRoom(page, extensionId, {
        roomId: 'S',
        ottUrl: 'https://www.netflix.com/watch/87654321',
      })
      await page.getByRole('button', { name: '방 입장하기' }).click()
      await expect.poll(() => pairedTabId(serviceWorker, 'S')).not.toBeNull()
      const tabR = (await pairedTabId(serviceWorker, 'R')) ?? -1
      const tabS = (await pairedTabId(serviceWorker, 'S')) ?? -1
      await expect
        .poll(async () => (await panelDocuments(serviceWorker)).length)
        .toBeGreaterThan(0)
      const panelR = (await panelDocuments(serviceWorker)).find(
        (panel) => panel.query === `?tabId=${tabR}`,
      )

      // S 탭에서 툴바 아이콘을 누른다 — 크롬이 그 탭의 패널을 닫는다.
      await activateTab(serviceWorker, tabS)
      await clickToolbarIcon(context, serviceWorker, extensionId, tabS)
      await expect
        .poll(async () =>
          (await panelDocuments(serviceWorker)).map((panel) => panel.query),
        )
        .not.toContain(`?tabId=${tabS}`)

      // R 탭으로 돌아가도 R 탭 패널은 닫히거나 새로 뜨지 않은 같은 문서다(실시간 연결이 이어짐).
      // 창 전체 패널(v0.0.5까지)은 여기서 패널 문서가 하나도 남지 않는다.
      await activateTab(serviceWorker, tabR)
      await page.waitForTimeout(500)
      const remaining = await panelDocuments(serviceWorker)
      expect(remaining).not.toEqual([])
      expect(remaining).toEqual([panelR])
    })
  })
})
