import { describe, expect, it } from 'vitest'
import { heroRankKakaoFeed, heroRankShareImagePath } from './hero-rank-share'

describe('히어로 등급 판정 공유 그림', () => {
  it('결과 전 그림과 등급마다 그림 파일이 public에 있다', () => {
    // 파일 목록은 `node:fs`가 아니라 Vite의 `import.meta.glob`으로 본다 — 앱 tsconfig에 node 타입이 없다.
    const files = new Set(
      Object.keys(import.meta.glob('/public/images/event/hero-rank/og/*.jpg')),
    )
    for (const grade of [null, 'S', 'A', 'B', 'C', 'fail'] as const) {
      expect(files.has(`/public${heroRankShareImagePath(grade)}`)).toBe(true)
    }
  })

  it('카카오톡 메시지 그림은 내 등급의 그림이다', () => {
    const feed = heroRankKakaoFeed({
      grade: 'B',
      title: '히어로 협회 판정 B급 27위',
      description: '너는 몇 급?',
      url: 'https://yris.live/event/hero-rank?s=823',
      buttons: [],
    })
    expect(feed.content.imageUrl).toBe(
      'https://yris.live/images/event/hero-rank/og/B.jpg',
    )
  })
})
