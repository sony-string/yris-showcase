/**
 * 경로: scripts/event-og/vite-plugin.ts
 *
 * 이벤트마다 공유 미리보기 HTML을 굽는 Vite 플러그인 — `vite build`가 `dist/event/<slug>`(확장자 없음)를
 * 함께 낸다. 배포 워크플로가 이 파일을 S3 키 `event/<slug>`에 `text/html`로 올리면, 그 주소는 공통
 * `index.html` 대신 이 사본을 받는다(CloudFront 폴백은 없는 키에서만 돈다).
 *
 * 아래 화면 미리보기(`pages`)가 있는 이벤트는 폴더로 낸다 — `dist`에는 `event/<slug>` 파일과 같은 이름의 폴더를
 * 함께 둘 수 없어서다. 첫 화면은 `dist/event/<slug>/index.html`(배포가 키 `event/<slug>`로 올린다), 아래 화면은
 * `dist/event/<slug>/<path>`(키 `event/<slug>/<path>`)다. 시청 유형(`scripts/event-watch-type-og.ts`)과 같은 배치다.
 *
 * 그림은 사이트 기본 그림(`/og-image.jpg`)을 함께 쓰고 제목·설명만 이벤트(아래 화면) 것으로 바꾼다.
 *
 * 한계: 결과별·언어별 미리보기는 없고(문구는 한국어 번들로 푼다), 끝에 `/`가 붙은 주소는 없는 키라 공통
 * 미리보기로 떨어진다.
 */
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import type { Plugin } from 'vite'
import { renderEventHtml } from './render-event-html'

/** 이벤트 목록(`src/routes/-event/events.ts`)에서 이 플러그인이 읽는 칸. */
export interface EventOgSource {
  slug: string
  titleKey: string
  descriptionKey: string
  /** 절대 주소이거나 `public` 기준 경로 — 이벤트는 사이트 기본 그림(`SITE_OG_IMAGE`)을 쓴다. */
  ogImage: string
  /** 미리보기를 따로 굽는 아래 화면(`/event/<slug>/<path>`) — 그림은 이벤트 것을 같이 쓴다. */
  pages?: readonly { path: string; titleKey: string; descriptionKey: string }[]
}

export interface EventOgPage {
  /** `dist` 기준 경로 — S3 키와 같다. */
  fileName: string
  source: string
}

/** 미리보기 이미지의 절대 주소를 만들 사이트 주소 — `index.html`의 `og:image`와 같은 오리진이다. */
export const SITE_ORIGIN = 'https://yris.live'

/** 사이트 기본 미리보기 그림(`public/og-image.jpg`, 1200×630) — `index.html`의 `og:image`와 같은 파일이다. */
export const SITE_OG_IMAGE = '/og-image.jpg'

/** 제목 꼬리 — 공유 카드는 짧은 이름을 쓴다(문서 제목 훅의 「Yris(이리스)」와 다르다). */
const TITLE_SUFFIX = ' | Yris'

/** slug는 파일 이름이자 S3 키가 된다 — 경로를 벗어나는 문자를 받지 않는다. */
const SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/

const OUTPUT_DIR = 'event'

function translate(messages: Record<string, unknown>, key: string): string {
  const value = messages[key]
  if (typeof value !== 'string' || value === '') {
    throw new Error(`[event-og] 한국어 번들에 번역 키가 없다: ${key}`)
  }
  return value
}

function absoluteImageUrl(slug: string, ogImage: string): string {
  if (ogImage.startsWith('https://')) return ogImage
  if (ogImage.startsWith('/')) return `${SITE_ORIGIN}${ogImage}`
  throw new Error(
    `[event-og] ${slug}의 ogImage는 https 주소이거나 /로 시작해야 한다: ${ogImage}`,
  )
}

function isSiteOgImage(ogImage: string): boolean {
  return (
    ogImage === SITE_OG_IMAGE || ogImage === `${SITE_ORIGIN}${SITE_OG_IMAGE}`
  )
}

