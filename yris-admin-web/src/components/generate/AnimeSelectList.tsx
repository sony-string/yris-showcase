import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { Badge, EmptyState, TextInput } from '@astryxdesign/core'
import type { BadgeVariant } from '@astryxdesign/core'
import { registeredAnimeListQueryOptions } from '@/api/registered-anime'
import { AreaError } from '@/components/AreaError'
import type { RegisteredAnime } from '@/schemas/registered-anime'

interface AnimeSelectListProps {
  selectedAnimeId: number | undefined
  onSelect: (animeId: number) => void
}

interface RowBadge {
  label: string
  variant: BadgeVariant
}

/**
 * 행 배지. 부적격 사유는 겹칠 수 있어 함께 붙이고, 아무 표식도 없는 행만 실행 가능으로 둔다.
 * 활성 잡은 무리를 가르지 않으므로 배지로만 알린다.
 */
function rowBadges(anime: RegisteredAnime): RowBadge[] {
  const badges: RowBadge[] = []
  if (anime.isWithdrawn) {
    badges.push({ label: '철회됨', variant: 'neutral' })
  }
  if (anime.incompleteReasons.length > 0) {
    badges.push({ label: '미완성 등록', variant: 'orange' })
  }
  if (anime.hasActiveJob) {
    badges.push({ label: '실행 중', variant: 'blue' })
  }
  return badges.length > 0 ? badges : [{ label: '실행 가능', variant: 'green' }]
}

function matchesFilter(anime: RegisteredAnime, needle: string) {
  return (
    anime.displayTitle.toLowerCase().includes(needle) ||
    String(anime.animeId).includes(needle)
  )
}

function ListSection({ children }: { children: ReactNode }) {
  return (
    <section
      aria-label="작품 선택 목록"
      className="bg-surface flex w-[358px] shrink-0 flex-col gap-4 rounded-[16px] px-6 py-5"
    >
      <div className="flex flex-col gap-1">
        <h2 className="text-primary text-[15px] font-bold">등록 작품 선택</h2>
        <p className="text-secondary text-[11px] leading-[1.5]">
          실행 가능한 작품이 위에 옵니다. 철회·미완성 등록도 아래에 남습니다 —
          사유를 확인하고 작품 관리에서 고칩니다.
        </p>
      </div>
      {children}
    </section>
  )
}

/**
 * 작품 선택 목록 — 서버가 끝낸 정렬을 그대로 그리고, 검색은 받아 둔 목록을 화면에서 거른다.
 *
 * 등록 작품 전량을 배지·잠금 판정 때문에 어차피 손에 들고 있어, 검색만을 위한 조회를 하나 더
 * 부르지 않는다. 거르기는 표시만 바꾸므로 선택은 그대로 남는다.
 */
export function AnimeSelectList({
  selectedAnimeId,
  onSelect,
}: AnimeSelectListProps) {
  const [filter, setFilter] = useState('')
  const { data, isPending, isError, refetch } = useQuery(
    registeredAnimeListQueryOptions,
  )

  if (isPending) {
    return (
      <ListSection>
        <p className="text-secondary text-[13px]">불러오는 중</p>
      </ListSection>
    )
  }

  if (isError) {
    return (
      <ListSection>
        <AreaError
          area="작품 선택 목록"
          onRetry={() => {
            void refetch()
          }}
        />
      </ListSection>
    )
  }

  if (data.items.length === 0) {
    return (
      <ListSection>
        <EmptyState
          title="등록된 작품이 없습니다 — 작품 관리에서 먼저 등록하세요"
          actions={
            <Link to="/anime/manage" className="text-brand-coral underline">
              작품 관리
            </Link>
          }
        />
      </ListSection>
    )
  }

  const needle = filter.trim().toLowerCase()
  const visibleList =
    needle.length === 0
      ? data.items
      : data.items.filter((anime) => matchesFilter(anime, needle))

  return (
    <ListSection>
      <TextInput
        label="작품 검색"
        isLabelHidden
        placeholder="작품명 · anime_id 검색"
        value={filter}
        onChange={setFilter}
      />

      {visibleList.length === 0 ? (
        <p className="text-secondary text-[13px]">검색 결과가 없습니다</p>
      ) : (
        <ul className="flex flex-col">
          {visibleList.map((anime) => (
            <li key={anime.animeId}>
              <button
                type="button"
                aria-pressed={anime.animeId === selectedAnimeId}
                onClick={() => onSelect(anime.animeId)}
                className="aria-pressed:border-brand-coral aria-pressed:bg-brand-coral-soft flex w-full items-center justify-between gap-3 rounded-[10px] border-l-[3px] border-transparent px-3 py-2.5 text-left"
              >
                <span className="flex min-w-0 flex-col gap-0.5">
                  <span
                    className="text-primary truncate text-[13px] font-bold"
                    title={anime.displayTitle}
                  >
                    {anime.displayTitle}
                  </span>
                  <span className="text-secondary text-[11px]">
                    {`anime_id ${anime.animeId} · ${
                      anime.requestedRange
                        ? `누적 요청 ${anime.requestedRange.start}–${anime.requestedRange.end}화`
                        : '요청 이력 없음'
                    }`}
                  </span>
                </span>
                <span className="flex shrink-0 items-center gap-1">
                  {rowBadges(anime).map((badge) => (
                    <Badge
                      key={badge.label}
                      variant={badge.variant}
                      label={badge.label}
                    />
                  ))}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </ListSection>
  )
}
