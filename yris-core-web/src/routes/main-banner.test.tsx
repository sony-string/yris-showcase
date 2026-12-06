import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { lobbyPage, roomSummary } from '@/test/cowatch-fixtures'
import { setMatchingMediaQueries } from '@/test/match-media'
import { markSessionHint } from '@/lib/session-hint'
import { useAuthStore } from '@/stores/auth-store'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 메인 공지 배너 캐러셀 (SPEC-FDH-391 §6 · §7 케이스 14~21, 13은 `lib/device-kind.test.ts`).
 *
 * 모양은 폭 쿼리(`min-width: 1024px`)로 가른다 — jsdom의 `matchMedia` 스텁에 맞는 쿼리를 주면 겹쳐 쌓기,
 * 안 주면 한 장씩이다. 겹쳐 쌓기에서 뒤 장은 `aria-hidden`이라 `getAllByRole('group')`에는 앞 장만 잡힌다.
 */

const REDUCED_MOTION = '(prefers-reduced-motion: reduce)'

const bannerRequests: URL[] = []

beforeEach(() => {
  bannerRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/main-banners')) {
      bannerRequests.push(new URL(request.url))
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
  vi.restoreAllMocks()
})

const COWATCH_TOP = { id: 1, kind: 'COWATCH_TOP' }

function image(id: number, linkUrl = `/anime?banner=${id}`) {
  return {
    id,
    kind: 'IMAGE',
    imageUrl: `https://asset.yris.test/main-banner/${id}/image.img`,
    linkUrl,
    title: `배너 ${id}`,
    description: null,
    ctaLabel: null,
  }
}

function givenBanners(items: unknown[], spotlightOn = false) {
  server.use(
    http.get('*/v1/main-banners', () =>
      HttpResponse.json({ spotlightOn, items }),
    ),
  )
}

function givenSpotlightRooms(count: number) {
  server.use(
    http.get('*/v1/visitors/rooms', () =>
      HttpResponse.json(
        lobbyPage(
          Array.from({ length: count }, (_, index) =>
            roomSummary({
              roomId: `r_b_${index + 1}`,
              title: `공개방 ${index + 1}`,
              viewerCount: 50 - index,
            }),
          ),
        ),
      ),
    ),
  )
}

async function openMain({ isWide = true } = {}) {
  if (isWide) setMatchingMediaQueries([BANNER_WIDE_QUERY])
  useAuthStore.getState().clear()
  return renderApp({ initialPath: '/' })
}

function findCarousel() {
  return screen.findByRole('region', { name: ko['mainBanner.label'] })
}

function carousel() {
  return screen.getByRole('region', { name: ko['mainBanner.label'] })
}

/** 지금 앞에 보이는 장 — 겹쳐 쌓기에서는 앞 장 하나만 접근 트리에 있다. */
function frontSlide() {
  const [front] = within(carousel()).getAllByRole('group')
  return front
}

function button(name: string) {
  return within(carousel()).queryByRole('button', { name })
}

function homeCardClicks() {
  return (window.dataLayer ?? []).flatMap((entry) =>
    (entry as { event?: string }).event === 'home_card_click'
      ? [(entry as { event_params: unknown }).event_params]
      : [],
  )
}

