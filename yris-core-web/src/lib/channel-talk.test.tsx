import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRouter,
} from '@tanstack/react-router'
import { routeTree } from '@/routeTree.gen'
import { startChannelTalk } from '@/lib/channel-talk'
import { i18n } from '@/lib/i18n'
import { createTestQueryClient } from '@/test/test-utils'

/**
 * 채널톡 연동 — 부팅 · 상담 버튼 · 안 읽은 수 · 페이지 알림 · 표시 언어 · 유럽 방문자의 미룬 부팅.
 *
 * SDK 본체(CDN 스크립트)는 jsdom이 받지 않는다. 공식 로더가 심는 `window.ChannelIO`는 본체가 오기 전까지
 * 부른 명령을 `q`에 쌓아 두는 대기열이라, 테스트는 그 대기열로 무엇을 불렀는지 보고 부팅 · 배지 같은
 * 콜백은 대기열에서 꺼내 SDK 대신 부른다. 버튼의 자리(입력바 위 · 시트 위 · 패널 옆)는 레이아웃이라
 * jsdom이 보지 못한다 — 폭별 스크린숏으로 본다.
 */

let stopChannelTalk: (() => void) | null = null

const realResolvedOptions = Intl.DateTimeFormat.prototype.resolvedOptions

/** 브라우저 시간대 — 유럽 방문자 판정이 이 값을 본다(`lib/no-track.ts`). */
function givenTimeZone(timeZone: string) {
  vi.spyOn(Intl.DateTimeFormat.prototype, 'resolvedOptions').mockImplementation(
    function (this: Intl.DateTimeFormat) {
      return {
        ...realResolvedOptions.call(this),
        timeZone,
      } as Intl.ResolvedDateTimeFormatOptions
    },
  )
}

beforeEach(() => {
  // 로더는 문서의 첫 `<script>` 앞에 SDK 스크립트를 끼운다 — 실제 문서에는 앱 진입 스크립트가 있다.
  document.head.append(document.createElement('script'))
  // 테스트를 돌리는 기계의 시간대가 판정을 바꾸지 않게 기본은 한국으로 둔다.
  givenTimeZone('Asia/Seoul')
})

afterEach(() => {
  vi.restoreAllMocks()
  stopChannelTalk?.()
  stopChannelTalk = null
  Reflect.deleteProperty(window, 'ChannelIO')
  Reflect.deleteProperty(window, 'ChannelIOInitialized')
  document.querySelectorAll('script').forEach((script) => script.remove())
})

/**
 * 대기열에 쌓인 명령 — `[메서드, ...인자]`. 로더는 생략한 인자도 `undefined`로 넘기므로(`setPage(page, profile)`)
 * 끝에 붙은 `undefined`는 걷어 낸다.
 */
function channelCalls(): unknown[][] {
  // 로더가 아직 돌지 않았으면(미룬 부팅) 대기열 자체가 없다.
  if (!('ChannelIO' in window)) return []
  return (window.ChannelIO.q ?? []).map((args) => {
    const call: unknown[] = Array.from(args)
    while (call.length > 1 && call.at(-1) === undefined) call.pop()
    return call
  })
}

/** 대기열에서 그 메서드에 넘긴 콜백을 꺼낸다 — SDK가 부를 콜백을 테스트가 대신 부른다. */
function callbackOf<T extends (...args: never[]) => void>(method: string): T {
  const call = channelCalls().find(([name]) => name === method)
  const callback = call?.at(-1)
  if (typeof callback !== 'function') {
    throw new Error(`${method}에 넘긴 콜백이 없다`)
  }
  return callback as T
}

