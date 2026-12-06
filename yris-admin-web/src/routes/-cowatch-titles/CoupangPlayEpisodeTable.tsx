import { useState } from 'react'
import type { KeyboardEvent } from 'react'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { hasPlayableLink, linkOf } from '@/lib/cowatch-links'
import { clampPage, pageSlice } from '@/lib/pagination'
import type { CowatchEpisode, CowatchTitle } from '@/schemas/cowatch-titles'
import {
  attachedCoupangPlayTitles,
  coupangPlayWatchUrl,
  episodeCode,
  episodeTitle,
  isMovie,
  linkChips,
  shortUuid,
} from './display'
import {
  COUPANG_PLAY_MESSAGES,
  COWATCH_MESSAGES,
  linkSourceLabel,
} from './messages'
import { BUTTON, Pill, TABLE, TableCard } from './ui'
import type { PillTone } from './ui'
import type { TitleWrites } from './use-title-writes'

const DASH = '—'

const COLUMNS = [
  { key: 'number', label: '통산', width: 'w-[60px]' },
  { key: 'tmdb', label: 'TMDB 회차', width: 'w-[270px]' },
  { key: 'watch', label: '쿠팡플레이 시청 링크', width: 'w-[290px]' },
  { key: 'source', label: '출처', width: 'w-[110px]' },
  { key: 'runtime', label: '길이(초)', width: 'w-[100px]' },
  { key: 'action', label: '', width: 'w-[140px]' },
] as const

interface CoupangPlayEpisodeTableProps {
  title: CowatchTitle
  writes: TitleWrites
  /** 확장이 준비됐는가 — 직접 넣기는 확장이 소속 작품을 확인한다. */
  isReady: boolean
}

/**
 * ② 회차별 쿠팡플레이 링크(cowatch-extension#66 계약서 §5.4) — 쿠팡플레이 칸: 회차 ID(`/play/…` 링크)·
 * 자동/직접·사라짐 칩·길이(초). 쿠팡플레이 제목은 저장하지 않아 표에 없다(NFR-3).
 *
 * 링크가 없거나 사라진 행은 직접 넣기 입력칸(회차 ID나 재생 주소, `lib/coupang-play-input`)과 「확인하고
 * 넣기」를 둔다 — 작품 주소는 「회차 ID나 재생 주소를 넣어 주세요」로 막고 요청하지 않는다. 붙은
 * 쿠팡플레이 작품이 없으면 끈다.
 *
 * 영화 작품(계약서 §14)은 회차 1행에 영화 ID나 영화 주소(`/titles?titleId=…`·`/play/<ID>/movie`)를 받고, 붙은
 * 쿠팡플레이 작품이 없어도 켠다 — 서버가 첫 직접 넣기에서 그 영화 행을 만든다. 링크를 떼면 붙은 쿠팡플레이
 * 영화도 함께 떼진다는 안내를 표 바닥과 떼기 버튼 옆에 둔다.
 */
