import { useCallback } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { revealPageQueryOptions } from '@/api/name-reveals'
import { RevealsPage } from './-reveals/RevealsPage'
import { revealSearchSchema } from './-reveals/search-schema'
import type { RevealSearch } from './-reveals/search-schema'

/**
 * 공개 회차 — 작품 워크스페이스의 「공개 회차」 탭. 이름마다 가이드·챗봇이 그 이름을 드러내기 시작하는
 * 회차를 보고 고친다.
 *
 * 로더는 목록 한 쪽을 미리 받되 실패를 삼킨다 — 로더가 거절하면 라우터 오류 화면이 탭 전체를 덮어, 한
 * 영역의 실패가 다른 영역까지 지운다. 영역마다 자기 조회로 상태를 그린다.
 */
export const Route = createFileRoute('/anime/$animeId/reveals')({
  validateSearch: revealSearchSchema,
  loaderDeps: ({ search }) => search,
  loader: async ({ context, params, deps }) => {
    await context.queryClient
      .ensureQueryData(revealPageQueryOptions(Number(params.animeId), deps))
      .catch(() => undefined)
  },
  component: AnimeRevealsPage,
})

function AnimeRevealsPage() {
  const animeId = Number(Route.useParams().animeId)
  const search = Route.useSearch()
  const navigate = Route.useNavigate()

  /** 종류·검색어 바꾸기와 쪽 되돌리기는 주소를 교체하고, 쪽 이동만 주소를 쌓는다. */
  const handleSearchChange = useCallback(
    (next: Partial<RevealSearch>, replace: boolean) => {
      void navigate({ search: (prev) => ({ ...prev, ...next }), replace })
    },
    [navigate],
  )

  return (
    <RevealsPage
      animeId={animeId}
      search={search}
      onSearchChange={handleSearchChange}
    />
  )
}
