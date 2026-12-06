import { act, screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { server } from '@/mocks/server'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import { COWATCH_SCENES } from './-landing/closing-stills'
import {
  AUTO_REVEAL_EPISODE,
  FRIEREN_SCENES,
  frierenStillUrl,
} from './-landing/frieren-episodes'

/**
 * 랜딩(/landing) 표지와 마무리 — 두 기능(01 가이드 · 02 같이보기)을 따로 소개하는 문과 같은 크기의 두 갈래.
 *
 * 마무리의 포스터는 서비스 작품 목록(`GET /v1/anime`)과 같이보기 작품 목록(`GET /v1/cowatch/titles`)을 그대로
 * 쓰므로 응답을 테스트 안에서 덮어 고정한다. 챕터 안의 내용은 챕터 소유 파일의 테스트(`landing-guide`·`landing-cowatch`)가 진다.
 */

function region(id: string): HTMLElement {
  const found = within(screen.getByRole('main'))
    .getAllByRole('region')
    .find((element) => element.id === id)
  if (found === undefined) throw new Error(`#${id} 영역이 없다`)
  return found
}

function door(name: string): HTMLElement {
  return within(region('hero')).getByRole('article', { name })
}

function choice(name: string): HTMLElement {
  return within(region('closing')).getByRole('article', { name })
}

/** 갈래 안 흐르는 포스터 줄의 트랙 — 원본 목록과 복제 목록을 함께 품고 옮겨지는 요소. */
function posterTrack(list: HTMLElement): HTMLElement {
  const track = list.parentElement
  if (track === null) throw new Error('포스터 줄 트랙이 없다')
  return track
}

/** 같이보기 갈래의 대체 스틸 줄 — 링크 없는 장식 줄(보조 기술에서 숨김)의 첫 벌 그림 주소. */
function stillRowSources(cowatch: HTMLElement): (string | null)[] {
  const row = cowatch.querySelector<HTMLElement>(
    '[aria-hidden="true"].group\\/marquee',
  )
  const firstSet = row?.querySelector('ul')
  if (firstSet === null || firstSet === undefined) return []
  return [...firstSet.querySelectorAll('img')].map((image) =>
    image.getAttribute('src'),
  )
}

/** 같이보기 문구의 각주 — 「OTT」라고 쓴 덩어리마다 한 줄. */
const OTT_FOOTNOTE = '* 넷플릭스·TVING·쿠팡플레이를 지원해요.'

function cowatchTitles(
  items: { cowatchTitleId: number; animeId: number | null }[],
) {
  return http.get('*/v1/cowatch/titles', () =>
    HttpResponse.json({
      items: items.map((item) => ({
        ...item,
        title: { ko: `같이보기 ${item.cowatchTitleId}`, en: null },
      })),
      page: 1,
      size: 20,
      total: items.length,
    }),
  )
}

function card(animeId: number, title: string, hasViewableGuide: boolean) {
  return {
    animeId,
    title,
    coverAssetUrl: `https://cdn.yris.test/covers/${animeId}.jpg`,
    genreCode: null,
    totalEpisodes: null,
    recentView: null,
    hasViewableGuide,
  }
}

describe('랜딩(/landing) 표지 — 두 기능 문', () => {
  it('표지 제목은 두 기능 이름과 쓰는 상황을 말하고, 따로 선 리드 없이 그 아래 01 가이드·02 같이보기 문이 순서대로 선다', async () => {
    await renderApp({ initialPath: '/landing' })

    const hero = region('hero')
    const [firstDoor] = within(hero).getAllByRole('article')
    if (firstDoor === undefined) throw new Error('표지 문이 없다')

    expect(
      within(hero).getByRole('heading', {
        level: 1,
        name: /^헷갈릴 땐 가이드,\s+같이 볼 땐 같이보기$/,
      }),
    ).toBeInTheDocument()
    // 제목과 첫 문 사이에 글 단락이 없다.
    expect(
      [...hero.querySelectorAll('p')].filter(
        (paragraph) =>
          firstDoor.compareDocumentPosition(paragraph) &
          Node.DOCUMENT_POSITION_PRECEDING,
      ),
    ).toEqual([])
    expect(
      within(hero)
        .getAllByRole('article')
        .map(
          (article) =>
            within(article).getByRole('heading', { level: 2 }).textContent,
        ),
    ).toEqual(['가이드', '같이보기'])
  })

  it('가이드 문의 버튼은 「가이드 둘러보기」(작품 목록 /anime), 같이보기 문의 버튼은 「같이보기 둘러보기」(로비 /cowatch) 하나씩이고, 챕터로 내려가는 링크는 없다', async () => {
    await renderApp({ initialPath: '/landing' })

    const guide = door('가이드')
    const cowatch = door('같이보기')

    expect(within(guide).getAllByRole('link')).toHaveLength(1)
    expect(
      within(guide).getByRole('link', { name: '가이드 둘러보기' }),
    ).toHaveAttribute('href', '/anime')
    expect(within(cowatch).getAllByRole('link')).toHaveLength(1)
    expect(
      within(cowatch).getByRole('link', { name: '같이보기 둘러보기' }),
    ).toHaveAttribute('href', '/cowatch')
    expect(
      region('hero').querySelector('a[href^="/landing#"]'),
    ).not.toBeInTheDocument()
    // 아래 챕터는 그대로 페이지에 있고, 표식이 붙은 첫 섹션 제목(챕터 h2)부터 보인다.
    for (const [id, name] of [
      ['guide', '가이드'],
      ['cowatch', '같이보기'],
    ] as const) {
      const chapter = region(id)
      const [first] = within(chapter).getAllByRole('heading')
      expect(first?.tagName, id).toBe('H2')
      expect(chapter, id).toHaveAccessibleName(new RegExp(`^${name} `))
    }
  })

  it('표지의 문은 한 기능씩만 말한다 — 「필요한 것」·「이럴 때」 줄 없이, 가이드 문에는 OTT·같이보기 이야기가 없고, 같이보기 문에는 회차 경계·가이드 이야기가 없다', async () => {
    await renderApp({ initialPath: '/landing' })

    const guideText = door('가이드').textContent ?? ''
    const cowatchText = door('같이보기').textContent ?? ''

    for (const text of [guideText, cowatchText]) {
      expect(text).not.toContain('필요한 것')
      expect(text).not.toContain('이럴 때')
    }

    expect(guideText).toContain('본 회차까지만 정리한 인물·줄거리 가이드')
    for (const word of ['넷플릭스', 'OTT', '같이', '채팅', '방장', '크롬']) {
      expect(guideText, word).not.toContain(word)
    }

    expect(cowatchText).toContain('OTT* 영상을 친구와 같은 장면에서 보며 채팅')
    for (const word of ['회차까지', '본 회차', '스포일러', '가이드']) {
      expect(cowatchText, word).not.toContain(word)
    }
  })

  it('같이보기 문은 「넷플릭스」 대신 「OTT*」라고 쓰고, 글 열 맨 아래 작은 각주 「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」 한 줄에만 넷플릭스가 나온다', async () => {
    await renderApp({ initialPath: '/landing' })

    const cowatch = door('같이보기')
    const footnote = within(cowatch).getByText(OTT_FOOTNOTE)

    expect(footnote.tagName).toBe('P')
    expect(cowatch.textContent?.match(/넷플릭스/g)).toHaveLength(1)
    // 각주는 CTA 줄 아래, 글 열의 마지막 줄이다.
    expect(footnote.previousElementSibling).toContainElement(
      within(cowatch).getByRole('link', { name: '같이보기 둘러보기' }),
    )
    expect(footnote.nextElementSibling).toBeNull()
  })

  it('가이드 문의 그림은 1~3화 스틸만 이미지로 있고, 4화는 이미지 요소 없이 「아직 안 본 회차」로 잠겨 있다', async () => {
    await renderApp({ initialPath: '/landing' })

    const figure = within(door('가이드')).getByRole('figure')
    expect(figure.querySelector('figcaption')).toHaveTextContent(
      '장송의 프리렌 가이드 · 3화까지 봤을 때',
    )
    const frames = within(figure).getAllByRole('listitem')

    expect(frames).toHaveLength(4)
    expect(
      frames.map((frame) => frame.querySelector('img')?.getAttribute('src')),
    ).toEqual([
      frierenStillUrl(1),
      frierenStillUrl(2),
      frierenStillUrl(3),
      undefined,
    ])
    expect(frames[3]).toHaveTextContent('4화')
    expect(frames[3]).toHaveTextContent('아직 안 본 회차')
    expect(figure).toHaveTextContent('3화까지')
  })

  it('표지에는 큰 회차 띠·「같이 보는 중」 표식·「N화 기준」 배지가 없다', async () => {
    await renderApp({ initialPath: '/landing' })

    const hero = region('hero')

    expect(within(hero).queryByRole('slider')).not.toBeInTheDocument()
    expect(within(hero).queryByText('같이 보는 중')).not.toBeInTheDocument()
    expect(within(hero).queryByText(/화 기준$/)).not.toBeInTheDocument()
  })

  it('같이보기 문의 재생 화면은 표지에서 가장 큰 그림이라 미루지 않고 먼저 받고, 나머지 그림은 늦게 받는다', async () => {
    await renderApp({ initialPath: '/landing' })

    const images = Array.from(region('hero').querySelectorAll('img'))
    const player = images.find((image) =>
      image.getAttribute('src')?.includes(FRIEREN_SCENES.playerStill),
    )

    expect(player).toHaveAttribute('loading', 'eager')
    expect(player).toHaveAttribute('fetchpriority', 'high')
    expect(player).toHaveAttribute('alt', '')
    for (const image of images.filter((image) => image !== player)) {
      expect(image).toHaveAttribute('loading', 'lazy')
    }
  })
})

describe('랜딩(/landing) 마무리 — 같은 크기의 두 갈래', () => {
  it('마무리 제목은 옆에 그림 없이 홀로 서고, 그 바로 아래에 두 갈래가 선다', async () => {
    await renderApp({ initialPath: '/landing' })

    const closing = region('closing')
    const title = within(closing).getByRole('heading', { level: 2 })
    const firstChoice = within(closing).getAllByRole('article')[0]
    if (firstChoice === undefined) throw new Error('갈래가 없다')

    // 제목과 첫 갈래 사이에 그림이 없다.
    const between = [...closing.querySelectorAll('img')].filter(
      (image) =>
        title.compareDocumentPosition(image) &
          Node.DOCUMENT_POSITION_FOLLOWING &&
        firstChoice.compareDocumentPosition(image) &
          Node.DOCUMENT_POSITION_PRECEDING,
    )
    expect(between).toEqual([])
  })

  it('마무리는 가이드·같이보기 두 갈래이고, 둘 다 실제 작품이 흐르는 줄 + CTA 줄의 같은 짜임이다 — 가이드는 세로 포스터·「가이드 둘러보기」(/anime)만 서고 조건 글자가 없으며, 같이보기는 가로 회차 장면·「같이보기 둘러보기」(/cowatch)로 간다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            card(3, '진격의 거인', true),
            card(4, '체인소 맨', true),
            card(5, '단다단', true),
            card(6, '장송의 프리렌', true),
            card(7, '최애의 아이', false),
            card(9, '사이버펑크: 엣지러너', true),
            card(11, '나 혼자만 레벨업', true),
          ],
        }),
      ),
      cowatchTitles([
        { cowatchTitleId: 27, animeId: 11 },
        { cowatchTitleId: 15, animeId: null },
        { cowatchTitleId: 8, animeId: 4 },
        { cowatchTitleId: 3, animeId: 3 },
        { cowatchTitleId: 1, animeId: 6 },
      ]),
    )
    await renderApp({ initialPath: '/landing' })

    const closing = region('closing')
    expect(
      within(closing).getByRole('heading', { level: 2 }),
    ).toHaveAccessibleName(/^둘 중 무엇부터\s+해 볼까요\?$/)
    expect(
      within(closing)
        .getAllByRole('article')
        .map((article) => article.getAttribute('aria-labelledby')),
    ).toEqual(['closing-choice-guide', 'closing-choice-cowatch'])

    const guide = choice('가이드')
    const guideWall = await within(guide).findByRole('list', {
      name: '가이드가 있는 작품',
    })
    // 가이드가 있는 작품 전부 — 같이보기 갈래에 선 작품(11·4·3·6)은 뒤로 밀려 두 줄의 앞머리가 겹치지 않는다.
    expect(
      within(guideWall)
        .getAllByRole('link')
        .map((link) => link.getAttribute('href')),
    ).toEqual([5, 9, 3, 4, 6, 11].map((id) => `/anime/${id}/guide`))
    expect(
      within(guideWall).getByRole('link', {
        name: '장송의 프리렌 가이드 보기',
      }),
    ).toBeInTheDocument()
    expect(within(guide).queryByText('최애의 아이')).not.toBeInTheDocument()
    const guideCta = within(guide).getByRole('link', {
      name: '가이드 둘러보기',
    })
    expect(guideCta).toHaveAttribute('href', '/anime')
    // CTA 줄에는 버튼 하나뿐이다 — 「로그인 없이」 같은 조건 글자가 없다.
    expect(guideCta.parentElement?.children).toHaveLength(1)
    expect(guide).not.toHaveTextContent('로그인 없이')
    expect(guide.textContent).not.toMatch(/넷플릭스|OTT/)

    const cowatch = choice('같이보기')
    const cowatchWall = await within(cowatch).findByRole('list', {
      name: '같이 볼 수 있는 작품',
    })
    // 같이보기 목록에 있고 우리 작품과 이어진 작품(11·4·3·6)의 장면만, 장면 목록 순서대로 — 칸은 그 작품의 로비로 간다.
    expect(
      within(cowatchWall)
        .getAllByRole('link')
        .map((link) => link.getAttribute('href')),
    ).toEqual([
      '/cowatch?cowatchTitleId=1',
      '/cowatch?cowatchTitleId=27',
      '/cowatch?cowatchTitleId=8',
      '/cowatch?cowatchTitleId=3',
    ])
    expect(
      within(cowatchWall).getByRole('link', {
        name: '나 혼자만 레벨업 같이 볼 방 찾기',
      }),
    ).toBeInTheDocument()
    // 그림은 가로 16:9 회차 장면(TMDB 정적 주소)이고, 칸 아래에 「작품 · N화」가 붙는다.
    expect(
      within(cowatchWall)
        .getAllByRole('link')
        .map((link) => link.querySelector('img')?.getAttribute('src')),
    ).toEqual(
      [6, 11, 4, 3].map((animeId) => {
        const scene = COWATCH_SCENES.find((item) => item.animeId === animeId)
        return `https://image.tmdb.org/t/p/w780${scene?.path ?? ''}`
      }),
    )
    expect(cowatchWall).toHaveTextContent('나 혼자만 레벨업 · 3화')
    expect(cowatchWall.querySelector('.aspect-video')).not.toBeNull()
    expect(
      within(cowatch).getByRole('link', { name: '같이보기 둘러보기' }),
    ).toHaveAttribute('href', '/cowatch')
    // 조건 「PC 크롬에서」 자리는 크롬 웹 스토어로 가는 「PC 크롬에 확장 설치」 링크다(R9).
    expect(
      within(cowatch).getByRole('link', { name: /^PC 크롬에 확장 설치/ }),
    ).toHaveAttribute('target', '_blank')
    expect(cowatch).toHaveTextContent('OTT* 재생 화면 옆 패널에서 같이 봐요')
    expect(cowatch.textContent).not.toMatch(/가이드|넷플릭스/)
  })

  it('같이보기 갈래 문장의 「OTT*」 각주는 갈래 상자 바로 아래 한 줄이다 — 상자 안에 넣지 않아 두 갈래의 짜임이 같다', async () => {
    await renderApp({ initialPath: '/landing' })

    const closing = region('closing')
    const footnote = within(closing).getByText(OTT_FOOTNOTE)

    expect(choice('같이보기')).not.toContainElement(footnote)
    expect(choice('가이드')).not.toContainElement(footnote)
    expect(closing.textContent?.match(/넷플릭스/g)).toHaveLength(1)
  })

  it('가이드 갈래의 포스터 줄에는 가이드가 있고 커버가 있는 작품이 전부 실린다 — 커버 없는 작품은 빠진다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            { ...card(1, '커버 없음', true), coverAssetUrl: null },
            ...[2, 3, 4, 5, 6, 7, 8].map((id) => card(id, `작품 ${id}`, true)),
          ],
        }),
      ),
      cowatchTitles([]),
    )
    await renderApp({ initialPath: '/landing' })

    const wall = await within(choice('가이드')).findByRole('list', {
      name: '가이드가 있는 작품',
    })

    expect(
      within(wall)
        .getAllByRole('link')
        .map((link) => link.getAttribute('href')),
    ).toEqual([2, 3, 4, 5, 6, 7, 8].map((id) => `/anime/${id}/guide`))
  })

  it('포스터가 적어도 줄은 원본을 되풀이해 빈틈없이 흐르고, 되풀이·복제 칸은 보조 기술에서 숨기고 탭 순서에서 뺀다 — 같은 이름의 링크는 원본 한 번만 들린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [card(3, '진격의 거인', true), card(4, '체인소 맨', true)],
        }),
      ),
      cowatchTitles([]),
    )
    await renderApp({ initialPath: '/landing' })

    const guide = choice('가이드')
    const wall = await within(guide).findByRole('list', {
      name: '가이드가 있는 작품',
    })
    const track = posterTrack(wall)
    const allLinks = [...track.querySelectorAll('a')]

    // 두 장이라도 한 벌을 여러 번 되풀이해 채우고, 같은 벌을 하나 더 잇는다.
    expect(allLinks.length).toBeGreaterThanOrEqual(16)
    expect(track.children).toHaveLength(2)
    expect(track.children[1]).toHaveAttribute('aria-hidden', 'true')
    expect(
      within(wall)
        .getAllByRole('link')
        .map((link) => link.getAttribute('href')),
    ).toEqual(['/anime/3/guide', '/anime/4/guide'])
    expect(
      within(guide).getAllByRole('link', { name: '진격의 거인 가이드 보기' }),
    ).toHaveLength(1)
    const tabbable = allLinks.filter((link) => link.tabIndex !== -1)
    expect(tabbable).toHaveLength(2)
    for (const link of allLinks.filter((item) => item.tabIndex === -1)) {
      expect(link.closest('[aria-hidden="true"]')).not.toBeNull()
    }
  })

  it('같이보기 장면 줄도 복제 칸은 숨기고 탭 순서에서 빼, 같은 작품의 로비 링크는 한 번만 들린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [card(3, '진격의 거인', true)] }),
      ),
      cowatchTitles([
        { cowatchTitleId: 3, animeId: 3 },
        { cowatchTitleId: 8, animeId: 4 },
      ]),
    )
    await renderApp({ initialPath: '/landing' })

    const cowatch = choice('같이보기')
    const wall = await within(cowatch).findByRole('list', {
      name: '같이 볼 수 있는 작품',
    })
    const allLinks = [...posterTrack(wall).querySelectorAll('a')]

    expect(
      within(wall)
        .getAllByRole('link')
        .map((link) => link.getAttribute('href')),
    ).toEqual(['/cowatch?cowatchTitleId=8', '/cowatch?cowatchTitleId=3'])
    expect(
      within(cowatch).getAllByRole('link', {
        name: '진격의 거인 같이 볼 방 찾기',
      }),
    ).toHaveLength(1)
    expect(allLinks.filter((link) => link.tabIndex !== -1)).toHaveLength(2)
    for (const link of allLinks.filter((item) => item.tabIndex === -1)) {
      expect(link.closest('[aria-hidden="true"]')).not.toBeNull()
    }
  })

  it('같이보기 작품 목록은 다음 쪽까지 다 읽은 뒤에 거른다 — 뒤쪽에 있는 우리 작품과 이어진 작품의 장면도 줄에 실린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            card(3, '진격의 거인', true),
            card(6, '장송의 프리렌', true),
            card(11, '나 혼자만 레벨업', true),
          ],
        }),
      ),
      http.get('*/v1/cowatch/titles', ({ request }) => {
        const page = new URL(request.url).searchParams.get('page')
        const items =
          page === '2'
            ? [
                { cowatchTitleId: 3, animeId: 3 },
                { cowatchTitleId: 1, animeId: 6 },
              ]
            : [
                { cowatchTitleId: 27, animeId: 11 },
                { cowatchTitleId: 15, animeId: null },
              ]
        return HttpResponse.json({
          items: items.map((item) => ({
            ...item,
            title: { ko: `같이보기 ${item.cowatchTitleId}`, en: null },
          })),
          page: Number(page ?? '1'),
          size: 2,
          total: 4,
        })
      }),
    )
    await renderApp({ initialPath: '/landing' })

    const wall = await within(choice('같이보기')).findByRole('list', {
      name: '같이 볼 수 있는 작품',
    })

    await waitFor(() =>
      expect(
        within(wall)
          .getAllByRole('link')
          .map((link) => link.getAttribute('href')),
      ).toEqual([
        '/cowatch?cowatchTitleId=1',
        '/cowatch?cowatchTitleId=27',
        '/cowatch?cowatchTitleId=3',
      ]),
    )
  })

  it('포스터 줄은 화면 안에서만 흐르고, 가이드 줄은 왼쪽 · 같이보기 줄은 오른쪽으로 돈다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [card(3, '진격의 거인', true)] }),
      ),
      cowatchTitles([{ cowatchTitleId: 3, animeId: 3 }]),
    )
    await renderApp({ initialPath: '/landing' })

    const guideTrack = posterTrack(
      await within(choice('가이드')).findByRole('list', {
        name: '가이드가 있는 작품',
      }),
    )
    const cowatchTrack = posterTrack(
      await within(choice('같이보기')).findByRole('list', {
        name: '같이 볼 수 있는 작품',
      }),
    )
    // jsdom의 IntersectionObserver 스텁은 처음에 「밖」이다 — 멈춰 있다.
    expect(guideTrack).toHaveClass('[animation-play-state:paused]!')
    expect(guideTrack).toHaveClass('motion-safe:animate-landing-marquee')
    expect(cowatchTrack).toHaveClass(
      'motion-safe:animate-landing-marquee-reverse',
    )

    act(() => setIntersecting(true))

    expect(guideTrack).not.toHaveClass('[animation-play-state:paused]!')
    expect(cowatchTrack).not.toHaveClass('[animation-play-state:paused]!')
  })

  it('같이보기 작품 목록이 비거나 우리 작품과 이어진 작품이 없으면 같이보기 갈래에는 정적 장면(각 작품 1~3화 TMDB 스틸) 전부가 링크 없는 장식으로 흐르고, 안내·CTA는 그대로다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [card(6, '장송의 프리렌', true)] }),
      ),
      cowatchTitles([{ cowatchTitleId: 15, animeId: null }]),
    )
    const { queryClient } = await renderApp({ initialPath: '/landing' })

    await within(choice('가이드')).findByRole('list', {
      name: '가이드가 있는 작품',
    })
    await waitFor(() => expect(queryClient.isFetching()).toBe(0))

    const cowatch = choice('같이보기')
    expect(within(cowatch).queryByRole('list')).not.toBeInTheDocument()
    // 스틸 줄은 링크 없는 장식이다 — 이미지 역할도 목록도 링크도 들리지 않는다.
    expect(within(cowatch).queryByRole('img')).not.toBeInTheDocument()
    const sources = stillRowSources(cowatch)
    expect(sources.slice(0, COWATCH_SCENES.length)).toEqual(
      COWATCH_SCENES.map(
        (still) => `https://image.tmdb.org/t/p/w780${still.path}`,
      ),
    )
    for (const image of cowatch.querySelectorAll('img')) {
      expect(image).toHaveAttribute('alt', '')
      expect(image).toHaveAttribute('loading', 'lazy')
    }
    // 저절로 흐르는 자리라 3화를 넘지 않는다.
    expect(
      COWATCH_SCENES.every((still) => still.episode <= AUTO_REVEAL_EPISODE),
    ).toBe(true)
    expect(cowatch).toHaveTextContent('원펀맨 · 1화')
    // 장면 칸은 링크가 아니다 — 갈래의 링크는 CTA와 스토어 설치 링크뿐이다.
    expect(
      within(cowatch)
        .getAllByRole('link')
        .map((link) => link.textContent),
    ).toEqual(['같이보기 둘러보기', 'PC 크롬에 확장 설치'])
    expect(
      within(cowatch).getByRole('link', { name: '같이보기 둘러보기' }),
    ).toHaveAttribute('href', '/cowatch')
  })

  it('같이보기 작품 목록 요청이 실패해도 가이드 갈래의 포스터는 그대로 흐르고, 같이보기 갈래는 정적 장면 줄과 CTA를 남긴다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [card(6, '장송의 프리렌', true)] }),
      ),
      http.get('*/v1/cowatch/titles', () =>
        HttpResponse.json({ title: 'boom' }, { status: 503 }),
      ),
    )
    const { queryClient } = await renderApp({ initialPath: '/landing' })

    await waitFor(() => expect(queryClient.isFetching()).toBe(0), {
      timeout: 4000,
    })

    expect(
      within(choice('가이드')).getByRole('link', {
        name: '장송의 프리렌 가이드 보기',
      }),
    ).toBeInTheDocument()
    const cowatch = choice('같이보기')
    expect(within(cowatch).queryByRole('list')).not.toBeInTheDocument()
    expect(stillRowSources(cowatch)).toHaveLength(COWATCH_SCENES.length)
    expect(
      within(cowatch).getByRole('link', { name: '같이보기 둘러보기' }),
    ).toHaveAttribute('href', '/cowatch')
  })

  it('같이보기 목록을 기다리는 동안에도 같이보기 갈래에는 정적 장면 줄이 흐르고, 목록이 오면 목록에 있는 작품의 장면만 로비 링크로 남는다', async () => {
    let releaseTitles = () => {}
    const titlesArrived = new Promise<void>((resolve) => {
      releaseTitles = resolve
    })
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [card(3, '진격의 거인', true)] }),
      ),
      http.get('*/v1/cowatch/titles', async () => {
        await titlesArrived
        return HttpResponse.json({
          items: [
            {
              cowatchTitleId: 3,
              animeId: 3,
              title: { ko: '같이보기 3', en: null },
            },
          ],
          page: 1,
          size: 20,
          total: 1,
        })
      }),
    )
    await renderApp({ initialPath: '/landing' })

    const cowatch = choice('같이보기')
    await within(choice('가이드')).findByRole('list', {
      name: '가이드가 있는 작품',
    })
    expect(stillRowSources(cowatch).length).toBeGreaterThan(0)

    releaseTitles()

    expect(
      await within(cowatch).findByRole('link', {
        name: '진격의 거인 같이 볼 방 찾기',
      }),
    ).toHaveAttribute('href', '/cowatch?cowatchTitleId=3')
    expect(stillRowSources(cowatch)).toEqual([])
  })

  it('작품 목록 요청이 실패해도 페이지는 그대로 서고, 마무리 두 갈래는 포스터 없이 CTA를 남긴다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ title: 'boom' }, { status: 500 }),
      ),
    )
    const { queryClient } = await renderApp({ initialPath: '/landing' })

    // 실패 응답이 목록 조회에 반영될 때까지 — 그 뒤에도 페이지가 남아 있어야 한다.
    await waitFor(() => expect(queryClient.isFetching()).toBe(0))

    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument()
    expect(
      within(choice('가이드')).queryByRole('link', { name: /가이드 보기$/ }),
    ).not.toBeInTheDocument()
    expect(
      within(choice('가이드')).getByRole('link', { name: '가이드 둘러보기' }),
    ).toHaveAttribute('href', '/anime')
    expect(
      within(choice('같이보기')).getByRole('link', {
        name: '같이보기 둘러보기',
      }),
    ).toHaveAttribute('href', '/cowatch')
    expect(
      within(choice('같이보기')).queryByRole('list'),
    ).not.toBeInTheDocument()
    // 가이드 갈래도 비었으니 같이보기 갈래에 재생 화면을 세우지 않는다 — 두 갈래가 같은 높이로 줄어든다.
    // (스토어 설치 링크의 아이콘은 장면이 아니라 뺀다.)
    expect(
      [...choice('같이보기').querySelectorAll('img')].filter(
        (image) => image.closest('a[target="_blank"]') === null,
      ),
    ).toEqual([])
  })

  it('마무리에는 FAQ가 없다', async () => {
    await renderApp({ initialPath: '/landing' })

    const closing = region('closing')
    expect(within(closing).queryByRole('group')).not.toBeInTheDocument()
    expect(
      within(closing).queryByText(/자주 묻는 질문/),
    ).not.toBeInTheDocument()
    expect(within(closing).queryByText('무료인가요?')).not.toBeInTheDocument()
  })
})