describe('메인 공지 배너 — 조회', () => {
  it('배너 조회는 auth 확정을 기다리지 않고 기기만 실어 나간다 — 언어권은 서버가 Accept-Language로 정한다', async () => {
    markSessionHint()
    server.use(http.post('*/auth/refresh', () => new Promise<never>(() => {})))

    await renderApp({ initialPath: '/' })

    await waitFor(() => expect(bannerRequests).toHaveLength(1))
    expect(bannerRequests[0]?.searchParams.has('lang')).toBe(false)
    expect(bannerRequests[0]?.searchParams.get('device')).toBe('pc')
  })

  it('/v1/main-banners 500이면 맨 위 없이 나머지 섹션 정상', async () => {
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {})
    server.use(
      http.get(
        '*/v1/main-banners',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openMain()

    expect(
      await screen.findByRole('region', { name: ko['curation.regionLabel'] }),
    ).toBeVisible()
    await waitFor(() =>
      expect(
        errors.mock.calls.some(([tag]) => tag === '[yris:main-banner-failure]'),
      ).toBe(true),
    )
    expect(
      screen.queryByRole('region', { name: ko['mainBanner.label'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: ko['cowatch.spotlight.title'] }),
    ).not.toBeInTheDocument()
    expect(screen.queryByText(ko['main.error.message'])).not.toBeInTheDocument()
  })

  it('모르는 kind는 버린다', async () => {
    givenBanners([{ id: 3, kind: 'VIDEO', videoUrl: 'x' }, image(7)])
    await openMain()
    await findCarousel()

    expect(frontSlide()).toHaveAccessibleName('1 / 1')
  })
})

describe('메인 공지 배너 — 모양', () => {
  it('폭 1280이면 겹쳐 쌓기 + 이전·다음 버튼', async () => {
    const user = userEvent.setup()
    givenBanners([image(7), image(9), image(11)])
    await openMain()
    await findCarousel()

    expect(within(carousel()).getAllByRole('group')).toHaveLength(1)
    expect(frontSlide()).toHaveAccessibleName('1 / 3')
    expect(button(ko['mainBanner.prev'])).toBeVisible()

    await user.click(button(ko['mainBanner.next']) as HTMLElement)
    expect(frontSlide()).toHaveAccessibleName('2 / 3')
    await user.click(button(ko['mainBanner.prev']) as HTMLElement)
    await user.click(button(ko['mainBanner.prev']) as HTMLElement)
    // 첫 장의 이전은 마지막 장이다(순환).
    expect(frontSlide()).toHaveAccessibleName('3 / 3')
  })

  it('폭 390이면 한 장씩 + 버튼 없음', async () => {
    givenBanners([image(7), image(9), image(11)])
    await openMain({ isWide: false })
    await findCarousel()

    expect(within(carousel()).getAllByRole('group')).toHaveLength(3)
    expect(button(ko['mainBanner.prev'])).not.toBeInTheDocument()
    expect(button(ko['mainBanner.next'])).not.toBeInTheDocument()
    expect(
      button(ko['mainBanner.goTo'].replace('{{n}}', '1')),
    ).toBeInTheDocument()
  })
})

describe('메인 공지 배너 — 자동 넘김', () => {
  async function openWithThreeSlides(extraQueries: string[] = []) {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'clearTimeout'],
    })
    givenBanners([image(7), image(9), image(11)])
    await openMain()
    if (extraQueries.length > 0) {
      setMatchingMediaQueries([BANNER_WIDE_QUERY, ...extraQueries])
    }
    await findCarousel()
    return userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
  }

  it('3장이면 3초 뒤 2번째 장', async () => {
    await openWithThreeSlides()

    act(() => vi.advanceTimersByTime(3_000))

    expect(frontSlide()).toHaveAccessibleName('2 / 3')
  })

  it('마우스를 올리면 그대로', async () => {
    const user = await openWithThreeSlides()

    await user.hover(frontSlide() as HTMLElement)
    act(() => vi.advanceTimersByTime(3_000))

    expect(frontSlide()).toHaveAccessibleName('1 / 3')
  })

  it('터치로 점을 누르면 손 뗀 뒤 5초 + 3초에 다음 장 — 탭이 남긴 마우스 올림으로 멈춘 채 남지 않는다', async () => {
    const user = await openWithThreeSlides()

    await user.pointer({
      keys: '[TouchA]',
      target: button('2번째 배너 보기') as HTMLElement,
    })
    expect(frontSlide()).toHaveAccessibleName('2 / 3')
    act(() => vi.advanceTimersByTime(5_000))
    act(() => vi.advanceTimersByTime(3_000))

    expect(frontSlide()).toHaveAccessibleName('3 / 3')
  })

  it('일시정지면 그대로이고 재생하면 다시 넘어간다', async () => {
    const user = await openWithThreeSlides()

    await user.click(button(ko['mainBanner.pause']) as HTMLElement)
    await user.unhover(carousel())
    act(() => vi.advanceTimersByTime(3_000))
    expect(frontSlide()).toHaveAccessibleName('1 / 3')

    await user.click(button(ko['mainBanner.play']) as HTMLElement)
    await user.unhover(carousel())
    act(() => vi.advanceTimersByTime(3_000))
    expect(frontSlide()).toHaveAccessibleName('2 / 3')
  })

  it('동작 줄이기(reduce)면 그대로', async () => {
    await openWithThreeSlides([REDUCED_MOTION])

    act(() => vi.advanceTimersByTime(3_000))

    expect(frontSlide()).toHaveAccessibleName('1 / 3')
  })

  it('자동 넘김 중에는 aria-live="off", 멈추면 polite', async () => {
    const user = await openWithThreeSlides()
    const track = frontSlide()?.parentElement

    expect(track).toHaveAttribute('aria-live', 'off')
    await user.click(button(ko['mainBanner.pause']) as HTMLElement)
    expect(track).toHaveAttribute('aria-live', 'polite')
  })
})

