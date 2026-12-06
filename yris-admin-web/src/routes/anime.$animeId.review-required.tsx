import { createFileRoute } from '@tanstack/react-router'
import { TabPlaceholder } from '@/components/TabPlaceholder'
import { workspaceTabLabel } from '@/lib/workspace-tabs'

/**
 * `검수 큐 목록` 탭의 목적지 — 화면 내용은 소유 티켓 미발급(SD-5)이라 이 파일은 이름만 넘긴다(SD-3).
 *
 * 이름을 문자열로 다시 적지 않는 것이 요점이다. 탭바와 이 자리가 같은 상수를 읽어야
 * 둘이 어긋나지 않는다(LD-2).
 */
export const Route = createFileRoute('/anime/$animeId/review-required')({
  component: AnimeReviewRequiredPage,
})

function AnimeReviewRequiredPage() {
  return (
    <TabPlaceholder
      label={workspaceTabLabel('/anime/$animeId/review-required')}
    />
  )
}
