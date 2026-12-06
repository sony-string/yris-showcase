import { describe, expect, it } from 'vitest'
import { createMemoryHistory, createRouter } from '@tanstack/react-router'
import { routeTree } from '@/routeTree.gen'
import { createTestQueryClient } from '@/test/test-utils'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'
import {
  EVENTS,
  eventPath,
  findEvent,
  getEvent,
  isEventPagePath,
  type EventMeta,
} from './events'

/**
 * 이벤트 목록 — 등록한 값이 화면·공유 미리보기에서 깨지지 않는지 보고, 꺼내는 함수를 본다.
 *
 * 앞 묶음은 실제 목록(`EVENTS`)을 검사한다 — 이벤트를 하나 더할 때 빠뜨리기 쉬운 것을 여기서 잡는다.
 */

const SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/

function event(overrides: Partial<EventMeta> = {}): EventMeta {
  return {
    slug: 'sample',
    titleKey: 'event.sample.title',
    descriptionKey: 'event.sample.description',
    ogImage: '/images/event-sample-og.png',
    ...overrides,
  }
}

describe('EVENTS', () => {
  it('slug는 영문 소문자·숫자·하이픈이고 서로 겹치지 않는다', () => {
    const slugs = EVENTS.map((entry) => entry.slug)

    expect(slugs.filter((slug) => !SLUG.test(slug))).toStrictEqual([])
    expect(new Set(slugs).size).toBe(slugs.length)
  })

  it('제목·설명 번역 키가 두 언어 번들에 모두 있다', () => {
    const missing = EVENTS.flatMap((entry) => [
      entry.titleKey,
      entry.descriptionKey,
      ...(entry.pages ?? []).flatMap((page) => [
        page.titleKey,
        page.descriptionKey,
      ]),
    ]).filter((key) => !(key in ko) || !(key in en))

    expect(missing).toStrictEqual([])
  })

  it('아래 화면 미리보기 문구는 빌드가 그대로 쓰는 완성 문구다 — 보간 자리가 없다', () => {
    const withPlaceholder = EVENTS.flatMap((entry) => [
      entry.titleKey,
      entry.descriptionKey,
      ...(entry.pages ?? []).flatMap((page) => [
        page.titleKey,
        page.descriptionKey,
      ]),
    ]).filter((key) =>
      /\{\{/.test(String((ko as Record<string, unknown>)[key])),
    )

    expect(withPlaceholder).toStrictEqual([])
  })

  it('아래 화면 경로는 영문 소문자·숫자·하이픈이고 이벤트 안에서 겹치지 않는다', () => {
    const invalid = EVENTS.flatMap((entry) => {
      const paths = (entry.pages ?? []).map((page) => page.path)
      return paths
        .filter(
          (path, index) => !SLUG.test(path) || paths.indexOf(path) !== index,
        )
        .map((path) => `${entry.slug}/${path}`)
    })

    expect(invalid).toStrictEqual([])
  })

  it('공유 미리보기 이미지는 https 주소이거나 /로 시작하는 경로다', () => {
    const invalid = EVENTS.filter(
      (entry) =>
        !entry.ogImage.startsWith('https://') && !entry.ogImage.startsWith('/'),
    ).map((entry) => entry.slug)

    expect(invalid).toStrictEqual([])
  })

  it('공유 미리보기 그림은 사이트 기본 그림(/og-image.jpg)이거나 public에 실제로 있는 이벤트 그림이다', () => {
    // 파일 목록은 `node:fs`가 아니라 Vite의 `import.meta.glob`으로 본다 — 앱 tsconfig에 node 타입이 없다.
    const files = new Set(
      Object.keys(import.meta.glob('/public/images/event/**/*.{jpg,png}')),
    )
    expect(
      EVENTS.filter(
        (entry) =>
          entry.ogImage !== '/og-image.jpg' &&
          !files.has(`/public${entry.ogImage}`),
      ).map((entry) => entry.slug),
    ).toStrictEqual([])
  })

  it('등록한 이벤트는 모두 머리줄·바닥줄 없는 이벤트 화면 경로다', () => {
    expect(
      EVENTS.filter((entry) => !isEventPagePath(eventPath(entry.slug))).map(
        (entry) => entry.slug,
      ),
    ).toStrictEqual([])
  })

  it('등록한 이벤트마다 /event/slug 페이지가 있다', () => {
    const router = createRouter({
      routeTree,
      context: { queryClient: createTestQueryClient() },
      history: createMemoryHistory(),
    })
    // router-core 1.171.39부터 getMatchedRoutes는 [matchedRoutes, rawParams, foundRoute] 튜플을 돌려준다.
    const withoutPage = EVENTS.filter(
      (entry) =>
        router.getMatchedRoutes(eventPath(entry.slug))[2] === undefined,
    ).map((entry) => entry.slug)

    expect(withoutPage).toStrictEqual([])
  })

  it('미리보기를 굽는 아래 화면마다 /event/slug/path 페이지가 있다', () => {
    const router = createRouter({
      routeTree,
      context: { queryClient: createTestQueryClient() },
      history: createMemoryHistory(),
    })
    const withoutPage = EVENTS.flatMap((entry) =>
      (entry.pages ?? []).map(
        (page) => `${eventPath(entry.slug)}/${page.path}`,
      ),
    ).filter((path) => router.getMatchedRoutes(path)[2]?.fullPath !== path)

    expect(withoutPage).toStrictEqual([])
  })
})

describe('findEvent', () => {
  it('slug가 같은 이벤트를 돌려주고 없으면 undefined다', () => {
    const events = [event({ slug: 'a' }), event({ slug: 'b' })]

    expect(findEvent('b', events)).toBe(events[1])
    expect(findEvent('c', events)).toBeUndefined()
  })
})

describe('getEvent', () => {
  it('등록하지 않은 slug면 던진다', () => {
    expect(() => getEvent('none', [event()])).toThrow('none')
  })
})

describe('isEventPagePath', () => {
  it('학생회·쿠루미와 그 아래 경로만 이벤트 화면이다', () => {
    expect(isEventPagePath('/event/student-council')).toBe(true)
    expect(isEventPagePath('/event/kurumi')).toBe(true)
    expect(isEventPagePath('/event/kurumi/')).toBe(true)
    expect(isEventPagePath('/event/kurumi/trade')).toBe(true)
  })

  it('/event/ 아래라도 티어표·없는 이름은 이벤트 화면이 아니다', () => {
    expect(isEventPagePath('/event/tierlists')).toBe(false)
    expect(isEventPagePath('/event/tierlists/')).toBe(false)
    expect(isEventPagePath('/event/tierlists/$boardId')).toBe(false)
    expect(isEventPagePath('/event/student-councils')).toBe(false)
    expect(isEventPagePath('/event')).toBe(false)
    expect(isEventPagePath('/event/')).toBe(false)
  })
})
