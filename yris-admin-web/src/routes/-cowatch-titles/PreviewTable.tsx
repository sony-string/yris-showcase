import { useState } from 'react'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { pageSlice } from '@/lib/pagination'
import type { TmdbPreview, TmdbPreviewEpisode } from '@/schemas/cowatch-titles'
import { episodeCode, episodeTitle, previewChips, runtimeText } from './display'
import { COWATCH_MESSAGES, runtimeSourceLabel } from './messages'
import { Banner, Pill, TABLE, TableCard } from './ui'

/**
 * 칸 여백·글자 크기만 — `TABLE.td`는 text-primary를 함께 싣는다. 회색 칸은 같은 속성 유틸리티 둘이
 * 겹치지 않게 이것에 색을 붙인다(HistoryTable과 같은 방식).
 */
const CELL = 'px-3 py-3 text-[11px]'

/** 표 칸 — 시안 1B `thead`(칸 너비·정렬 그대로). 숫자 칸은 오른쪽 정렬이다. */
const COLUMNS = [
  { label: '통산', className: 'w-[60px] text-right' },
  { label: '시즌·화', className: 'w-[90px]' },
  { label: '제목', className: '' },
  { label: '방영일', className: 'w-[120px]' },
  { label: 'TMDB(분)', className: 'w-[90px] text-right' },
  { label: '저장값(초)', className: 'w-[110px] text-right' },
  { label: '출처', className: 'w-[160px]' },
]

/** 시즌 표기 — 한 시즌이면 「시즌 1」, 여럿이면 「시즌 2개」. 영화는 「영화」. */
function seasonLabel(episodes: TmdbPreviewEpisode[], isMovie: boolean): string {
  if (isMovie) return COWATCH_MESSAGES.movie
  const seasons = [...new Set(episodes.map((episode) => episode.seasonNumber))]
  return seasons.length === 1
    ? `시즌 ${seasons[0]}`
    : `시즌 ${seasons.length}개`
}

/** 배너 예시 — 러닝타임이 찬 첫 회차의 「26분 → 1,680초」. 없으면 문장을 뺀다. */
function runtimeExample(episodes: TmdbPreviewEpisode[]): string | null {
  const sample = episodes.find(
    (episode) => episode.tmdbRuntimeMin !== null && episode.runtimeSec !== null,
  )
  if (sample === undefined) return null
  return `${sample.tmdbRuntimeMin}분 → ${runtimeText(sample.runtimeSec)}초`
}

/** 바닥 줄 안내(시안 1B·1C ActionRow 왼쪽). */
export function previewNote(preview: TmdbPreview): string {
  const aired = preview.episodes.length
  const upcoming = preview.upcomingSkipped
  if (aired === 0) {
    return '회차 없이 저장된다. 방영 뒤 「TMDB 다시 받기」로 더한다'
  }
  return upcoming > 0
    ? `방영된 ${aired}화가 뼈대로 저장된다. 방영 전 ${upcoming}화는 방영 뒤 「TMDB 다시 받기」로 더한다`
    : `${aired}화가 뼈대로 저장된다. 넷플릭스 링크는 ②에서 끼운다`
}

/**
 * 저장 전 회차(시안 1B·1C) — 칩 줄·배너·회차 표 카드. 전량을 받아 화면이 20화씩 나눈다(ARCH §3).
 *
 * 칩은 0이면 뺀다(web §3.5 작품 추가). 방영 전 회차가 있으면 초록 배너 대신 파랑 배너로 방영 뒤
 * 「TMDB 다시 받기」를 안내한다(시안 1C).
 *
 * 영화(SD-32)는 회차 하나(시즌 1·1화)다 — 회차·시즌 칩 대신 「영화」, 회차 번호 자리도 「영화」다.
 * 개봉 전이면 회차가 없고 「개봉 전이라 회차가 없다」다.
 */
