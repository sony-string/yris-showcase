import { useState } from 'react'
import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { PAGE_SIZE, clampPage, pageSlice } from '@/lib/pagination'
import type {
  CowatchEpisode,
  LinkSuggestionRow,
} from '@/schemas/cowatch-titles'
import { hasPlayableLink, linkOf } from '@/lib/cowatch-links'
import {
  episodeTitle,
  netflixWatchUrl,
  subjectParticle,
  tvingPlayerUrl,
  coupangPlayWatchUrl,
  shortUuid,
} from './display'
import { ROW_STATE_LABELS, rowState } from './link-draft'
import type { LinkDraft, RowState } from './link-draft'
import { Pill, TABLE, TableCard } from './ui'
import type { PillTone } from './ui'

/** 칸 머리와 너비(시안 230.3B match-table). 숫자 칸(통산·러닝타임)은 오른쪽 정렬이다. */
const COLUMNS: { label: string; className: string }[] = [
  { label: '우리 회차', className: 'w-[170px]' },
  { label: '통산', className: 'w-[60px] text-right' },
  { label: '같이보기 회차', className: 'min-w-[150px]' },
  { label: '시청 링크', className: 'w-[220px]' },
  { label: '러닝타임(저장값)', className: 'w-[130px] text-right' },
  { label: '상태', className: 'w-[210px]' },
]

const STATE_TONES: Record<Exclude<RowState, 'used'>, PillTone> = {
  auto: 'green',
  manual: 'blue',
  unmatched: 'gray',
}

/** 초 → 「28:00」(시안 러닝타임 칸). 한 시간이 넘으면 「1:02:05」. */
function runtimeClock(seconds: number): string {
  const pad = (value: number) => String(value).padStart(2, '0')
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  const rest = seconds % 60
  return hours > 0
    ? `${hours}:${pad(minutes)}:${pad(rest)}`
    : `${minutes}:${pad(rest)}`
}

interface LinkRowsTableProps {
  rows: LinkSuggestionRow[]
  episodes: CowatchEpisode[]
  draft: LinkDraft
  duplicates: Set<number>
  onChange: (episodeId: number, cowatchEpisodeId: number | null) => void
  /** 표 머리 오른쪽 버튼(「처음부터 다시 매칭」·「연결 저장」). */
  actions: ReactNode
}

/**
 * ③ 줄 표(시안 230.3B 「회차 매칭」) — 우리 회차 한 줄에 같이보기 회차 하나 또는 「매칭 안 됨」.
 * 20줄씩 나눈다. 시청 링크·러닝타임은 그 줄에 고른 같이보기 회차의 저장값이다.
 * 다른 같이보기 작품이 쓴 우리 회차는 고를 수 없고 그 작품으로 가는 링크를 단다(SD-5).
 */
