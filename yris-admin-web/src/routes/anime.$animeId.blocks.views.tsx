import { createFileRoute } from '@tanstack/react-router'
import { ReviewWorkbench } from '@/components/review/ReviewWorkbench'
import type { ReviewSearch } from '@/components/review/search-schema'
import { reviewSearchSchema } from '@/components/review/search-schema'

/**
 * `블록 뷰` 탭 — 검수 작업대 본문이 선다.
 *
 * 축 선택(회차 경계·언어·블록·미검수만)은 주소가 소유한다 — 검수 자리를 그대로 공유·재방문할
 * 수 있어야 하고, 뒤로가기가 직전 축으로 돌아가야 한다. 식별자 검증·헤더 프리페치는 부모
 * 레이아웃이 이미 지므로 여기서 반복하지 않는다.
 */
export const Route = createFileRoute('/anime/$animeId/blocks/views')({
  validateSearch: reviewSearchSchema,
  component: BlockReviewPage,
})

function BlockReviewPage() {
  const { animeId } = Route.useParams()
  const search = Route.useSearch()
  const navigate = Route.useNavigate()

  function handleSearchChange(next: ReviewSearch) {
    void navigate({ search: next })
  }

  return (
    <ReviewWorkbench
      animeId={animeId}
      search={search}
      onSearchChange={handleSearchChange}
    />
  )
}
