import { useCallback } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { z } from 'zod'
import { charactersQueryOptions } from '@/api/characters'
import { CharactersPage } from './-characters/CharactersPage'
import { CHARACTER_SIGNALS } from './-characters/rules'
import type { CharacterFilterState } from './-characters/rules'

/**
 * 좁히기 세 축 — 주소가 유일한 원천이다(새로고침·링크 공유가 공짜로 된다). 칸마다 `catch`를 두어 손으로
 * 고친 값은 기본값으로 접힌다.
 */
const characterSearchSchema = z.object({
  q: z.string().catch(''),
  signal: z.enum(CHARACTER_SIGNALS).catch('all'),
  pending: z.boolean().catch(false),
})

/**
 * 등장인물 — 작품 워크스페이스의 「등장인물」 탭(SPEC-FDH-355-identity-ui). 인물과 정체 신호를 훑고 그
 * 자리에서 결정 · 반대 결정 · 취소를 내린다.
 *
 * 로더는 목록을 미리 받되 실패를 삼킨다 — 로더가 거절하면 라우터 오류 화면이 탭 전체를 덮는다. 목록 영역이
 * 자기 조회로 상태를 그린다(공개 회차 탭 선례).
 */
export const Route = createFileRoute('/anime/$animeId/characters')({
  validateSearch: characterSearchSchema,
  loader: async ({ context, params }) => {
    await context.queryClient
      .ensureQueryData(charactersQueryOptions(Number(params.animeId)))
      .catch(() => undefined)
  },
  component: AnimeCharactersPage,
})

function AnimeCharactersPage() {
  const animeId = Number(Route.useParams().animeId)
  const search = Route.useSearch()
  const navigate = Route.useNavigate()

  /** 검색어는 주소를 교체하고, 칩·확인란은 주소를 쌓는다. */
  const handleSearchChange = useCallback(
    (next: Partial<CharacterFilterState>, replace: boolean) => {
      void navigate({ search: (prev) => ({ ...prev, ...next }), replace })
    },
    [navigate],
  )

  return (
    <CharactersPage
      animeId={animeId}
      search={search}
      onSearchChange={handleSearchChange}
    />
  )
}
