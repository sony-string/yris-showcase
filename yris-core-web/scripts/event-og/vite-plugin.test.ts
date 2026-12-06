import { describe, expect, it } from 'vitest'
import { buildEventOgPages } from './vite-plugin'
import type { EventOgSource } from './vite-plugin'

/** 이벤트 목록 → 미리보기 HTML 파일 — 번역 키를 한국어 문구로 풀고 이미지 주소를 절대 주소로 만든다. */

const INDEX_HTML = `<!doctype html>
<html lang="ko">
  <head>
    <title>사이트</title>
    <meta name="description" content="사이트 설명" />
    <meta property="og:title" content="사이트" />
    <meta property="og:description" content="사이트 설명" />
    <meta property="og:image" content="https://yris.live/og-image.jpg" />
    <meta property="og:image:alt" content="사이트 그림" />
  </head>
  <body><div id="root"></div></body>
</html>
`

const MESSAGES = {
  'event.sample.title': '샘플 이벤트',
  'event.sample.description': '샘플 설명',
  'event.sample.gameTitle': '샘플 게임',
  'event.sample.gameDescription': '샘플 게임 설명',
  'event.sample.quizTitle': '샘플 퀴즈',
  'event.sample.quizDescription': '샘플 퀴즈 설명',
}

const PAGES: NonNullable<EventOgSource['pages']> = [
  {
    path: 'game',
    titleKey: 'event.sample.gameTitle',
    descriptionKey: 'event.sample.gameDescription',
  },
  {
    path: 'quiz',
    titleKey: 'event.sample.quizTitle',
    descriptionKey: 'event.sample.quizDescription',
  },
]

function event(overrides: Partial<EventOgSource> = {}): EventOgSource {
  return {
    slug: 'sample',
    titleKey: 'event.sample.title',
    descriptionKey: 'event.sample.description',
    ogImage: 'https://yris.live/images/og-event-sample.jpg',
    ...overrides,
  }
}

describe('buildEventOgPages', () => {
  it('이벤트마다 event/slug 파일을 만들고 번역 키를 한국어 문구로 푼다', () => {
    const [page] = buildEventOgPages(INDEX_HTML, [event()], MESSAGES)

    expect(page.fileName).toBe('event/sample')
    expect(page.source).toContain('<title>샘플 이벤트 | Yris</title>')
    expect(page.source).toContain(
      '<meta property="og:title" content="샘플 이벤트 | Yris" />',
    )
    expect(page.source).toContain(
      '<meta property="og:description" content="샘플 설명" />',
    )
    expect(page.source).toContain(
      '<meta property="og:image:alt" content="샘플 이벤트" />',
    )
  })

  it('public 기준 경로 이미지는 사이트 주소를 붙인다', () => {
    const [page] = buildEventOgPages(
      INDEX_HTML,
      [event({ ogImage: '/images/og-event-sample.jpg' })],
      MESSAGES,
    )

    expect(page.source).toContain(
      '<meta property="og:image" content="https://yris.live/images/og-event-sample.jpg" />',
    )
  })

  it('사이트 기본 그림(/og-image.jpg)이면 그림·대체 글은 사이트 것 그대로, 제목·설명만 이벤트 것이다', () => {
    const [page] = buildEventOgPages(
      INDEX_HTML,
      [event({ ogImage: '/og-image.jpg' })],
      MESSAGES,
    )

    expect(page.source).toContain(
      '<meta property="og:image" content="https://yris.live/og-image.jpg" />',
    )
    expect(page.source).toContain(
      '<meta property="og:image:alt" content="사이트 그림" />',
    )
    expect(page.source).toContain(
      '<meta property="og:title" content="샘플 이벤트 | Yris" />',
    )
  })

  it('번역 키가 한국어 번들에 없으면 던진다', () => {
    expect(() =>
      buildEventOgPages(
        INDEX_HTML,
        [event({ titleKey: 'event.none.title' })],
        MESSAGES,
      ),
    ).toThrow('event.none.title')
  })

  it('아래 화면이 있으면 event/slug 폴더에 첫 화면(index.html)과 화면마다 한 벌을 낸다', () => {
    const pages = buildEventOgPages(
      INDEX_HTML,
      [event({ ogImage: '/og-image.jpg', pages: PAGES })],
      MESSAGES,
    )

    expect(pages.map((page) => page.fileName)).toStrictEqual([
      'event/sample/index.html',
      'event/sample/game',
      'event/sample/quiz',
    ])
    expect(pages[0].source).toContain('<title>샘플 이벤트 | Yris</title>')
    expect(pages[1].source).toContain('<title>샘플 게임 | Yris</title>')
    expect(pages[1].source).toContain(
      '<meta property="og:description" content="샘플 게임 설명" />',
    )
    expect(pages[2].source).toContain(
      '<meta property="og:title" content="샘플 퀴즈 | Yris" />',
    )
    for (const page of pages) {
      expect(page.source).toContain(
        '<meta property="og:image" content="https://yris.live/og-image.jpg" />',
      )
      expect(page.source).toContain(
        '<meta property="og:image:alt" content="사이트 그림" />',
      )
    }
  })

  it('아래 화면이 없는 이벤트는 그대로 event/slug 파일 하나다', () => {
    const pages = buildEventOgPages(
      INDEX_HTML,
      [event({ slug: 'plain', pages: [] }), event({ pages: PAGES })],
      MESSAGES,
    )

    expect(pages.map((page) => page.fileName)).toStrictEqual([
      'event/plain',
      'event/sample/index.html',
      'event/sample/game',
      'event/sample/quiz',
    ])
  })

  it('아래 화면 경로가 형식에 맞지 않거나 겹치면, 번역 키가 없으면 던진다', () => {
    const page = PAGES[0]

    expect(() =>
      buildEventOgPages(
        INDEX_HTML,
        [event({ pages: [{ ...page, path: 'index.html' }] })],
        MESSAGES,
      ),
    ).toThrow('index.html')
    expect(() =>
      buildEventOgPages(
        INDEX_HTML,
        [event({ pages: [page, { ...PAGES[1], path: page.path }] })],
        MESSAGES,
      ),
    ).toThrow(page.path)
    expect(() =>
      buildEventOgPages(
        INDEX_HTML,
        [event({ pages: [{ ...page, titleKey: 'event.none.title' }] })],
        MESSAGES,
      ),
    ).toThrow('event.none.title')
  })

  it('slug가 형식에 맞지 않거나 이미지가 상대 주소면 던진다', () => {
    expect(() =>
      buildEventOgPages(INDEX_HTML, [event({ slug: '../index' })], MESSAGES),
    ).toThrow('../index')
    expect(() =>
      buildEventOgPages(
        INDEX_HTML,
        [event({ ogImage: 'images/a.jpg' })],
        MESSAGES,
      ),
    ).toThrow('images/a.jpg')
  })
})
