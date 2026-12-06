import { beforeAll, describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { setMockSignedIn } from '@/mocks/handlers'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  installTestExtension,
  setUserActivation,
  setUserAgentData,
  type ReplyBehavior,
} from '@/test/fake-extension'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 설치 안내 셋의 표시 언어·문구 키·스텁 회수(SPEC-FDH-234-web-install §4 · NFR-5).
 */

const HANDOFF_KEY_PREFIXES = [
  'cowatch.handoffTarget.',
  'cowatch.install.',
  'cowatch.unsupported.',
  'cowatch.ended.',
]

/** 한글 음절·자모 — 영어 화면에 하나라도 있으면 번역이 빠진 것이다. */
const HANGUL = /[ㄱ-ㆎ가-힣]/

beforeAll(async () => {
  await preloadCowatchRoutes()
})

function protocol(version: number): ReplyBehavior {
  return {
    kind: 'reply',
    response: { installed: true, protocolVersion: version },
  }
}

async function openInEnglish(
  path: string,
  ping: ReplyBehavior,
  update: ReplyBehavior = { kind: 'reply', response: { status: 'no_update' } },
) {
  setUserAgentData()
  setUserActivation(true)
  installTestExtension(ping, update)
  setMockSignedIn(true)
  await renderApp({ initialPath: path, language: 'en' })
  return userEvent.setup()
}

async function clickUpdateNow(user: ReturnType<typeof userEvent.setup>) {
  await user.click(
    await screen.findByRole('button', {
      name: en['cowatch.install.update.now'],
    }),
  )
}

/** 화면 하나에 닿는 길 — 끝나면 그 화면의 제목이 보인다. */
const SCREENS: [string, keyof typeof en, () => Promise<unknown>][] = [
  [
    'W10',
    'cowatch.install.missing.title',
    () => openInEnglish('/cowatch/install?create=1', { kind: 'lastError' }),
  ],
  [
    'U1',
    'cowatch.install.update.title',
    () => openInEnglish('/cowatch/install?reason=update', protocol(-1)),
  ],
  [
    'U2',
    'cowatch.install.updating.title',
    async () =>
      clickUpdateNow(
        await openInEnglish('/cowatch/install?reason=update', protocol(-1), {
          kind: 'silent',
        }),
      ),
  ],
  [
    'U3',
    'cowatch.install.updateFailed.title',
    async () =>
      clickUpdateNow(
        await openInEnglish('/cowatch/install?reason=update', protocol(-1)),
      ),
  ],
  [
    'R',
    'cowatch.install.reload.title',
    () => openInEnglish('/cowatch/install?reason=reload', protocol(5)),
  ],
  [
    'W11',
    'cowatch.install.confirmed.title',
    () => openInEnglish('/cowatch/install', protocol(4)),
  ],
  [
    'W10b',
    'cowatch.unsupported.title',
    async () => {
      installTestExtension()
      setUserAgentData({ brands: ['Google Chrome'], mobile: true })
      setMockSignedIn(true)
      await renderApp({
        initialPath: '/cowatch/unsupported?create=1',
        language: 'en',
      })
    },
  ],
  [
    'W12',
    'cowatch.ended.title',
    async () => {
      server.use(
        http.get('*/v1/rooms/:roomId', () =>
          HttpResponse.json(
            { type: 'room-not-found', title: '', status: 404, detail: '' },
            { status: 404 },
          ),
        ),
      )
      setMockSignedIn(true)
      await renderApp({
        initialPath: `/cowatch/ended?room=r_${'e'.repeat(32)}`,
        language: 'en',
      })
    },
  ],
]

describe('설치 안내 셋 문구', () => {
  // #80
  it.each(SCREENS)(
    '표시 언어가 영어면 %s 화면을 영어 문구로 그리고 한국어 글자가 없다',
    async (_label, titleKey, reach) => {
      await reach()

      expect(
        await screen.findByRole('heading', { level: 1, name: en[titleKey] }),
      ).toBeVisible()
      expect(screen.getByRole('main')).not.toHaveTextContent(HANGUL)
    },
  )

  // #81
  it('설치 안내 셋의 ko·en 키가 같고 스텁 문구 키가 남아 있지 않다', () => {
    const handoffKeys = (bundle: Record<string, string>) =>
      Object.keys(bundle)
        .filter((key) =>
          HANDOFF_KEY_PREFIXES.some((prefix) => key.startsWith(prefix)),
        )
        .sort()

    expect(handoffKeys(ko).length).toBeGreaterThan(0)
    expect(handoffKeys(ko)).toStrictEqual(handoffKeys(en))
    expect(
      [...Object.keys(ko), ...Object.keys(en)].filter((key) =>
        key.startsWith('cowatch.stub.'),
      ),
    ).toStrictEqual([])
  })

  // #83
  it('src에 FDH-234 스텁 표기가 남아 있지 않다', () => {
    const sources = import.meta.glob<string>('/src/**/*.{ts,tsx}', {
      query: '?raw',
      import: 'default',
      eager: true,
    })
    // 찾는 표기를 이 파일에 그대로 적으면 이 파일이 걸린다 — 나눠 적는다.
    const marker = ['STUB(', 'FDH-234)'].join('')

    expect(
      Object.entries(sources)
        .filter(([, source]) => source.includes(marker))
        .map(([path]) => path),
    ).toStrictEqual([])
  })
})