export function PreviewTable({
  preview,
  tmdbId,
  isMovie = false,
}: {
  preview: TmdbPreview
  tmdbId: number
  isMovie?: boolean
}) {
  const [page, setPage] = useState(1)
  const chips = previewChips(preview)
  const aired = chips.episodeCount
  const example = runtimeExample(preview.episodes)

  return (
    <>
      {isMovie ? (
        <div className="flex flex-wrap gap-1.5">
          {chips.episodeCount > 0 && (
            <Pill tone="green">{COWATCH_MESSAGES.movie}</Pill>
          )}
          {chips.upcomingSkipped > 0 && (
            <Pill tone="gray">{COWATCH_MESSAGES.movieUpcoming}</Pill>
          )}
          {chips.runtimeEmpty > 0 && (
            <Pill tone="orange">{`러닝타임 빈 회차 ${chips.runtimeEmpty}`}</Pill>
          )}
        </div>
      ) : (
        <div className="flex flex-wrap gap-1.5">
          {chips.episodeCount > 0 && (
            <Pill tone="green">{`회차 ${chips.episodeCount}화`}</Pill>
          )}
          {chips.specialsSkipped > 0 && (
            <Pill tone="gray">{`특별편 ${chips.specialsSkipped}편 뺌`}</Pill>
          )}
          {chips.upcomingSkipped > 0 && (
            <Pill tone="gray">{`방영 전 ${chips.upcomingSkipped}화 뺌`}</Pill>
          )}
          {chips.runtimeEmpty > 0 && (
            <Pill tone="orange">{`러닝타임 빈 회차 ${chips.runtimeEmpty}`}</Pill>
          )}
          {chips.seasonCount > 0 && (
            <Pill tone="gray">{`TMDB 시즌 ${chips.seasonCount}개`}</Pill>
          )}
        </div>
      )}

      {/* 개봉 전 영화는 칩(「개봉 전이라 회차가 없다」)과 바닥 줄 안내만 둔다. */}
      {chips.upcomingSkipped > 0 && !isMovie ? (
        <Banner
          tone="info"
          title={`방영 전 ${chips.upcomingSkipped}화는 넣지 않는다${aired > 0 ? `. 방영된 ${aired}화만 뼈대가 된다` : ''}`}
        >
          방영 뒤 ①의 「TMDB 다시 받기」를 누르면 더해진다. 저절로 더해지지는
          않는다
        </Banner>
      ) : (
        aired > 0 && (
          <Banner
            tone="ok"
            title={`${aired}화를 TMDB에서 받았다. 저장하면 이 표가 뼈대가 된다`}
          >
            {`${example === null ? '' : `러닝타임도 여기서 이미 찬다(${example}). `}넷플릭스 링크는 ②에서 회차마다 끼운다. 방영 전 회차는 넣지 않고, 방영 뒤 「TMDB 다시 받기」로 더한다`}
          </Banner>
        )
      )}

      {aired === 0 ? (
        <p
          role="status"
          className="text-secondary py-10 text-center text-[13px]"
        >
          {COWATCH_MESSAGES.noEpisodes}
        </p>
      ) : (
        <div className="mt-0.5">
          <TableCard
            head={
              <>
                <span className="text-primary text-[12px] font-bold">
                  회차 표
                </span>
                <Pill tone="gray">{`TMDB ${tmdbId}`}</Pill>
                <Pill tone="green">
                  {`${aired}화 · ${seasonLabel(preview.episodes, isMovie)}`}
                </Pill>
                <span className="text-secondary/70 ml-auto text-[10px]">
                  저장값(초) = (TMDB 분 + 2) × 60
                </span>
              </>
            }
            foot={
              chips.upcomingSkipped > 0
                ? `방영 전 ${chips.upcomingSkipped}화는 표에 없다 · 방영 뒤 「TMDB 다시 받기」로 더한다`
                : `특별편(시즌 0)${chips.specialsSkipped > 0 ? ` ${chips.specialsSkipped}편은` : '은'} 표에 넣지 않는다 · 방영일이 없거나 오늘 이후인 회차도 넣지 않는다 · TMDB에 러닝타임이 없는 회차는 「없음」으로 표시한다`
            }
          >
            <table aria-label="저장 전 회차 표" className={TABLE.table}>
              <thead>
                <tr className={TABLE.headRow}>
                  {COLUMNS.map((column) => (
                    <th
                      key={column.label}
                      scope="col"
                      className={`${TABLE.th} ${column.className}`}
                    >
                      {column.label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {pageSlice(preview.episodes, page).map((episode) => (
                  <tr key={episode.cumulativeNumber} className={TABLE.row}>
                    <td className={`${TABLE.td} text-right font-bold`}>
                      {episode.cumulativeNumber}
                    </td>
                    <td className={`${CELL} text-secondary`}>
                      {episodeCode(episode, isMovie)}
                    </td>
                    <td className={TABLE.td}>{episodeTitle(episode)}</td>
                    <td className={`${CELL} text-secondary/70`}>
                      {episode.airDate ?? COWATCH_MESSAGES.none}
                    </td>
                    <td className={`${TABLE.td} text-right`}>
                      {runtimeText(episode.tmdbRuntimeMin)}
                    </td>
                    <td className={`${TABLE.td} text-right font-bold`}>
                      {runtimeText(episode.runtimeSec)}
                    </td>
                    <td className={TABLE.td}>
                      {episode.runtimeSec === null ? (
                        <span className="text-secondary/70">
                          {COWATCH_MESSAGES.none}
                        </span>
                      ) : (
                        <Pill tone="coral">{runtimeSourceLabel('TMDB')}</Pill>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <MetadataPagination
              label="저장 전 회차 표"
              page={page}
              onPageChange={setPage}
              totalItems={preview.episodes.length}
              countLabel={`${preview.episodes.length}화`}
            />
          </TableCard>
        </div>
      )}
    </>
  )
}
