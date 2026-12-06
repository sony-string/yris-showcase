import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import {
  test as base,
  chromium,
  type BrowserContext,
  type Route,
  type Worker,
} from '@playwright/test'

const EXTENSION_PATH = resolve('.output/chrome-mv3')

/**
 * 빌드한 확장을 올린 새 프로필(쿠키 없음). 크롬 표시 언어는 한국어로 둔다 — 패널 첫 언어가
 * 크롬 언어를 따르는지(SD-16) 볼 수 있게.
 */
export const test = base.extend<{
  context: BrowserContext
  serviceWorker: Worker
  extensionId: string
  /** 크롬에 더 넘길 실행 인자(`test.use({ launchArgs })`). 기본은 없음. */
  launchArgs: string[]
}>({
  launchArgs: [[], { option: true }],
  // Playwright 픽스처는 첫 인자를 구조 분해로 받아야 한다. 두 번째 인자는 보통 `use`인데,
  // react-hooks 린트가 훅으로 읽어 `provide`로 부른다.
  context: async ({ launchArgs }, provide) => {
    const userDataDir = mkdtempSync(join(tmpdir(), 'yris-e2e-'))
    const context = await chromium.launchPersistentContext(userDataDir, {
      channel: 'chromium',
      locale: 'ko-KR',
      args: [
        `--disable-extensions-except=${EXTENSION_PATH}`,
        `--load-extension=${EXTENSION_PATH}`,
        '--lang=ko-KR',
        ...launchArgs,
      ],
    })
    // 설문 공지(core-web #237) 공개 조회는 기본 꺼짐(204)으로 답한다 — 운영 공지를 켜고 끄는 데 따라 패널 배치가
    // 바뀌지 않게. 공지를 보는 시험은 제 route로 덮는다(나중에 건 route가 먼저 받는다).
    await context.route('https://api.yris.live/v1/notice-snackbar', (route) =>
      route.fulfill({ status: 204 }),
    )
    await provide(context)
    await context.close()
    rmSync(userDataDir, { recursive: true, force: true })
  },
  serviceWorker: async ({ context }, provide) => {
    const [existing] = context.serviceWorkers()
    await provide(existing ?? (await context.waitForEvent('serviceworker')))
  },
  extensionId: async ({ serviceWorker }, provide) => {
    await provide(new URL(serviceWorker.url()).host)
  },
})

export const expect = test.expect

/**
 * 패널 페이지를 탭으로 연다 — 사이드 패널과 같은 `sidepanel.html`이다. 패널은 자기가 붙은 탭을
 * 주소로 받는다(`src/lib/tab-panel.ts`). `tabId`를 주면 그 탭에 붙은 패널처럼 그 탭의 방을 고른다.
 */
export function sidepanelUrl(extensionId: string, tabId?: number): string {
  const query = tabId === undefined ? '' : `?tabId=${tabId}`
  return `chrome-extension://${extensionId}/sidepanel.html${query}`
}

/**
 * 8kHz·8비트·모노 무음 WAV — 길이가 있는 미디어(찾음 조건)를 파일 없이 만든다. 넷플릭스·TVING·쿠팡플레이 재생 화면
 * 픽스처가 같이 쓴다(`player.spec.ts`·`tving-player.spec.ts`·`coupang-play-player.spec.ts`).
 */
export function silentWav(seconds: number): Buffer {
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

/** 범위 요청(`Range: bytes=…`)에 206으로 답한다 — 범위를 못 받는 미디어는 크롬이 옮기지 못한다. */
export function fulfillMedia(route: Route, media: Buffer): Promise<void> {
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