/** 이벤트마다 미리보기 HTML — 제목·설명은 한국어 번들(`messages`)로 푼다. 아래 화면이 있으면 그 화면마다 한 벌 더. */
export function buildEventOgPages(
  indexHtml: string,
  events: readonly EventOgSource[],
  messages: Record<string, unknown>,
): EventOgPage[] {
  return events.flatMap((event) => {
    if (!SLUG.test(event.slug)) {
      throw new Error(`[event-og] slug 형식이 아니다: ${event.slug}`)
    }
    const image = absoluteImageUrl(event.slug, event.ogImage)
    // 사이트 기본 그림이면 대체 글도 `index.html`의 것(그림 설명) 그대로 둔다. 이벤트만의 그림이면
    // 제목 문구를 담은 글자 그림이라 보고 이벤트 제목을 대체 글로 쓴다.
    const eventTitle = translate(messages, event.titleKey)
    const imageAlt = isSiteOgImage(event.ogImage) ? undefined : eventTitle
    const render = (titleKey: string, descriptionKey: string) =>
      renderEventHtml(indexHtml, {
        title: `${translate(messages, titleKey)}${TITLE_SUFFIX}`,
        description: translate(messages, descriptionKey),
        image,
        imageAlt,
      })
    const cover = render(event.titleKey, event.descriptionKey)
    const pages = event.pages ?? []
    if (pages.length === 0) {
      return [{ fileName: `${OUTPUT_DIR}/${event.slug}`, source: cover }]
    }
    const paths = pages.map((page) => page.path)
    const invalid = paths.find(
      (path, index) => !SLUG.test(path) || paths.indexOf(path) !== index,
    )
    if (invalid !== undefined) {
      throw new Error(
        `[event-og] ${event.slug}의 아래 화면 경로가 형식에 맞지 않거나 겹친다: ${invalid}`,
      )
    }
    return [
      { fileName: `${OUTPUT_DIR}/${event.slug}/index.html`, source: cover },
      ...pages.map((page) => ({
        fileName: `${OUTPUT_DIR}/${event.slug}/${page.path}`,
        source: render(page.titleKey, page.descriptionKey),
      })),
    ]
  })
}

interface EventOgPluginOptions {
  events: readonly EventOgSource[]
  /** 루트 기준 한국어 번들 — 공유 미리보기는 한국어 한 벌이다. */
  localeFile?: string
}

export function eventOgPlugin({
  events,
  localeFile = 'src/locales/ko.json',
}: EventOgPluginOptions): Plugin {
  let root = process.cwd()

  return {
    name: 'yris:event-og',
    // 빌드와 `vite preview`에서만 — dev·Vitest는 공통 index.html로 충분하다.
    apply: (_, env) => env.command === 'build' || env.isPreview === true,
    configResolved(config) {
      root = config.root
    },
    generateBundle: {
      // 다른 플러그인이 index.html을 다 고친 뒤의 최종본을 복사한다.
      order: 'post',
      handler(_, bundle) {
        if (events.length === 0) return
        const index = bundle['index.html']
        if (index === undefined || index.type !== 'asset') {
          this.error('[event-og] 번들에 index.html이 없다.')
        }
        const indexHtml =
          typeof index.source === 'string'
            ? index.source
            : new TextDecoder().decode(index.source)
        const messages: unknown = JSON.parse(
          readFileSync(resolve(root, localeFile), 'utf8'),
        )
        if (typeof messages !== 'object' || messages === null) {
          this.error(`[event-og] ${localeFile}가 JSON 객체가 아니다.`)
        }
        for (const page of buildEventOgPages(
          indexHtml,
          events,
          messages as Record<string, unknown>,
        )) {
          this.emitFile({
            type: 'asset',
            fileName: page.fileName,
            source: page.source,
          })
        }
      },
    },
    configurePreviewServer(server) {
      // 확장자가 없어 정적 서버가 형식을 모른다 — 배포(S3 `text/html`)와 같게 HTML로 내준다. 폴더로 낸 이벤트의
      // 첫 화면은 배포에서 `index.html` 사본이 키 `event/<slug>`에 서므로 preview도 그 파일을 내준다.
      // preview의 정적 서버는 끝 `/`를 떼고 같은 파일을 내주므로 그 주소도 함께 맞춘다(배포에서는 없는 키라
      // 공통 index.html로 떨어진다).
      const outDir = resolve(server.config.root, server.config.build.outDir)
      const known = new Set(
        events.flatMap((event) => [
          event.slug,
          ...(event.pages ?? []).map((page) => `${event.slug}/${page.path}`),
        ]),
      )
      server.middlewares.use((req, res, next) => {
        const [path, query] = (req.url ?? '').split('?')
        const name = path.match(/^\/event\/([^/]+(?:\/[^/]+)?)\/?$/)?.[1]
        if (name === undefined || !known.has(name)) {
          next()
          return
        }
        if (existsSync(resolve(outDir, OUTPUT_DIR, name, 'index.html'))) {
          req.url = `/${OUTPUT_DIR}/${name}/index.html${query === undefined ? '' : `?${query}`}`
        } else if (existsSync(resolve(outDir, OUTPUT_DIR, name))) {
          res.setHeader('Content-Type', 'text/html; charset=utf-8')
        }
        next()
      })
    },
  }
}