async function renderWithChannelTalk(initialPath: string) {
  await i18n.changeLanguage('ko')
  const router = createRouter({
    routeTree,
    context: { queryClient: createTestQueryClient() },
    history: createMemoryHistory({ initialEntries: [initialPath] }),
  })
  // 앱과 같은 순서 — 라우터가 첫 경로를 풀기 전에 시작한다(`main.tsx`).
  stopChannelTalk = startChannelTalk('test-plugin-key', router)
  await router.load()
  render(
    <QueryClientProvider client={router.options.context.queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await act(async () => {
    await router.load()
  })
  return router
}

function bootSucceeds() {
  act(() => {
    callbackOf<(error: Error | null, user: unknown) => void>('boot')(null, {})
  })
}

describe('채널톡 부팅', () => {
  it('기본 버튼을 숨기고 유입 경로 없이 표시 언어로 부팅한다', async () => {
    await renderWithChannelTalk('/')

    const [, option] = channelCalls().find(([name]) => name === 'boot') ?? []
    expect(option).toMatchObject({
      pluginKey: 'test-plugin-key',
      hideChannelButtonOnBoot: true,
      language: 'ko',
      trackDefaultEvent: false,
      trackUtmSource: false,
    })
  })

  it('부팅이 끝나기 전에는 상담 버튼을 그리지 않는다', async () => {
    await renderWithChannelTalk('/')

    expect(
      screen.queryByRole('button', { name: '상담 채팅' }),
    ).not.toBeInTheDocument()
  })

  it('부팅에 실패하면 상담 버튼을 그리지 않는다', async () => {
    await renderWithChannelTalk('/')

    act(() => {
      callbackOf<(error: Error | null, user: unknown) => void>('boot')(
        new Error('잘못된 플러그인 키'),
        null,
      )
    })

    expect(
      screen.queryByRole('button', { name: '상담 채팅' }),
    ).not.toBeInTheDocument()
  })
})

describe('상담 버튼', () => {
  it('누르면 메신저를 열고, 메신저가 열려 있는 동안은 물러섰다가 닫히면 돌아온다', async () => {
    const user = userEvent.setup()
    await renderWithChannelTalk('/')
    bootSucceeds()

    await user.click(screen.getByRole('button', { name: '상담 채팅' }))
    expect(channelCalls()).toContainEqual(['showMessenger'])

    act(() => callbackOf<() => void>('onShowMessenger')())
    expect(
      screen.queryByRole('button', { name: '상담 채팅' }),
    ).not.toBeInTheDocument()

    act(() => callbackOf<() => void>('onHideMessenger')())
    expect(
      screen.getByRole('button', { name: '상담 채팅' }),
    ).toBeInTheDocument()
  })

  it('숫자로 알릴 안 읽은 메시지는 수를, 그 밖의 안 읽은 메시지는 있다는 것만 알린다', async () => {
    await renderWithChannelTalk('/')
    bootSucceeds()
    const setBadge =
      callbackOf<(unread: number, alert: number) => void>('onBadgeChanged')

    act(() => setBadge(3, 2))
    expect(
      screen.getByRole('button', { name: '상담 채팅, 새 메시지 2개' }),
    ).toBeInTheDocument()

    act(() => setBadge(1, 0))
    expect(
      screen.getByRole('button', { name: '상담 채팅, 새 메시지 있음' }),
    ).toBeInTheDocument()

    act(() => setBadge(0, 0))
    expect(
      screen.getByRole('button', { name: '상담 채팅' }),
    ).toBeInTheDocument()
  })
})

describe('페이지 알림', () => {
  it('첫 진입과 경로가 바뀐 이동마다 쿼리를 걷은 주소를 알리고 조회를 남긴다', async () => {
    const router = await renderWithChannelTalk('/anime?q=비밀&utm_source=x')

    await act(async () => {
      await router.navigate({ to: '/anime', search: { q: '진격' } })
    })
    await act(async () => {
      await router.navigate({ to: '/cowatch' })
    })

    const pages = channelCalls().filter(([name]) => name === 'setPage')
    expect(pages).toEqual([
      ['setPage', 'http://localhost:3000/anime?utm_source=x'],
      ['setPage', 'http://localhost:3000/cowatch'],
    ])
    expect(channelCalls().filter(([name]) => name === 'track')).toEqual([
      ['track', 'PageView'],
      ['track', 'PageView'],
    ])
  })
})

describe('방문 분석', () => {
  /** 데이터 영역에 들어간 그 이름의 이벤트 정보 — GA로 넘기는 일은 GTM이 한다. */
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

  it('메신저가 열리면 그때 보던 화면 종류를 실어 support_chat_open을 보낸다', async () => {
    const router = await renderWithChannelTalk('/anime')
    bootSucceeds()

    act(() => callbackOf<() => void>('onShowMessenger')())
    act(() => callbackOf<() => void>('onHideMessenger')())
    await act(async () => {
      await router.navigate({ to: '/support' })
    })
    act(() => callbackOf<() => void>('onShowMessenger')())

    expect(eventsNamed('support_chat_open')).toEqual([
      { page_type: 'anime_list' },
      { page_type: 'support' },
    ])
  })

  it('새 상담이 만들어지면 그때 보던 화면 종류를 실어 support_chat_start를 보낸다', async () => {
    await renderWithChannelTalk('/support')
    bootSucceeds()

    act(() => callbackOf<() => void>('onChatCreated')())

    expect(eventsNamed('support_chat_start')).toEqual([
      { page_type: 'support' },
    ])
  })
})

describe('표시 언어', () => {
  it('표시 언어를 바꾸면 채널톡 사용자의 언어도 바꾼다', async () => {
    await renderWithChannelTalk('/')

    await act(async () => {
      await i18n.changeLanguage('en')
    })

    expect(channelCalls()).toContainEqual(['updateUser', { language: 'en' }])
  })
})

describe('유럽 방문자', () => {
  it('페이지를 열 때는 싣지 않고 버튼만 세운다', async () => {
    givenTimeZone('Europe/Berlin')
    await renderWithChannelTalk('/anime')

    expect('ChannelIO' in window).toBe(false)
    expect(
      screen.getByRole('button', { name: '상담 채팅' }),
    ).toBeInTheDocument()
  })

  it('버튼을 처음 누르면 그때 부팅하고 지금 페이지를 알린 뒤 메신저를 연다', async () => {
    const user = userEvent.setup()
    givenTimeZone('Europe/Berlin')
    const router = await renderWithChannelTalk('/anime')
    await act(async () => {
      await router.navigate({ to: '/cowatch' })
    })

    await user.click(screen.getByRole('button', { name: '상담 채팅' }))
    expect(channelCalls().map(([name]) => name)).toEqual(
      expect.arrayContaining(['boot', 'setPage', 'track']),
    )
    expect(channelCalls()).toContainEqual([
      'setPage',
      'http://localhost:3000/cowatch',
    ])
    expect(channelCalls()).not.toContainEqual(['showMessenger'])

    bootSucceeds()
    expect(channelCalls()).toContainEqual(['showMessenger'])
  })
})
