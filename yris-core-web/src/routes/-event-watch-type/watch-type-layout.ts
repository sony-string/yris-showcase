import type { KakaoFeed } from '@/lib/kakao-share'
import { shareUrl } from '@/lib/share-link'
import type { WatchType } from './watch-type-data'

/**
 * 이벤트 「내 애니 시청 유형」 화면 틀 — 흰 바탕, 가운데 정렬, 강조색 하나(남보라).
 *
 * 사이트 셸(머리줄·바닥줄) 없이 선다(`EVENT_PAGE_PATHS`에 올려 `__root.tsx`가 셸을 걷는다). 휴대폰 한 단(최대 26rem)을
 * 가운데 세우고, 글은 가운데 맞춤, 버튼은 둥근 알약에 먹색 오프셋 그림자(누르면 내려앉는다). 색·그림자·글꼴
 * 토큰은 `styles.css`의 `--color-ev-*`·`--shadow-ev-*`·`--font-ev-body`다.
 *
 * Tailwind가 찾을 수 있게 클래스를 통째로 적는다(조립 금지).
 */

/** 이벤트 식별자 — 방문 분석에 싣는 값. 이벤트 저장 키·주소와 짝이다. */
export const WATCH_TYPE_EVENT_ID = 'watch_type'

export const WATCH_TYPE_PATH = '/event/watch-type'

/** 흰 카드 — 가는 선 테두리와 옅은 그림자. */
export const EV_CARD =
  'bg-ev-bg border-ev-line shadow-ev-card rounded-2xl border px-5 py-6'

/** 큰 알약 버튼 — 강조색(주 동작)·흰색(보조). 먹색 오프셋 그림자, 누르면 그림자 속으로 들어간다. */
const EV_BUTTON_BASE =
  'border-ev-ink shadow-ev-button inline-flex h-14 w-full items-center justify-center rounded-full border-2 px-8 text-lg font-black transition-[transform,box-shadow] duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-ev-accent active:translate-y-1 active:shadow-ev-button-pressed motion-reduce:transition-none'

export const EV_BUTTON_PRIMARY = `${EV_BUTTON_BASE} bg-ev-accent text-ev-on-accent`
export const EV_BUTTON_SECONDARY = `${EV_BUTTON_BASE} bg-ev-bg text-ev-ink`

/** 띠 오른쪽 행동 — 연한 강조색 알약. */
export const EV_HEADER_ACTION =
  'bg-ev-accent-soft text-ev-accent focus-visible:outline-ev-accent shrink-0 rounded-full px-3 py-1.5 text-xs font-black focus-visible:outline-2 focus-visible:outline-offset-2'

/** 작은 눈썹 제목 — 강조색 형광펜 밑줄. */
export const EV_EYEBROW =
  'text-ev-ink inline-block bg-[linear-gradient(transparent_55%,var(--color-ev-accent-soft)_55%)] px-1 text-sm font-black'

/** 절 제목(결과 화면 안의 작은 제목). */
export const EV_SECTION_TITLE = 'text-ev-accent text-base font-black'

/**
 * 공유 카드 설명 — 미리보기 카드(`scripts/event-watch-type-og.ts`)와 카카오톡 메시지가 같이 쓴다. 호칭·한 줄 소개는
 * 카드 그림에 이미 크게 들어 있어서, 아래 글은 받는 사람에게 해 보라고 권하는 데 쓴다.
 */
export const SHARE_INVITE = '너는 어떤 유형이야? 12문항으로 알아보기'

/** 미리보기 그림의 오리진 — 빌드가 결과별 미리보기 머리에 넣는 og:image(`scripts/event-watch-type-og.ts`)와 같다. */
const SITE_ORIGIN = 'https://yris.live'

export function resultPathOf(type: WatchType): string {
  return `${WATCH_TYPE_PATH}/${type.slug}`
}

/**
 * 공유 주소 — 결과 경로를 공유 링크(`shareUrl`, 짧은 주소 `yris.moe`)로 바꾼 것이다. `yris.moe`는 경로·쿼리를
 * 그대로 둔 채 `yris.live`로 넘기고, 빌드가 결과마다 미리보기 머리(제목·설명·그림)를 바꾼 `index.html` 사본을
 * `dist/event/watch-type/<유형>`로 내어(`scripts/event-watch-type-og.ts`) 메신저 미리보기 로봇이 결과별 카드를
 * 받는다. 답(`a`)은 싣지 않는다 — 받는 사람은 유형만 본다.
 *
 * 꼬리표는 `utm_source` 하나다 — 사람이 복사해 채팅방에 붙이는 주소라 짧아야 한다. 어느 이벤트인지는 경로가 말해
 * 주므로 `utm_campaign`은 달지 않고, `utm_medium`도 뺀다(GA 채널 분류에서는 「분류 안 됨」으로 잡힌다).
 */
export function shareUrlOf(
  type: WatchType,
  source: 'share' | 'kakao' = 'share',
): string {
  return shareUrl(`${resultPathOf(type)}?utm_source=${source}`)
}

/**
 * 카카오톡 공유 메시지 — 결과별 미리보기 그림(1200×630), 「내 애니 시청 유형은 “호칭”」, 참여 권유 한 줄, 버튼 둘
 * (결과 보기 · 나도 해 보기). 「나도 해 보기」는 보낸 사람과의 궁합으로 이어지게 `with`를 단다. 유입은
 * `utm_source=kakao`로 가른다.
 */
export function kakaoFeedOf(type: WatchType): KakaoFeed {
  const result = shareUrlOf(type, 'kakao')
  const tryMine = shareUrl(
    `${WATCH_TYPE_PATH}?${new URLSearchParams({
      with: type.slug,
      utm_source: 'kakao',
    }).toString()}`,
  )
  return {
    objectType: 'feed',
    content: {
      title: `내 애니 시청 유형은 “${type.name}”`,
      description: SHARE_INVITE,
      imageUrl: `${SITE_ORIGIN}${WATCH_TYPE_PATH}/og/${type.slug}.png`,
      imageWidth: 1200,
      imageHeight: 630,
      link: { webUrl: result, mobileWebUrl: result },
    },
    buttons: [
      { title: '결과 보기', link: { webUrl: result, mobileWebUrl: result } },
      {
        title: '나도 해 보기',
        link: { webUrl: tryMine, mobileWebUrl: tryMine },
      },
    ],
  }
}