export function CoupangPlayEpisodeTable({
  title,
  writes,
  isReady,
}: CoupangPlayEpisodeTableProps) {
  const [page, setPage] = useState(1)
  const movie = isMovie(title)
  const hasAttached = attachedCoupangPlayTitles(title).length > 0
  const chips = linkChips(title.episodes, 'COUPANG_PLAY')
  const safePage = clampPage(page, title.episodes.length)

  return (
    <TableCard
      head={
        <>
          <p className="text-primary text-[12px] font-bold">
            {COUPANG_PLAY_MESSAGES.episodeHead}
          </p>
          <Pill tone="green">{`자동 ${chips.auto}`}</Pill>
          <Pill tone="coral">{`직접 ${chips.manual}`}</Pill>
          <Pill tone="gray">{`사라짐 ${chips.gone}`}</Pill>
          <Pill tone={chips.empty > 0 ? 'red' : 'green'}>
            {`빔 ${chips.empty}`}
          </Pill>
          {!hasAttached && !movie && (
            <span className="text-secondary/70 ml-auto text-[10px]">
              {COUPANG_PLAY_MESSAGES.noAttachedTitle}
            </span>
          )}
        </>
      }
      foot={
        movie
          ? COUPANG_PLAY_MESSAGES.movieTableFoot
          : chips.gone > 0
            ? COUPANG_PLAY_MESSAGES.goneFoot
            : COUPANG_PLAY_MESSAGES.tableFoot
      }
    >
      <table aria-label="쿠팡플레이 회차 표" className={TABLE.table}>
        <thead>
          <tr className={TABLE.headRow}>
            {COLUMNS.map((column) => (
              <th
                key={column.key}
                scope="col"
                className={`${TABLE.th} ${column.width} ${column.key === 'number' ? 'text-right' : ''}`}
              >
                {column.label === '' ? (
                  <span className="sr-only">조작</span>
                ) : (
                  column.label
                )}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {pageSlice(title.episodes, safePage).map((episode) => (
            <CoupangPlayRow
              key={episode.cowatchEpisodeId}
              episode={episode}
              movie={movie}
              canInput={movie || hasAttached}
              isReady={isReady}
              writes={writes}
            />
          ))}
        </tbody>
      </table>
      <MetadataPagination
        label="쿠팡플레이 회차 표"
        page={safePage}
        onPageChange={setPage}
        totalItems={title.episodes.length}
        countLabel={`${title.episodes.length}화`}
      />
    </TableCard>
  )
}

/** 출처 알약 색 — 자동 초록 · 직접 코랄 · 사라짐 회색 · 없음 빨강. */
function sourceTone(linkSource: string | null, gone: boolean): PillTone {
  if (linkSource === null) return gone ? 'gray' : 'red'
  if (linkSource === 'AUTO') return 'green'
  if (linkSource === 'MANUAL') return 'coral'
  return 'gray'
}

function CoupangPlayRow({
  episode,
  movie,
  canInput,
  isReady,
  writes,
}: {
  episode: CowatchEpisode
  /** 영화 작품 — 영화 ID·주소를 받고, 떼면 붙은 쿠팡플레이 영화도 떼진다(계약서 §14). */
  movie: boolean
  /** 직접 넣기 칸을 켜는가 — TV는 붙은 쿠팡플레이 작품이 있을 때, 영화는 늘. */
  canInput: boolean
  isReady: boolean
  writes: TitleWrites
}) {
  const [input, setInput] = useState('')
  const number = episode.cumulativeNumber
  const link = linkOf(episode, 'COUPANG_PLAY')
  const linked = hasPlayableLink(episode, 'COUPANG_PLAY')
  const goneVideoId = link?.goneVideoId ?? null
  const feedback = writes.feedback
  const rowError =
    (feedback?.kind === 'coupang-play-link-set' ||
      feedback?.kind === 'coupang-play-link-clear') &&
    feedback.cowatchEpisodeId === episode.cowatchEpisodeId
      ? feedback.text
      : null
  const isSetting =
    writes.setCoupangPlayLink.isPending &&
    writes.setCoupangPlayLink.variables?.cowatchEpisodeId ===
      episode.cowatchEpisodeId
  const canSet = canInput && isReady && !writes.isWriting

  function handleSet() {
    const value = input.trim()
    if (value === '' || !canSet) return
    writes.setCoupangPlayLink.mutate({
      cowatchEpisodeId: episode.cowatchEpisodeId,
      input: value,
    })
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key !== 'Enter' || event.nativeEvent.isComposing) return
    event.preventDefault()
    handleSet()
  }

  return (
    <>
      <tr
        className={`${TABLE.row} ${linked ? '' : goneVideoId !== null ? 'bg-muted/40' : 'bg-red-subtle'}`}
      >
        <td className={`${TABLE.td} text-right font-bold`}>{number}</td>
        <td className={TABLE.td}>
          <span className="text-secondary/70 mr-1.5 text-[10px]">
            {episodeCode(episode, movie)}
          </span>
          <span>{episodeTitle(episode)}</span>
        </td>
        <td className={TABLE.td}>
          {linked && link?.videoId != null ? (
            <a
              href={coupangPlayWatchUrl(link.videoId)}
              target="_blank"
              rel="noopener noreferrer"
              title={link.videoId}
              className="text-brand-coral font-bold"
            >
              {`play/${shortUuid(link.videoId)}…`}
            </a>
          ) : (
            <div className="flex flex-col gap-1">
              {goneVideoId !== null && (
                <span className="text-secondary/70 text-[10px]">
                  {`${shortUuid(goneVideoId)}… · ${COUPANG_PLAY_MESSAGES.goneCode}`}
                </span>
              )}
              <input
                type="text"
                aria-label={`${number}화 쿠팡플레이 ${movie ? '영화' : '회차'} ID`}
                placeholder={
                  movie
                    ? COUPANG_PLAY_MESSAGES.movieDirectPlaceholder
                    : COUPANG_PLAY_MESSAGES.directPlaceholder
                }
                value={input}
                disabled={!canInput}
                onChange={(event) => setInput(event.target.value)}
                onKeyDown={handleKeyDown}
                className="border-border bg-surface text-primary placeholder:text-secondary/70 w-full min-w-0 rounded-[10px] border px-[14px] py-[6px] text-[11px] disabled:opacity-50"
              />
            </div>
          )}
        </td>
        <td className={TABLE.td}>
          <Pill
            tone={sourceTone(link?.linkSource ?? null, goneVideoId !== null)}
          >
            {link === null
              ? COWATCH_MESSAGES.none
              : goneVideoId !== null && !linked
                ? '사라짐'
                : linkSourceLabel(link.linkSource, null)}
          </Pill>
        </td>
        <td className={TABLE.td}>
          {linked && link?.runtimeSec != null
            ? `${link.runtimeSec.toLocaleString('ko-KR')}초`
            : DASH}
        </td>
        <td className={TABLE.td}>
          {linked ? (
            <>
              <button
                type="button"
                aria-label={`${number}화 쿠팡플레이 링크 떼기`}
                className={BUTTON.small}
                disabled={writes.isWriting}
                onClick={() =>
                  writes.clearCoupangPlayLink.mutate(episode.cowatchEpisodeId)
                }
              >
                떼기
              </button>
              {movie && (
                <span className="text-secondary/70 mt-1 block text-[10px]">
                  {COUPANG_PLAY_MESSAGES.movieClearNote}
                </span>
              )}
            </>
          ) : (
            <button
              type="button"
              aria-label={`${number}화 쿠팡플레이 확인하고 넣기`}
              className={BUTTON.small}
              disabled={!canSet}
              onClick={handleSet}
            >
              {isSetting
                ? COUPANG_PLAY_MESSAGES.directChecking
                : COUPANG_PLAY_MESSAGES.directSet}
            </button>
          )}
        </td>
      </tr>
      {rowError !== null && (
        <tr className={linked ? '' : 'bg-red-subtle'}>
          <td
            colSpan={COLUMNS.length}
            className="text-red-vivid px-3 pb-2 text-[11px]"
          >
            <span role="alert">{rowError}</span>
          </td>
        </tr>
      )}
    </>
  )
}
