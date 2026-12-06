import { RecentGuideCard } from './-RecentGuideCard'
import type { RecentGuide } from '@/schemas/main-page'

/**
 * 이어보기 **전용** 고정 캐러셀 (SPEC-FDH-26-recent-viewed-guides §3.1).
 *
 * 이어보기 전용이다 — 큐레이션 섹션의 캐러셀(Astryx `Carousel` · 이전·다음 버튼)과 다른
 * 컴포넌트다(공용 승격 없음). 세로형 카드 가로 한 줄 + 넘침 가로 스크롤이 전부이고, 페이지
 * 버튼·자동 순환 같은 캐러셀 장치는 없다("고정 캐러셀").
 *
 * 포커스 처리는 DOM 순서 그대로다 — 카드 CTA가 유일한 포커서블이라 탭 이동이 카드를 순서대로
 * 훑는다(#12). 스크롤 추적·포커스 링은 jsdom이 계산하지 못해 E2E 몫이다(#12b).
 */

interface RecentGuideCarouselProps {
  guides: RecentGuide[]
}

export function RecentGuideCarousel({ guides }: RecentGuideCarouselProps) {
  return (
    <ul className="flex gap-6 overflow-x-auto pb-2">
      {guides.map((guide, index) => (
        <RecentGuideCard
          key={guide.animeId}
          guide={guide}
          position={index + 1}
        />
      ))}
    </ul>
  )
}