describe('메인 공지 배너 — 장 수', () => {
  it('1장이면 점·버튼·자동 넘김 없음', async () => {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'clearTimeout'],
    })
    givenBanners([image(7)])
    await openMain()
    await findCarousel()

    act(() => vi.advanceTimersByTime(10_000))

    expect(within(carousel()).queryAllByRole('button')).toHaveLength(0)
    expect(frontSlide()).toHaveAccessibleName('1 / 1')
  })

  it('0장이면 섹션 없음', async () => {
    givenBanners([])
    await openMain()

    await screen.findByRole('region', { name: ko['curation.regionLabel'] })
    await waitFor(() => expect(bannerRequests).toHaveLength(1))
    expect(
      screen.queryByRole('region', { name: ko['mainBanner.label'] }),
    ).not.toBeInTheDocument()
  })

  it('칸 [1위 방, A]에 공개방이 0이면 A 한 장', async () => {
    givenBanners([COWATCH_TOP, image(7)])
    givenSpotlightRooms(0)
    await openMain()
    await findCarousel()

    await waitFor(() => expect(frontSlide()).toHaveAccessibleName('1 / 1'))
    expect(
      within(frontSlide() as HTMLElement).getByRole('link'),
    ).toHaveAccessibleName('배너 7')
  })

  it('칸 [1위 방, A]에 공개방이 있으면 1위 방 카드가 첫 장이다', async () => {
    givenBanners([COWATCH_TOP, image(7)])
    givenSpotlightRooms(2)
    await openMain()
    await findCarousel()

    const front = await waitFor(() => {
      const slide = frontSlide() as HTMLElement
      expect(
        within(slide).getByText(ko['mainBanner.cowatchEyebrow']),
      ).toBeVisible()
      return slide
    })
    expect(front).toHaveAccessibleName('1 / 2')
    expect(within(front).getByRole('link', { name: '공개방 1' })).toBeVisible()
  })
})

