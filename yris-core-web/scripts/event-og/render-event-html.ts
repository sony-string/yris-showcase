/**
 * 경로: scripts/event-og/render-event-html.ts
 *
 * 이벤트 공유 미리보기 HTML — 빌드된 `dist/index.html`의 머리 값만 이벤트 것으로 바꾼 사본을 만든다.
 *
 * 미리보기 로봇은 스크립트를 돌리지 않고 첫 HTML만 읽는다. 사이트는 어느 주소에나 같은 `index.html`이
 * 나가므로, 이벤트 주소에는 이 사본을 따로 올려 그 주소만 이벤트 미리보기로 보이게 한다. 앱은 같은 해시
 * 에셋으로 그대로 뜬다 — 그래서 바꾸는 것은 아래 태그의 값뿐이고 나머지는 한 글자도 건드리지 않는다.
 *
 * `og:url`은 달지 않는다 — `index.html`이 일부러 두지 않은 이유(공유된 그 주소를 쓰게)가 여기도 같다.
 */

export interface EventHeadMeta {
  /** 문서 제목·`og:title` — 사이트 이름 꼬리까지 붙은 완성 문구. */
  title: string
  /** `description`·`og:description`. */
  description: string
  /** `og:image` — 미리보기 로봇이 따로 받아 가므로 절대 주소여야 한다. */
  image: string
  /** `og:image:alt` — 없으면 `index.html`의 값(사이트 기본 그림의 대체 글)을 그대로 둔다. */
  imageAlt?: string
}

/** 미리보기 이미지 규격 — 사이트 기본 그림(`/og-image.jpg`)과 같은 크기다. 다른 그림을 쓰면 이 크기로 만든다. */
export const OG_IMAGE_WIDTH = 1200
export const OG_IMAGE_HEIGHT = 630

/** 원본에 반드시 있어야 하는 메타 — 하나라도 없으면 `index.html`이 바뀐 것이라 빌드를 끊는다. */
const REQUIRED_META_KEYS = [
  'description',
  'og:title',
  'og:description',
  'og:image',
  'og:image:alt',
] as const

/** `<meta …>` 한 개 — 따옴표 안의 `>`는 태그 끝으로 보지 않는다. */
const META_TAG = /<meta\b(?:[^>"']|"[^"]*"|'[^']*')*>/gi
const META_KEY = /\s(?:property|name)\s*=\s*"([^"]*)"/i
const CONTENT_ATTRIBUTE = /(\scontent\s*=\s*)"[^"]*"/i
const TITLE_TAG = /<title>[^<]*<\/title>/gi

export function escapeHtml(value: string): string {
  return value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

/**
 * `indexHtml`의 `<head>` 안에서 제목·설명·이미지 태그의 값만 `meta`로 바꾼다.
 *
 * 있는 태그만 바꾸고 새 태그는 달지 않는다(`twitter:*`는 있으면 바꾼다). 이미지 크기는 미리보기
 * 이미지 규격으로 맞춘다.
 */
export function renderEventHtml(
  indexHtml: string,
  meta: EventHeadMeta,
): string {
  const headEnd = indexHtml.search(/<\/head>/i)
  if (headEnd === -1) {
    throw new Error('[event-og] index.html에 </head>가 없다.')
  }
  const head = indexHtml.slice(0, headEnd)
  const rest = indexHtml.slice(headEnd)

  const contentByKey: Record<string, string | undefined> = {
    description: meta.description,
    'og:title': meta.title,
    'og:description': meta.description,
    'og:image': meta.image,
    'og:image:alt': meta.imageAlt,
    'og:image:width': String(OG_IMAGE_WIDTH),
    'og:image:height': String(OG_IMAGE_HEIGHT),
    'twitter:title': meta.title,
    'twitter:description': meta.description,
    'twitter:image': meta.image,
    'twitter:image:alt': meta.imageAlt,
  }

  const replacedKeys = new Set<string>()
  let titleCount = 0
  const swapped = head
    .replace(TITLE_TAG, () => {
      titleCount += 1
      return `<title>${escapeHtml(meta.title)}</title>`
    })
    .replace(META_TAG, (tag) => {
      const key = META_KEY.exec(tag)?.[1]
      if (key === undefined || !Object.hasOwn(contentByKey, key)) return tag
      if (!CONTENT_ATTRIBUTE.test(tag)) {
        throw new Error(`[event-og] <meta ${key}>에 content가 없다.`)
      }
      replacedKeys.add(key)
      const value = contentByKey[key]
      // 값을 주지 않은 태그(대체 글)는 원본 그대로 둔다 — 있는지만 본다.
      if (value === undefined) return tag
      const content = escapeHtml(value)
      // 바꿀 값에 `$`가 있어도 치환 패턴으로 읽히지 않게 함수로 넣는다.
      return tag.replace(
        CONTENT_ATTRIBUTE,
        (_, prefix: string) => `${prefix}"${content}"`,
      )
    })

  if (titleCount !== 1) {
    throw new Error(
      `[event-og] index.html의 <title>이 ${titleCount}개다 — 1개여야 한다.`,
    )
  }
  const missing = REQUIRED_META_KEYS.filter((key) => !replacedKeys.has(key))
  if (missing.length > 0) {
    throw new Error(
      `[event-og] index.html에 공유 미리보기 메타가 없다: ${missing.join(', ')}`,
    )
  }
  return swapped + rest
}
