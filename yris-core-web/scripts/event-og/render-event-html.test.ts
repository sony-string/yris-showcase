import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { renderEventHtml } from './render-event-html'
import type { EventHeadMeta } from './render-event-html'

/**
 * 이벤트 공유 미리보기 HTML — 실제 `index.html`에 빌드가 넣는 에셋 태그를 얹은 것을 원본으로 쓴다.
 * `index.html`의 미리보기 태그가 바뀌면 여기서 먼저 깨진다.
 */

const SCRIPT_TAG =
  '<script type="module" crossorigin src="/assets/index-Bx1a2b3c.js"></script>'
const STYLE_TAG =
  '<link rel="stylesheet" crossorigin href="/assets/index-Cy4d5e6f.css">'

// jsdom 환경의 전역 URL은 Node의 file URL로 읽히지 않아 경로 문자열로 푼다.
const INDEX_HTML = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../index.html'),
  'utf8',
)
  .replace('<script type="module" src="/src/main.tsx"></script>', '')
  .replace('</head>', `  ${SCRIPT_TAG}\n    ${STYLE_TAG}\n  </head>`)

const META: EventHeadMeta = {
  title: '학생회에도 구멍은 있다! 나와 닮은 학생회 멤버는? | Yris',
  description:
    '8문항에 답하면 학생회 멤버 6명 중 나와 닮은 캐릭터를 알려 드려요. 스포일러 없는 애니 가이드 Yris',
  image: 'https://yris.live/images/og-sample.jpg',
  imageAlt: '학생회에도 구멍은 있다! 나와 닮은 학생회 멤버는?',
}

function parse(html: string): Document {
  return new DOMParser().parseFromString(html, 'text/html')
}

function metaContent(document: Document, key: string): string | null {
  return (
    document
      .querySelector(`meta[property="${key}"], meta[name="${key}"]`)
      ?.getAttribute('content') ?? null
  )
}

/** 바꾸는 자리(`content` 값·제목 글)를 비운 모양 — 둘이 같으면 그 밖은 한 글자도 다르지 않다. */
function withoutValues(html: string): string {
  return html
    .replace(/(\scontent\s*=\s*)"[^"]*"/g, '$1""')
    .replace(/<title>[^<]*<\/title>/, '<title></title>')
}

describe('renderEventHtml', () => {
  it('제목·설명·이미지 태그를 모두 이벤트 값으로 바꾼다', () => {
    const document = parse(renderEventHtml(INDEX_HTML, META))

    expect(document.title).toBe(META.title)
    expect(metaContent(document, 'description')).toBe(META.description)
    expect(metaContent(document, 'og:title')).toBe(META.title)
    expect(metaContent(document, 'og:description')).toBe(META.description)
    expect(metaContent(document, 'og:image')).toBe(META.image)
    expect(metaContent(document, 'og:image:alt')).toBe(META.imageAlt)
    expect(metaContent(document, 'og:image:width')).toBe('1200')
    expect(metaContent(document, 'og:image:height')).toBe('630')
  })

  it('대체 글을 주지 않으면 index.html의 대체 글(사이트 기본 그림 설명)을 그대로 둔다', () => {
    const original = parse(INDEX_HTML)
    const document = parse(
      renderEventHtml(INDEX_HTML, {
        ...META,
        image: 'https://yris.live/og-image.jpg',
        imageAlt: undefined,
      }),
    )

    expect(metaContent(document, 'og:title')).toBe(META.title)
    expect(metaContent(document, 'og:image')).toBe(
      'https://yris.live/og-image.jpg',
    )
    expect(metaContent(document, 'og:image:alt')).toBe(
      metaContent(original, 'og:image:alt'),
    )
  })

  it('og:url은 새로 달지 않고 og:type·og:site_name·og:locale 등 다른 메타는 그대로 둔다', () => {
    const document = parse(renderEventHtml(INDEX_HTML, META))
    const original = parse(INDEX_HTML)

    expect(document.querySelector('meta[property="og:url"]')).toBeNull()
    for (const key of [
      'og:type',
      'og:site_name',
      'og:locale',
      'twitter:card',
      'viewport',
      'naver-site-verification',
    ]) {
      expect(metaContent(document, key)).toBe(metaContent(original, key))
    }
  })

  it('바꾼 값 밖은 스크립트·스타일까지 한 글자도 바뀌지 않는다', () => {
    const html = renderEventHtml(INDEX_HTML, META)

    expect(withoutValues(html)).toBe(withoutValues(INDEX_HTML))
    expect(html).toContain(SCRIPT_TAG)
    expect(html).toContain(STYLE_TAG)
    expect(html).toContain('.js [data-yris-ssr]')
  })

  it('값의 HTML 특수 문자는 이스케이프해 태그를 깨지 않는다', () => {
    const tricky = `<script>alert("x")</script> & 'quote' $& $1`
    const html = renderEventHtml(INDEX_HTML, {
      title: tricky,
      description: tricky,
      image: 'https://yris.live/a.jpg?x=1&y="2"',
      imageAlt: tricky,
    })
    const document = parse(html)

    expect(html).not.toContain('<script>alert')
    expect(html).toContain(
      '&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; &#39;quote&#39; $&amp; $1',
    )
    expect(document.title).toBe(tricky)
    expect(metaContent(document, 'og:title')).toBe(tricky)
    expect(metaContent(document, 'og:image')).toBe(
      'https://yris.live/a.jpg?x=1&y="2"',
    )
  })

  it('twitter 태그가 있으면 같이 바꾼다', () => {
    const withTwitter = INDEX_HTML.replace(
      '</head>',
      [
        '<meta name="twitter:title" content="옛 제목" />',
        '<meta name="twitter:description" content="옛 설명" />',
        '<meta name="twitter:image" content="https://yris.live/og-image.jpg" />',
        '</head>',
      ].join('\n'),
    )
    const document = parse(renderEventHtml(withTwitter, META))

    expect(metaContent(document, 'twitter:title')).toBe(META.title)
    expect(metaContent(document, 'twitter:description')).toBe(META.description)
    expect(metaContent(document, 'twitter:image')).toBe(META.image)
    expect(metaContent(document, 'twitter:card')).toBe('summary_large_image')
  })

  it('본문의 태그는 건드리지 않는다', () => {
    const withBody = INDEX_HTML.replace(
      '<div id="root"></div>',
      '<div id="root"><meta property="og:title" content="본문" /></div>',
    )

    expect(renderEventHtml(withBody, META)).toContain(
      '<meta property="og:title" content="본문" />',
    )
  })

  it('원본에 미리보기 태그가 빠졌으면 던진다', () => {
    const withoutAlt = INDEX_HTML.replace(
      /<meta\s+property="og:image:alt"/,
      '<meta property="x"',
    )

    expect(() => renderEventHtml(withoutAlt, META)).toThrow('og:image:alt')
    expect(() =>
      renderEventHtml(INDEX_HTML.replace(/<title>[^<]*<\/title>/, ''), META),
    ).toThrow('<title>')
  })
})
