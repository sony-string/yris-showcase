/**
 * 경로: scripts/event-watch-type-og.ts
 *
 * 이벤트 「내 애니 시청 유형」 결과마다 공유 미리보기 HTML을 굽는 Vite 플러그인 — `vite build`가
 * `dist/event/watch-type/<유형>`(확장자 없음)을 함께 낸다. 배포가 그 파일을 S3 키 `event/watch-type/<유형>`에
 * `text/html`로 올리면, 결과 주소는 공통 `index.html` 대신 이 사본을 받는다(CloudFront 폴백은 없는 키에서만
 * 돈다). 사본은 머리의 제목·설명·그림 태그 값만 다르고 나머지는 같아서 앱은 그대로 뜬다.
 *
 * 메신저·SNS의 미리보기 로봇은 스크립트를 돌리지 않고 첫 HTML만 읽는다 — 결과 주소를 공유했을 때 「나는
 * “예습형 눈물러”」 카드가 뜨려면 이 사본이 있어야 한다. 유형 그림은 `public/event/watch-type/og/<유형>.png`
 * (1200×630)가 있으면 그것, 없으면 사이트 기본 그림이다.
 *
 * 시작 주소(`/event/watch-type`)의 미리보기도 여기서 굽는다. 결과 사본이 같은 이름의 폴더 안에 있어 `dist`에
 * `event/watch-type` 파일을 둘 수 없으므로 `dist/event/watch-type/index.html`로 내고, 배포가 그 파일을 S3 키
 * `event/watch-type`에 올린다(deploy.yml 3/3). 제목·설명은 한국어 번들의 `meta.eventWatchType.shareTitle`·
 * `meta.eventWatchType.description`, 그림은 `og/start.png`다.
 */
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import type { Plugin } from 'vite'

/** 유형 정본(`src/routes/-event-watch-type/watch-types.json`)에서 이 플러그인이 읽는 칸. */
export interface WatchTypeOgSource {
  slug: string
  name: string
}

/**
 * 카드 설명 — 호칭·한 줄 소개는 카드 그림에 이미 크게 들어 있어서, 아래 글은 받는 사람에게 해 보라고 권한다.
 * 카카오톡 메시지 설명(`watch-type-layout.ts`의 `SHARE_INVITE`)과 같은 문장이다.
 */
const SHARE_INVITE = '너는 어떤 유형이야? 12문항으로 알아보기'

/** 시작 주소 미리보기가 읽는 한국어 번들 키. */
const START_TITLE_KEY = 'meta.eventWatchType.shareTitle'
const START_DESCRIPTION_KEY = 'meta.eventWatchType.description'

export interface WatchTypeOgPage {
  /** `dist` 기준 경로 — S3 키와 같다. */
  fileName: string
  source: string
}

export const SITE_ORIGIN = 'https://yris.live'
const OUTPUT_DIR = 'event/watch-type'
const SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/

/** `<meta …>` 한 개 — 따옴표 안의 `>`는 태그 끝으로 보지 않는다. */
const META_TAG = /<meta\b(?:[^>"']|"[^"]*"|'[^']*')*>/gi
const META_KEY = /\s(?:property|name)\s*=\s*"([^"]*)"/i
const CONTENT_ATTRIBUTE = /(\scontent\s*=\s*)"[^"]*"/i
const TITLE_TAG = /<title>[^<]*<\/title>/i