describe('메인 공지 배너 — 같이보기 섹션 스위치', () => {
  /** 스위치를 켜고 칸에는 사진 배너 둘을 넣는다 — 방이 없으면 이 둘이 나온다. */
  function givenSpotlightOn() {
    givenBanners([COWATCH_TOP, image(7), image(9)], true)
  }

  function rankEyebrow(n: number) {
    return i18n.t('mainBanner.cowatchRankEyebrow', { n })
  }

  it('켜져 있으면 칸 배너 대신 공개방 시청자순 1~5위가 장이고 머리 문구가 「n위」다', async () => {
    const user = userEvent.setup()
    givenSpotlightOn()
    givenSpotlightRooms(7)
    await openMain()
    await findCarousel()

    const front = await waitFor(() => {
      const slide = frontSlide() as HTMLElement
      expect(slide).toHaveAccessibleName('1 / 5')
      return slide
    })
    expect(within(front).getByText(rankEyebrow(1))).toBeVisible()
    expect(within(front).getByRole('link', { name: '공개방 1' })).toBeVisible()
    expect(
      within(carousel()).queryByRole('link', { name: '배너 7' }),
    ).not.toBeInTheDocument()

    await user.click(button(ko['mainBanner.next']) as HTMLElement)

    const second = frontSlide() as HTMLElement
    expect(second).toHaveAccessibleName('2 / 5')
    expect(within(second).getByText(rankEyebrow(2))).toBeVisible()
    expect(within(second).getByRole('link', { name: '공개방 2' })).toBeVisible()
  })

  it('공개방이 3개면 3장', async () => {
    givenSpotlightOn()
    givenSpotlightRooms(3)
    await openMain()
    await findCarousel()

    await waitFor(() => expect(frontSlide()).toHaveAccessibleName('1 / 3'))
    expect(
      within(frontSlide() as HTMLElement).getByText(rankEyebrow(1)),
    ).toBeVisible()
  })

  it('공개방이 0개면 칸에 넣은 사진 배너가 그대로 나온다', async () => {
    givenSpotlightOn()
    givenSpotlightRooms(0)
    await openMain()
    await findCarousel()

    await waitFor(() => expect(frontSlide()).toHaveAccessibleName('1 / 2'))
    expect(
      within(frontSlide() as HTMLElement).getByRole('link'),
    ).toHaveAccessibleName('배너 7')
  })

  it('방 조회가 500이면 칸에 넣은 사진 배너가 그대로 나오고 실패를 남긴다', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})
    givenSpotlightOn()
    server.use(
      http.get(
        '*/v1/visitors/rooms',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    await openMain()

    // 5xx는 운영 설정대로 한 번 더 받은 뒤 실패로 친다.
    await screen.findByRole(
      'region',
      { name: ko['mainBanner.label'] },
      { timeout: 4_000 },
    )
    expect(frontSlide()).toHaveAccessibleName('1 / 2')
    expect(consoleError).toHaveBeenCalledWith(
      '[yris:cowatch-spotlight-failure]',
      { status: 500 },
    )
  })

  it('방 응답을 기다리는 동안 배너 스켈레톤이고 도착하면 방 장이다', async () => {
    let release: () => void = () => {}
    const arrived = new Promise<void>((resolve) => {
      release = resolve
    })
    givenSpotlightOn()
    server.use(
      http.get('*/v1/visitors/rooms', async () => {
        await arrived
        return HttpResponse.json(
          lobbyPage([roomSummary({ roomId: 'r_b_1', title: '공개방 1' })]),
        )
      }),
    )
    await openMain()

    expect(
      await screen.findByRole('status', { name: ko['mainBanner.loading'] }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: ko['mainBanner.label'] }),
    ).not.toBeInTheDocument()

    act(() => release())

    await findCarousel()
    expect(frontSlide()).toHaveAccessibleName('1 / 1')
    expect(
      within(frontSlide() as HTMLElement).getByText(rankEyebrow(1)),
    ).toBeVisible()
  })

  it('큰 카드는 링크 하나 안에 LIVE·시청자 수·현재 회차·작품명·방제·방장 줄이 있고, 참여하기는 링크 밖 형제 버튼이다', async () => {
    givenSpotlightOn()
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          lobbyPage([
            roomSummary({
              roomId: 'r_b_1',
              title: '공개방 1',
              viewerCount: 100,
            }),
          ]),
        ),
      ),
    )
    await openMain()
    await findCarousel()

    const link = await within(carousel()).findByRole('link', {
      name: '공개방 1',
    })
    expect(within(link).getByText(ko['cowatch.room.live'])).toBeInTheDocument()
    expect(
      within(link).getByText(
        i18n.t('cowatch.room.viewersLabel', { count: 100 }),
      ),
    ).toBeInTheDocument()
    expect(
      within(link).getByText(i18n.t('cowatch.room.now', { episode: 3 })),
    ).toBeInTheDocument()
    expect(within(link).getByText('진격의 거인')).toBeInTheDocument()
    expect(within(link).getByText(/^방장 민우 · .+ 시작$/)).toBeInTheDocument()
    expect(within(link).queryByRole('button')).not.toBeInTheDocument()
    const join = within(carousel()).getByRole('button', {
      name: i18n.t('cowatch.room.joinLabel', { title: '공개방 1' }),
    })
    expect(link.contains(join)).toBe(false)
  })

  it('방의 작품명·배너 포스터·닉네임·회차 번호가 없으면 작품 정보 없음·커버 자리표시·시작 시각만의 방장 줄·회차 칩 없음이고, 목록용 포스터로 대체하지 않는다', async () => {
    givenSpotlightOn()
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          lobbyPage([
            roomSummary({
              roomId: 'r_null',
              title: '정보 없는 방',
              anime: {
                cowatchTitleId: 99,
                animeId: null,
                title: { ko: null, en: null },
                coverAssetUrl: 'https://cdn.yris.test/covers/list.jpg',
                bannerAssetUrl: null,
              },
              host: { userId: 'u', nickname: null, nicknameCode: null },
              episodeRange: {
                start: { cowatchEpisodeId: 1, season: null, episode: null },
                end: { cowatchEpisodeId: 2, season: null, episode: null },
              },
              nowEpisode: null,
            }),
          ]),
        ),
      ),
    )
    await openMain()
    await findCarousel()

    const card = await within(carousel()).findByRole('link', {
      name: '정보 없는 방',
    })
    expect(
      within(card).getByText(ko['cowatch.room.animeUnknown']),
    ).toBeInTheDocument()
    expect(within(card).queryByRole('img')).not.toBeInTheDocument()
    expect(card.firstElementChild).toHaveClass('bg-cover-under-text')
    expect(within(card).getByText(/^\d+분 전 시작$/)).toBeInTheDocument()
    expect(within(card).queryByText(/^지금 /)).not.toBeInTheDocument()
  })

  it('영어 화면에서는 머리 문구가 en 번들 값이고 작품명은 en 값 — 없으면 ko 값이다', async () => {
    const user = userEvent.setup()
    givenSpotlightOn()
    server.use(
      http.get('*/v1/visitors/rooms', () =>
        HttpResponse.json(
          lobbyPage([
            roomSummary({ roomId: 'r_en_1', title: '영어 방', viewerCount: 9 }),
            roomSummary({
              roomId: 'r_en_2',
              title: '한국어만 방',
              viewerCount: 8,
              anime: {
                cowatchTitleId: 23,
                animeId: null,
                title: { ko: '예시 작품', en: null },
                coverAssetUrl: null,
                bannerAssetUrl: null,
              },
            }),
          ]),
        ),
      ),
    )
    setMatchingMediaQueries([BANNER_WIDE_QUERY])
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/', language: 'en' })
    const region = await screen.findByRole('region', {
      name: en['mainBanner.label'],
    })

    const first = await within(region).findByRole('link', { name: '영어 방' })
    expect(
      within(first).getByText(
        en['mainBanner.cowatchRankEyebrow'].replace('{{n}}', '1'),
      ),
    ).toBeInTheDocument()
    expect(within(first).getByText('Attack on Titan')).toBeInTheDocument()

    await user.click(
      within(region).getByRole('button', { name: en['mainBanner.next'] }),
    )
    const second = within(region).getByRole('link', { name: '한국어만 방' })
    expect(within(second).getByText('예시 작품')).toBeInTheDocument()
  })
})