export function LinkRowsTable({
  rows,
  episodes,
  draft,
  duplicates,
  onChange,
  actions,
}: LinkRowsTableProps) {
  const [page, setPage] = useState(1)
  const safePage = clampPage(page, rows.length)
  const pageRows = pageSlice(rows, safePage)
  const lastPage = Math.max(1, Math.ceil(rows.length / PAGE_SIZE))
  const episodeById = new Map(
    episodes.map((episode) => [episode.cowatchEpisodeId, episode]),
  )

  return (
    <TableCard
      head={
        <>
          <p className="text-primary text-[12px] font-bold">회차 매칭</p>
          <div className="ml-auto flex flex-wrap gap-2">{actions}</div>
        </>
      }
      foot={`${rows.length}행 중 ${pageRows.length}행 표시 — 러닝타임은 ①에서 저장한 값(TMDB 분 + 2분)이다`}
    >
      <div className="overflow-x-auto">
        <table aria-label="우리 회차 연결 표" className={TABLE.table}>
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
            {pageRows.map((row) => {
              const value = draft[row.episodeId] ?? null
              const state = rowState(row, value)
              const isDuplicate = duplicates.has(row.episodeId)
              const chosen = value === null ? undefined : episodeById.get(value)
              return (
                <tr
                  key={row.episodeId}
                  className={`${TABLE.row} ${isDuplicate ? 'bg-red-subtle/50' : ''}`}
                >
                  <td className={`${TABLE.td} py-[10px]`}>
                    {`시즌 ${row.seasonNumber} · ${row.episodeNumber}화`}
                  </td>
                  <td className={`${TABLE.td} py-[10px] text-right font-bold`}>
                    {row.absoluteNumber}
                  </td>
                  <td className={`${TABLE.td} py-[10px]`}>
                    <select
                      aria-label={`우리 ${row.absoluteNumber}화 같이보기 회차`}
                      aria-invalid={isDuplicate || undefined}
                      value={value === null ? '' : String(value)}
                      disabled={state === 'used'}
                      onChange={(event) =>
                        onChange(
                          row.episodeId,
                          event.target.value === ''
                            ? null
                            : Number(event.target.value),
                        )
                      }
                      className={`bg-surface text-primary w-full max-w-[260px] rounded-[8px] border px-2 py-[5px] text-[11px] disabled:opacity-50 ${
                        isDuplicate ? 'border-red-ring' : 'border-border'
                      }`}
                    >
                      <option value="">매칭 안 됨</option>
                      {episodes.map((episode) => (
                        <option
                          key={episode.cowatchEpisodeId}
                          value={episode.cowatchEpisodeId}
                        >
                          {`S${episode.seasonNumber}E${episode.episodeNumber} ${episodeTitle(episode)}`}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td className={`${TABLE.td} py-[10px]`}>
                    <WatchLink episode={chosen} />
                  </td>
                  <td className={`${TABLE.td} py-[10px] text-right`}>
                    {chosen?.runtimeSec == null ? (
                      <span className="text-secondary/50">—</span>
                    ) : (
                      runtimeClock(chosen.runtimeSec)
                    )}
                  </td>
                  <td className={`${TABLE.td} py-[10px]`}>
                    <div className="flex flex-wrap items-center gap-1.5">
                      {state === 'used' && row.usedByCowatchTitleId !== null ? (
                        <Link
                          to="/cowatch/titles/$cowatchTitleId"
                          params={{
                            cowatchTitleId: String(row.usedByCowatchTitleId),
                          }}
                          search={{ step: 3 }}
                          className="text-brand-coral text-[11px] underline"
                        >
                          {`같이보기 작품 ${row.usedByCowatchTitleId}${subjectParticle(String(row.usedByCowatchTitleId))} 씀`}
                        </Link>
                      ) : (
                        <Pill
                          tone={
                            STATE_TONES[state === 'used' ? 'unmatched' : state]
                          }
                        >
                          {
                            ROW_STATE_LABELS[
                              state === 'used' ? 'unmatched' : state
                            ]
                          }
                        </Pill>
                      )}
                      {isDuplicate && <Pill tone="red">중복</Pill>}
                    </div>
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
      {lastPage > 1 && (
        <MetadataPagination
          label="우리 회차 연결 표"
          page={safePage}
          onPageChange={setPage}
          totalItems={rows.length}
          countLabel={`${safePage} / ${lastPage}쪽`}
        />
      )}
    </TableCard>
  )
}

/**
 * 고른 같이보기 회차의 시청 링크 — 넷플릭스 줄과 TVING 줄(TVING 링크 줄이 있을 때만, SPEC-FDH-409-admin
 * §7.2), 쿠팡플레이 줄(쿠팡플레이 링크 줄이 있을 때만, cowatch-extension#66). 링크가 없으면 사유(링크
 * 없음·사라짐), 고르지 않았으면 「—」.
 */
function WatchLink({ episode }: { episode: CowatchEpisode | undefined }) {
  if (episode === undefined) {
    return <span className="text-secondary/50">—</span>
  }
  const netflix = linkOf(episode, 'NETFLIX')
  const tving = linkOf(episode, 'TVING')
  const coupangPlay = linkOf(episode, 'COUPANG_PLAY')
  return (
    <span className="flex flex-col gap-0.5">
      {hasPlayableLink(episode, 'NETFLIX') && netflix?.videoId != null ? (
        <a
          href={netflixWatchUrl(netflix.videoId)}
          target="_blank"
          rel="noreferrer"
          className="text-brand-coral"
        >
          {`watch/${netflix.videoId}`}
        </a>
      ) : (
        <span className="text-secondary/70">
          {netflix?.goneVideoId != null ? '사라짐' : '링크 없음'}
        </span>
      )}
      {tving !== null &&
        (hasPlayableLink(episode, 'TVING') && tving.videoId !== null ? (
          <a
            href={tvingPlayerUrl(tving.videoId)}
            target="_blank"
            rel="noreferrer"
            className="text-brand-coral"
          >
            {`player/${tving.videoId}`}
          </a>
        ) : (
          <span className="text-secondary/70">TVING 사라짐</span>
        ))}
      {coupangPlay !== null &&
        (hasPlayableLink(episode, 'COUPANG_PLAY') &&
        coupangPlay.videoId !== null ? (
          <a
            href={coupangPlayWatchUrl(coupangPlay.videoId)}
            target="_blank"
            rel="noreferrer"
            title={coupangPlay.videoId}
            className="text-brand-coral"
          >
            {`play/${shortUuid(coupangPlay.videoId)}…`}
          </a>
        ) : (
          <span className="text-secondary/70">쿠팡플레이 사라짐</span>
        ))}
    </span>
  )
}