export function escapeHtml(value: string): string {
  return value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

export interface WatchTypeHead {
  title: string
  description: string
  image: string
}

/** `indexHtml`의 `<head>` 안에서 제목·설명·그림 태그의 값만 바꾼다. 없는 태그는 새로 달지 않는다. */
export function renderWatchTypeHtml(
  indexHtml: string,
  head: WatchTypeHead,
): string {
  const headEnd = indexHtml.search(/<\/head>/i)
  if (headEnd === -1) throw new Error('[event-og] index.html에 </head>가 없다.')
  const contentByKey: Record<string, string> = {
    description: head.description,
    'og:title': head.title,
    'og:description': head.description,
    'og:image': head.image,
    'og:image:alt': head.title,
    'twitter:title': head.title,
    'twitter:description': head.description,
    'twitter:image': head.image,
  }
  let replacedTitle = false
  const swapped = indexHtml
    .slice(0, headEnd)
    .replace(TITLE_TAG, () => {
      replacedTitle = true
      return `<title>${escapeHtml(head.title)}</title>`
    })
    .replace(META_TAG, (tag) => {
      const key = META_KEY.exec(tag)?.[1]
      if (key === undefined || !Object.hasOwn(contentByKey, key)) return tag
      const content = escapeHtml(contentByKey[key])
      return tag.replace(
        CONTENT_ATTRIBUTE,
        (_, prefix: string) => `${prefix}"${content}"`,
      )
    })
  if (!replacedTitle) throw new Error('[event-og] index.html에 <title>이 없다.')
  return swapped + indexHtml.slice(headEnd)
}

export function buildWatchTypeOgPages(
  indexHtml: string,
  types: readonly WatchTypeOgSource[],
  hasImage: (slug: string) => boolean,
): WatchTypeOgPage[] {
  return types.map((type) => {
    if (!SLUG.test(type.slug)) {
      throw new Error(`[event-og] 유형 슬러그 형식이 아니다: ${type.slug}`)
    }
    const image = hasImage(type.slug)
      ? `${SITE_ORIGIN}/${OUTPUT_DIR}/og/${type.slug}.png`
      : `${SITE_ORIGIN}/og-image.jpg`
    return {
      fileName: `${OUTPUT_DIR}/${type.slug}`,
      source: renderWatchTypeHtml(indexHtml, {
        title: `나는 “${type.name}” — 내 애니 시청 유형 | Yris`,
        description: SHARE_INVITE,
        image,
      }),
    }
  })
}

function translate(messages: Record<string, unknown>, key: string): string {
  const value = messages[key]
  if (typeof value !== 'string' || value === '') {
    throw new Error(`[event-og] 한국어 번들에 번역 키가 없다: ${key}`)
  }
  return value
}

/** 시작 주소 미리보기 — 배포가 `event/watch-type/index.html`을 S3 키 `event/watch-type`으로 올린다. */
export function buildWatchTypeStartPage(
  indexHtml: string,
  messages: Record<string, unknown>,
): WatchTypeOgPage {
  return {
    fileName: `${OUTPUT_DIR}/index.html`,
    source: renderWatchTypeHtml(indexHtml, {
      title: `${translate(messages, START_TITLE_KEY)} | Yris`,
      description: translate(messages, START_DESCRIPTION_KEY),
      image: `${SITE_ORIGIN}/${OUTPUT_DIR}/og/start.png`,
    }),
  }
}

interface WatchTypeOgPluginOptions {
  /** 루트 기준 유형 정본 JSON. */
  typesFile?: string
  /** 루트 기준 한국어 번들 — 시작 주소 미리보기의 제목·설명. */
  localeFile?: string
}

export function watchTypeOgPlugin({
  typesFile = 'src/routes/-event-watch-type/watch-types.json',
  localeFile = 'src/locales/ko.json',
}: WatchTypeOgPluginOptions = {}): Plugin {
  let root = process.cwd()

  return {
    name: 'yris:event-watch-type-og',
    // 빌드·preview에서만 — dev·Vitest는 공통 index.html로 충분하다.
    apply: (_, env) => env.command === 'build' || env.isPreview === true,
    configResolved(config) {
      root = config.root
    },
    generateBundle: {
      order: 'post',
      handler(_, bundle) {
        const index = bundle['index.html']
        if (index === undefined || index.type !== 'asset') {
          this.error('[event-og] 번들에 index.html이 없다.')
        }
        const indexHtml =
          typeof index.source === 'string'
            ? index.source
            : new TextDecoder().decode(index.source)
        const types = JSON.parse(
          readFileSync(resolve(root, typesFile), 'utf8'),
        ) as WatchTypeOgSource[]
        const hasImage = (slug: string) =>
          existsSync(resolve(root, 'public', OUTPUT_DIR, 'og', `${slug}.png`))
        const messages = JSON.parse(
          readFileSync(resolve(root, localeFile), 'utf8'),
        ) as Record<string, unknown>
        for (const page of [
          buildWatchTypeStartPage(indexHtml, messages),
          ...buildWatchTypeOgPages(indexHtml, types, hasImage),
        ]) {
          this.emitFile({
            type: 'asset',
            fileName: page.fileName,
            source: page.source,
          })
        }
      },
    },
    configurePreviewServer(server) {
      // 확장자가 없어 정적 서버가 형식을 모른다 — 배포(S3 `text/html`)와 같게 HTML로 내준다.
      // 시작 주소는 배포에서 `index.html` 사본이 그 키에 서므로 preview도 그 파일을 내준다.
      const outDir = resolve(server.config.root, server.config.build.outDir)
      server.middlewares.use((req, res, next) => {
        const [path, query] = (req.url ?? '').split('?')
        if (path === `/${OUTPUT_DIR}`) {
          req.url = `/${OUTPUT_DIR}/index.html${query === undefined ? '' : `?${query}`}`
        }
        const slug = req.url
          ?.split('?')[0]
          .match(/^\/event\/watch-type\/([^/]+)\/?$/)?.[1]
        if (
          slug !== undefined &&
          SLUG.test(slug) &&
          existsSync(resolve(outDir, OUTPUT_DIR, slug))
        ) {
          res.setHeader('Content-Type', 'text/html; charset=utf-8')
        }
        next()
      })
    },
  }
}
