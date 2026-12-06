import { describe, expect, it } from 'vitest'
import {
  buildWatchTypeOgPages,
  buildWatchTypeStartPage,
} from './event-watch-type-og'

/** 시청 유형 미리보기 HTML — 시작 주소 한 장과 결과마다 한 장. */

const INDEX_HTML = `<!doctype html>
<html lang="ko">
  <head>
    <title>사이트</title>
    <meta name="description" content="사이트 설명" />
    <meta property="og:title" content="사이트" />
    <meta property="og:description" content="사이트 설명" />
    <meta property="og:image" content="https://yris.live/og-image.jpg" />
  </head>
  <body><div id="root"></div></body>
</html>
`

const MESSAGES = {
  'meta.eventWatchType.shareTitle':
    '나는 어떤 애니 시청자일까? 애니 시청 유형 테스트',
  'meta.eventWatchType.description': '12문항이면 내 유형이 나와요',
}

describe('buildWatchTypeStartPage', () => {
  it('시작 주소 미리보기는 event/watch-type/index.html로 나오고 번들의 제목·설명과 시작 그림을 싣는다', () => {
    const page = buildWatchTypeStartPage(INDEX_HTML, MESSAGES)

    expect(page.fileName).toBe('event/watch-type/index.html')
    expect(page.source).toContain(
      '<title>나는 어떤 애니 시청자일까? 애니 시청 유형 테스트 | Yris</title>',
    )
    expect(page.source).toContain(
      '<meta property="og:description" content="12문항이면 내 유형이 나와요" />',
    )
    expect(page.source).toContain(
      '<meta property="og:image" content="https://yris.live/event/watch-type/og/start.png" />',
    )
  })

  it('번들에 제목 키가 없으면 빌드를 멈춘다', () => {
    expect(() =>
      buildWatchTypeStartPage(INDEX_HTML, {
        'meta.eventWatchType.description': '설명',
      }),
    ).toThrow('meta.eventWatchType.shareTitle')
  })
})

describe('buildWatchTypeOgPages', () => {
  it('결과 미리보기는 유형 그림이 있으면 그것을, 없으면 사이트 기본 그림을 쓴다', () => {
    const [withImage, withoutImage] = buildWatchTypeOgPages(
      INDEX_HTML,
      [
        { slug: 'scene-sharer', name: '명장면 전파자' },
        { slug: 'cave-diver', name: '동굴 정주행러' },
      ],
      (slug) => slug === 'scene-sharer',
    )

    expect(withImage.fileName).toBe('event/watch-type/scene-sharer')
    expect(withImage.source).toContain(
      'content="https://yris.live/event/watch-type/og/scene-sharer.png"',
    )
    expect(withoutImage.source).toContain(
      'content="https://yris.live/og-image.jpg"',
    )
  })
})
