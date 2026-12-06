/**
 * 이벤트 목록 — 이벤트 페이지(`/event/<slug>`)가 제 값을 꺼내 쓴다(제목·설명·공유 미리보기).
 *
 * 이벤트를 모아 보이는 화면(`/event`, #179)은 이 목록을 읽지 않는다 — 어드민 「편성 › 이벤트 목록」이 고른 사진
 * 배너를 서버(`GET /v1/event-list`)에서 받아 카드로 그린다. 그 화면은 머리줄·바닥줄이 있는 평범한 화면이라 아래
 * `EVENT_PAGE_PATHS`에도 넣지 않는다.
 *
 * 화면 밖(빌드 스크립트가 이벤트마다 공유 미리보기 머리를 구울 때)에서도 이 파일을 그대로 읽을 수 있게
 * 다른 모듈을 import 하지 않는다. 제목·설명은 문구가 아니라 번역 키로 둔다.
 */
export interface EventMeta {
  /** 주소의 마지막 조각 — 영문 소문자·숫자·`-`만. */
  slug: string
  /** 이벤트 제목의 번역 키 — 페이지 제목·공유 제목이 같이 쓴다. */
  titleKey: string
  /** 이벤트 설명의 번역 키 — 검색 설명·공유 문구 기본값이 같이 쓴다. */
  descriptionKey: string
  /**
   * 공유 미리보기 이미지 — 절대 주소이거나 `public` 기준 경로(1200×630). 따로 만든 그림이 없으면 사이트 기본
   * 그림(`/og-image.jpg`)을 쓰고 제목·설명만 이벤트 것으로 바뀐다.
   */
  ogImage: string
  /** 이벤트가 걸린 작품. */
  animeId?: number
  /**
   * 공유 미리보기를 따로 굽는 아래 화면(`/event/<slug>/<path>`) — 공유 주소가 그 화면을 가리킬 때 미리보기 제목·설명이
   * 그 화면 것으로 뜬다. 그림은 이벤트 것(`ogImage`)을 같이 쓴다.
   */
  pages?: readonly EventPageMeta[]
}

export interface EventPageMeta {
  /** 이벤트 주소 뒤 한 조각 — 영문 소문자·숫자·`-`만. */
  path: string
  /** 미리보기 제목의 번역 키 — 문구를 그대로 쓴다(빌드가 `{{…}}` 자리를 채우지 않는다). */
  titleKey: string
  /** 미리보기 설명의 번역 키. */
  descriptionKey: string
}

/** 등록한 이벤트. */
export const EVENTS: readonly EventMeta[] = [
  {
    // 「학생회에도 구멍은 있다!」 내 취향 히로인 찾기 — 기간 없이 계속 연다.
    slug: 'student-council',
    titleKey: 'meta.eventStudentCouncil.title',
    descriptionKey: 'meta.eventStudentCouncil.description',
    ogImage: '/og-image.jpg',
    animeId: 25,
  },
  {
    // 「FX 전사 쿠루미」 FX 시뮬레이터·투자 성향 테스트·훈수 댓글(`/event/kurumi`와 그 아래 화면).
    slug: 'kurumi',
    titleKey: 'meta.eventKurumi.title',
    descriptionKey: 'meta.eventKurumi.description',
    ogImage: '/og-image.jpg',
    animeId: 24,
    // 두 게임은 결과 공유 주소(`?r=`·`?t=`)가 게임 화면을 가리킨다 — 미리보기도 게임 제목으로.
    pages: [
      {
        path: 'trade',
        titleKey: 'meta.eventKurumi.tradeTitle',
        descriptionKey: 'meta.eventKurumi.tradeDescription',
      },
      {
        path: 'quiz',
        titleKey: 'meta.eventKurumi.quizTitle',
        descriptionKey: 'meta.eventKurumi.quizDescription',
      },
    ],
  },
  {
    // 「원펀맨」 히어로 협회 등급 판정 — 체력 시험 넷과 필기로 받는 히어로 등급(`/event/hero-rank`).
    slug: 'hero-rank',
    titleKey: 'meta.eventHeroRank.title',
    descriptionKey: 'meta.eventHeroRank.description',
    ogImage: '/images/event/hero-rank/og/start.jpg',
    animeId: 12,
  },
]

export function findEvent(
  slug: string,
  events: readonly EventMeta[] = EVENTS,
): EventMeta | undefined {
  return events.find((event) => event.slug === slug)
}

/** 이벤트 페이지가 제 이벤트를 꺼낼 때 쓴다 — 등록하지 않은 slug면 개발 중에 바로 터지게 던진다. */
export function getEvent(
  slug: string,
  events: readonly EventMeta[] = EVENTS,
): EventMeta {
  const event = findEvent(slug, events)
  if (event === undefined) {
    throw new Error(`등록하지 않은 이벤트예요: ${slug}`)
  }
  return event
}

/** 이벤트 페이지의 경로 — 대표 주소(canonical)가 쓴다. */
export function eventPath(slug: string): string {
  return `/event/${slug}`
}

/**
 * 사이트 머리줄·바닥줄 없이 창 전체를 쓰는 이벤트 화면의 경로(그 아래 주소 포함) — 셸(`__root.tsx`)이 머리줄·바닥줄을
 * 빼고, 페이지 조회(`page-view.ts`)가 `event`로 센다. 여기 없는 경로(이벤트 목록 `/event`, 티어표 `/event/tierlists`)는
 * 평소 셸과 평소 집계 그대로다.
 */
export const EVENT_PAGE_PATHS: readonly string[] = [
  '/event/student-council',
  '/event/kurumi',
  '/event/watch-type',
  '/event/hero-rank',
]

/** 라우트 경로(`fullPath`·`routeId`)가 이벤트 화면이거나 그 아래인가. */
export function isEventPagePath(path: string): boolean {
  return EVENT_PAGE_PATHS.some(
    (base) => path === base || path.startsWith(`${base}/`),
  )
}
