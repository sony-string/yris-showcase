import { useQuery } from '@tanstack/react-query'
import { createFileRoute } from '@tanstack/react-router'
import { z } from 'zod'
import { registeredAnimeListQueryOptions } from '@/api/registered-anime'
import { AnimeSelectList } from '@/components/generate/AnimeSelectList'
import { JobLaunchForm } from '@/components/generate/JobLaunchForm'

/**
 * 선택 작품만 주소에 남긴다 — 부적격 안내를 따라 작품 관리에 다녀와도 선택이 유지되고,
 * 주소를 그대로 건네면 같은 작품이 열린다. 숫자가 아닌 값은 무선택으로 본다.
 */
const generateSearchSchema = z.object({
  animeId: z.coerce.number().int().positive().optional().catch(undefined),
})

export const Route = createFileRoute('/anime/generate')({
  validateSearch: (search: Record<string, unknown>) =>
    generateSearchSchema.parse(search),
  component: AnimeGeneratePage,
})

/**
 * 잡 실행 요청 — 작품 선택 목록·발주 폼·실행 작품 카드 세 영역을 배치한다.
 *
 * 폼 재료는 목록 조회 하나로 다 온다. 작품을 고를 때마다 부르는 조회가 따로 없고, 회차
 * 프리필·상한·겹침 안내는 그 응답의 진행 회차에서 화면이 도출한다.
 */
function AnimeGeneratePage() {
  const { animeId } = Route.useSearch()
  const navigate = Route.useNavigate()
  const { data } = useQuery(registeredAnimeListQueryOptions)

  const selectedAnime =
    data?.items.find((anime) => anime.animeId === animeId) ?? null
  const isDeepLinkMissing =
    animeId != null && data != null && selectedAnime == null

  function handleSelect(nextAnimeId: number) {
    void navigate({ search: { animeId: nextAnimeId } })
  }

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 className="text-primary text-[26px] font-bold">작품 가이드 생성</h1>
        <p className="text-secondary text-[13px]">
          파이프라인 실행 — 발주는 회차 범위와 검수 명령 범위만 정합니다.
          성공하면 그 작품의 개요 탭으로 이동합니다.
        </p>
      </header>

      <div className="flex items-start gap-5">
        <AnimeSelectList selectedAnimeId={animeId} onSelect={handleSelect} />

        <section
          aria-label="발주 폼"
          className="bg-surface min-w-0 flex-1 rounded-[16px] px-6 py-5"
        >
          {selectedAnime ? (
            <JobLaunchForm key={selectedAnime.animeId} anime={selectedAnime} />
          ) : (
            <SelectionGuide isDeepLinkMissing={isDeepLinkMissing} />
          )}
        </section>
      </div>
    </div>
  )
}

function SelectionGuide({ isDeepLinkMissing }: { isDeepLinkMissing: boolean }) {
  if (isDeepLinkMissing) {
    return (
      <div className="flex flex-col items-center gap-1 py-20 text-center">
        <p className="text-primary text-[13px] font-bold">
          주소의 작품을 목록에서 찾지 못했습니다
        </p>
        <p className="text-secondary text-[12px]">
          목록에서 다시 고르면 주소가 그 작품으로 바뀝니다
        </p>
      </div>
    )
  }

  return (
    <div className="flex flex-col items-center gap-1 py-20 text-center">
      <p className="text-primary text-[13px] font-bold">
        왼쪽 목록에서 작품을 선택하세요
      </p>
      <p className="text-secondary text-[12px]">
        선택하면 주소에 animeId가 반영되어 딥링크로 되돌아올 수 있습니다
      </p>
    </div>
  )
}
