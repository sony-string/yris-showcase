import { useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import { songLinkListQueryOptions } from '@/api/song-links'
import { AreaError } from '@/components/AreaError'
import { workspaceTabLabel } from '@/lib/workspace-tabs'
import type { SongRow } from '@/schemas/song-links'
import { SongFilters } from './-song-links/SongFilters'
import { SongForm } from './-song-links/SongForm'
import { SongTable } from './-song-links/SongTable'
import {
  SONG_FILTERS,
  countRemaining,
  isPlatformDegraded,
  narrowSongs,
} from './-song-links/filters'
import type { SongFilterState } from './-song-links/filters'
import { SONG_MESSAGES } from './-song-links/messages'

/** 탭 이름은 탭바와 같은 상수를 읽는다 — 문자열 재선언 금지(SD-7). */
const SECTION_TITLE = workspaceTabLabel('/anime/$animeId/song-links')

/**
 * 좁히기 상태의 유일한 원천은 주소다 — 새로고침과 링크 공유가 공짜로 성립한다.
 *
 * 필드마다 `catch`를 두어 손으로 고친 값은 기본값으로 접힌다. 화면이 죽는 대신 「전체」로
 * 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 */
const songSearchSchema = z.object({
  filter: z.enum(SONG_FILTERS).catch('all'),
  q: z.string().catch(''),
})

export const Route = createFileRoute('/anime/$animeId/song-links')({
  validateSearch: (search: Record<string, unknown>) =>
    songSearchSchema.parse(search),
  /**
   * 목록을 미리 받아 둔다. 실패를 여기서 삼키는 것이 **영역 격리의 조건**이다 — 로더가
   * 거절하면 라우터 오류 화면이 탭 전체를 덮는다. 조회가 한 종이라 영역은 하나다.
   */
  loader: async ({ context, params }) => {
    await context.queryClient
      .ensureQueryData(songLinkListQueryOptions(params.animeId))
      .catch(() => undefined)
  },
  component: AnimeSongLinksPage,
})

/** 열린 폼 — 직접 등록은 초기값이 없고, 수정(등록 실패 항목 포함)은 그 행이 초기값이다(같은 폼 — FR-2·3). */
type OpenForm = { song: SongRow | null } | null

/**
 * 삽입곡 링크 탭 — 곡 전량을 받아 화면에서 세고 좁히고, 곡(즉시)과 링크(적재 + 소화 대기)로
 * 갈리는 반영 시점을 자리마다 드러낸다(SD-11).
 *
 * 필터·검색·잔량 계수가 전부 이미 받은 배열 위의 계산이라 필터를 바꿔도 네트워크가 돌지
 * 않는다(ARCH §6 LD-2). 폴링은 두지 않는다 — 소화 대기의 해소는 다음 진입·재조회 때 보이면
 * 된다(ARCH §3).
 */
function AnimeSongLinksPage() {
  const { animeId } = Route.useParams()
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const [openForm, setOpenForm] = useState<OpenForm>(null)
  const { data, isPending, isError, refetch } = useQuery(
    songLinkListQueryOptions(animeId),
  )

  const filter: SongFilterState = { filter: search.filter, q: search.q }

  function handleFilterChange(next: Partial<SongFilterState>) {
    void navigate({
      search: (prev) => ({ ...prev, ...next }),
      replace: true,
    })
  }

  const songs = data?.items ?? []
  const rows = narrowSongs(songs, filter)
  const degraded = isPlatformDegraded(songs)

  return (
    <div className="flex flex-col gap-5">
      <section
        aria-label={SECTION_TITLE}
        className="border-border bg-surface flex flex-col rounded-lg border"
      >
        <div className="flex flex-col gap-3 px-[22px] pt-5 pb-4">
          <div className="flex items-center justify-between gap-4">
            <div className="flex items-center gap-2">
              <h2 className="text-primary text-[17px] font-bold">
                {SECTION_TITLE}
              </h2>
              <span className="bg-brand-coral-tint text-brand-coral rounded-full px-[10px] py-[3px] text-[11px] font-bold">
                {SONG_MESSAGES.sectionBadge}
              </span>
            </div>
            <p className="text-secondary text-[12px]">{songs.length}건</p>
          </div>
          <p className="text-secondary text-[13px]">
            {SONG_MESSAGES.sectionDescription}
          </p>
          <SongFilters
            animeId={animeId}
            counts={countRemaining(songs)}
            filter={filter}
            onFilterChange={handleFilterChange}
            onCreate={() => setOpenForm({ song: null })}
          />
        </div>

        {openForm && (
          <div className="px-[22px] pb-4">
            {/* key로 행마다 폼을 다시 세운다 — 초기값이 useState라 마운트 때 1회만 먹어서,
                key 없이 다른 행의 수정을 이어 누르면 이전 곡 값이 남은 채 저장돼
                (작품, 곡명) upsert가 엉뚱한 곡을 고친다. */}
            <SongForm
              key={
                openForm.song
                  ? `edit:${openForm.song.title}:${openForm.song.kind}:${openForm.song.episodeRange}`
                  : 'create'
              }
              animeId={animeId}
              song={openForm.song}
              onClose={() => setOpenForm(null)}
            />
          </div>
        )}

        {isPending && (
          <p className="text-secondary px-[22px] pb-5 text-[13px]">
            {SONG_MESSAGES.loading}
          </p>
        )}

        {isError && (
          <div className="px-[22px] pb-5">
            <AreaError
              area={SECTION_TITLE}
              onRetry={() => {
                void refetch()
              }}
            />
          </div>
        )}

        {data && (
          <SongTable
            animeId={animeId}
            rows={rows}
            totalCount={songs.length}
            degraded={degraded}
            onEdit={(song) => setOpenForm({ song })}
          />
        )}
      </section>
    </div>
  )
}
