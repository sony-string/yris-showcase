import type { KakaoFeed } from '@/lib/kakao-share'
import type { Grade } from './hero-rank-data'

/** 공유 그림의 절대 주소를 만들 사이트 주소 — 카카오톡이 그림을 따로 받아 가므로 절대 주소여야 한다. */
const SITE_ORIGIN = 'https://yris.live'

/**
 * 공유 그림(1200×630) — 결과 전에는 이벤트 그림(`start`), 결과가 나오면 등급 그림(회원증 모양에 그 등급 히어로와
 * 「나는 B급 히어로!」). 이벤트 공유 미리보기(`events.ts`의 `ogImage`)도 `start`를 쓴다.
 */
export function heroRankShareImagePath(grade: Grade | null): string {
  return `/images/event/hero-rank/og/${grade ?? 'start'}.jpg`
}

interface HeroRankFeedInput {
  grade: Grade | null
  title: string
  description: string
  /** 그림·제목을 누르면 여는 주소. */
  url: string
  /** 버튼 — 최대 둘. */
  buttons: readonly { title: string; url: string }[]
}

/** 카카오톡 피드 메시지 — 그림만 등급 그림이고 나머지는 사이트 기본 그림 메시지(`siteImageFeed`)와 같은 꼴이다. */
export function heroRankKakaoFeed({
  grade,
  title,
  description,
  url,
  buttons,
}: HeroRankFeedInput): KakaoFeed {
  return {
    objectType: 'feed',
    content: {
      title,
      description,
      imageUrl: `${SITE_ORIGIN}${heroRankShareImagePath(grade)}`,
      imageWidth: 1200,
      imageHeight: 630,
      link: { webUrl: url, mobileWebUrl: url },
    },
    buttons: buttons.map((button) => ({
      title: button.title,
      link: { webUrl: button.url, mobileWebUrl: button.url },
    })),
  }
}