describe('메인 공지 배너 — 링크·클릭 기록', () => {
  it('안쪽 링크(/anime/1/guide)는 같은 탭으로 이동한다', async () => {
    const user = userEvent.setup()
    givenBanners([image(7, '/anime/1/guide')])
    const { router } = await openMain()
    await findCarousel()

    const link = within(carousel()).getByRole('link', { name: '배너 7' })
    expect(link).not.toHaveAttribute('target')
    await user.click(link)

    await waitFor(() =>
      // 가이드 첫 화면은 곧바로 회차 주소(`/1/1`)로 넘긴다 — 같은 탭 라우터 이동이면 그 아래다.
      expect(router.state.location.pathname).toMatch(/^\/anime\/1\/guide/),
    )
  })

  it('바깥 링크(https://x.com/yris)는 새 탭이다', async () => {
    givenBanners([image(7, 'https://x.com/yris')])
    await openMain()
    await findCarousel()

    const link = within(carousel()).getByRole('link', { name: '배너 7' })
    expect(link).toHaveAttribute('href', 'https://x.com/yris')
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener')
  })

  it("2번째 장(사진)을 누르면 home_card_click {card_type:'main_banner_image', banner_id, position:2}", async () => {
    const user = userEvent.setup()
    givenBanners([image(7), image(9)])
    await openMain({ isWide: false })
    await findCarousel()

    const [, second] = within(carousel()).getAllByRole('group')
    await user.click(within(second as HTMLElement).getByRole('link'))

    expect(homeCardClicks()).toContainEqual({
      card_type: 'main_banner_image',
      banner_id: 9,
      position: 2,
    })
  })
})
