import { useEffect, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { hasPlayableLink, linkOf } from '@/lib/cowatch-links'
import { isExtensionDisabled } from '@/lib/netflix-extension'
import { clampPage, pageSlice } from '@/lib/pagination'
import type { CowatchEpisode, CowatchTitle } from '@/schemas/cowatch-titles'
import {
  episodeCode,
  episodeTitle,
  isMovie,
  linkChips,
  netflixVideoIdsOf,
  netflixWatchUrl,
} from './display'
import { COWATCH_MESSAGES, linkSourceLabel } from './messages'
import { BUTTON, Pill, TABLE, TableCard } from './ui'
import type { PillTone } from './ui'
import { netflixVideoTitlesQueryOptions } from './use-netflix-extension'
import type { NetflixExtension } from './use-netflix-extension'
import type { TitleWrites } from './use-title-writes'

/** 표 칸 — 시안 thead 머리 글자와 너비(60·300·260·170·90·100). 마지막 칸 머리는 비어 있다. */
const COLUMNS = [
  { key: 'number', label: '통산', width: 'w-[60px]' },
  { key: 'tmdb', label: '같이보기 회차', width: 'w-[300px]' },
  { key: 'netflix', label: '넷플릭스 회차(참고)', width: 'w-[260px]' },
  { key: 'watch', label: '시청 링크', width: 'w-[170px]' },
  { key: 'source', label: '출처', width: 'w-[90px]' },
  { key: 'action', label: '', width: 'w-[100px]' },
] as const

/** 빈 칸 표시(시안 「—」). */
const DASH = '—'

/** 표 바닥 안내 — 상태마다 시안 foot 문구(2A·2B·2D·2E). */
const FOOT = {
  unattached:
    '끼우기 전이라 전부 비어 있다 · 직접 넣는 링크는 붙은 넷플릭스 작품의 회차인지 먼저 확인한다',
  mismatch:
    '넷플릭스 작품을 떼면 그 작품에서 들어온 링크가 자동·직접 가리지 않고 모두 빈다 · 러닝타임·우리 회차 연결은 그대로 · 맞는 작품을 붙이면 통산 순서로 다시 채워진다',
  empty:
    '이미 다른 회차에 쓴 ID는 막으니 먼저 떼고 넣는다 · 뗀 채로 두면 다시 수집 때 다시 끼워진다',
  full: '「넷플릭스 다시 수집」은 누르면 바로 저장된다 · 자동 링크만 새로 끼우고 직접 넣은 링크는 그대로 · 제목이 어긋난 행은 떼고 직접 넣는다 · 사라진 회차는 링크 없음',
} as const

interface NetflixEpisodeTableProps {
  title: CowatchTitle
  writes: TitleWrites
  extension: NetflixExtension
}

type TitleLookup =
  | { state: 'off' }
  | { state: 'no-extension' }
  | { state: 'extension-off' }
  | { state: 'loading' }
  | { state: 'failed'; retry: () => void }
  | { state: 'ready'; byVideo: Map<number, string | null> }

function footText(title: CowatchTitle, empty: number): string {
  if (title.netflixTitles.length === 0) return FOOT.unattached
  if (title.netflixTitles.some((attached) => attached.titleMismatch)) {
    return FOOT.mismatch
  }
  return empty > 0 ? FOOT.empty : FOOT.full
}

/**
 * ② 회차별 링크 표(시안 card/회차별 링크) — TMDB 제목과 넷플릭스 제목을 나란히 보이고 **행별 「다름」
 * 판정은 하지 않는다**(SD-19). 거르기 없이 전부를 20화씩 나눈다.
 *
 * 넷플릭스 제목은 저장하지 않는 값이라(LD-3) ②이고 붙은 작품이 있고 확장이 준비됐을 때만 확장
 * `lookup`으로 한 번 묻는다. 실패하면 그 칸만 「제목을 받지 못했다」이고 표는 그대로다 — 자동 재시도는
 * 없다(NFR-1). 확장이 없으면 그 칸은 「확장이 필요해요」, 팝업에서 꺼져 있으면 「확장이 꺼져 있어요」다.
 *
 * 영화 작품(SD-32)은 회차 하나이고 번호 자리가 「영화」다. 빈 칸에도 입력칸·「확인하고 넣기」를 두지
 * 않는다 — 링크는 넷플릭스 영화를 붙여 끼운다(영화의 회차 ID는 작품 ID다).
 */
export function NetflixEpisodeTable({
  title,
  writes,
  extension,
}: NetflixEpisodeTableProps) {
  const [page, setPage] = useState(1)
  const hasAttached = title.netflixTitles.length > 0
  const isReady = extension.isReady
  const titles = useQuery({
    ...netflixVideoTitlesQueryOptions(
      title.cowatchTitleId,
      netflixVideoIdsOf(title),
    ),
    enabled: hasAttached && isReady,
  })
  const chips = linkChips(title.episodes, 'NETFLIX')
  const safePage = clampPage(page, title.episodes.length)
  const { markDisabled } = extension

  // 제목 조회가 꺼짐으로 끝나면 화면 전체를 꺼짐으로 바꾼다(SD-29).
  useEffect(() => {
    if (isExtensionDisabled(titles.error)) markDisabled()
  }, [titles.error, markDisabled])

  const lookup: TitleLookup = !hasAttached
    ? { state: 'off' }
    : extension.status === 'missing' || extension.status === 'outdated'
      ? { state: 'no-extension' }
      : extension.status === 'disabled'
        ? { state: 'extension-off' }
        : titles.isError && !titles.isFetching
          ? { state: 'failed', retry: () => void titles.refetch() }
          : titles.data === undefined
            ? { state: 'loading' }
            : {
                state: 'ready',
                byVideo: new Map(
                  titles.data.map((row) => [row.netflixVideoId, row.title]),
                ),
              }

  return (
    <TableCard
      head={
        <>
          <p className="text-primary text-[12px] font-bold">회차별 링크</p>
          <Pill tone="green">{`자동 ${chips.auto}`}</Pill>
          <Pill tone="coral">{`직접 ${chips.manual}`}</Pill>
          <Pill tone={chips.empty > 0 ? 'red' : 'green'}>
            {`빔 ${chips.empty}`}
          </Pill>
          {!hasAttached && (
            <div className="ml-auto flex items-center gap-2">
              <span className="text-secondary/70 text-[10px]">
                {COWATCH_MESSAGES.noAttachedTitle}
              </span>
              {/* 붙은 작품이 없으면 다시 수집은 꺼 둔다(SPEC §3.5 ②) — 켜지는 자리는 붙은 작품 줄이다. */}
              <button
                type="button"
                aria-label="넷플릭스 다시 수집"
                className={BUTTON.small}
                disabled
              >
                넷플릭스 다시 수집
              </button>
            </div>
          )}
        </>
      }
      foot={footText(title, chips.empty)}
    >
      <table aria-label="넷플릭스 회차 표" className={TABLE.table}>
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
                  <span>{column.label}</span>
                )}
                {column.key === 'netflix' && lookup.state === 'failed' && (
                  <button
                    type="button"
                    className={`${BUTTON.small} ml-2`}
                    aria-label="넷플릭스 제목 다시 시도"
                    onClick={lookup.retry}
                  >
                    다시 시도
                  </button>
                )}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {pageSlice(title.episodes, safePage).map((episode) => (
            <LinkRow
              key={episode.cowatchEpisodeId}
              episode={episode}
              lookup={lookup}
              hasAttached={hasAttached}
              isReady={isReady}
              isMovie={isMovie(title)}
              writes={writes}
            />
          ))}
        </tbody>
      </table>
      <MetadataPagination
        label="넷플릭스 회차 표"
        page={safePage}
        onPageChange={setPage}
        totalItems={title.episodes.length}
        countLabel={`${title.episodes.length}화`}
      />
    </TableCard>
  )
}

function netflixTitleText(episode: CowatchEpisode, lookup: TitleLookup) {
  const videoId = linkOf(episode, 'NETFLIX')?.videoId ?? null
  if (!hasPlayableLink(episode, 'NETFLIX') || videoId === null) return DASH
  switch (lookup.state) {
    case 'off':
      return DASH
    case 'no-extension':
      return COWATCH_MESSAGES.titleNeedsExtension
    case 'extension-off':
      return COWATCH_MESSAGES.titleExtensionOff
    case 'loading':
      return COWATCH_MESSAGES.titleLoading
    case 'failed':
      return COWATCH_MESSAGES.titleFetchFailed
    case 'ready':
      return lookup.byVideo.get(Number(videoId)) ?? COWATCH_MESSAGES.none
  }
}

/** 출처 알약 색 — 자동 초록 · 직접 코랄 · 없음 빨강(시안 pill/*), 사라짐은 주황. */
function sourceTone(episode: CowatchEpisode): PillTone {
  if (episode.linkSource === null) {
    return episode.goneVideoId !== null ? 'orange' : 'red'
  }
  if (episode.linkSource === 'AUTO') return 'green'
  if (episode.linkSource === 'MANUAL') return 'coral'
  return 'gray'
}

function LinkRow({
  episode,
  lookup,
  hasAttached,
  isReady,
  isMovie: movie,
  writes,
}: {
  episode: CowatchEpisode
  lookup: TitleLookup
  hasAttached: boolean
  /** 확장이 준비됐는가 — 「확인하고 넣기」는 확장이 소속을 묻는다. */
  isReady: boolean
  /** 영화 작품 — 직접 넣기 입구를 두지 않는다. */
  isMovie: boolean
  writes: TitleWrites
}) {
  const [input, setInput] = useState('')
  const number = episode.cumulativeNumber
  const linked = hasPlayableLink(episode, 'NETFLIX')
  const watchId = linkOf(episode, 'NETFLIX')?.videoId ?? null
  const feedback = writes.feedback
  const rowError =
    (feedback?.kind === 'link-set' || feedback?.kind === 'link-clear') &&
    feedback.cowatchEpisodeId === episode.cowatchEpisodeId
      ? feedback.text
      : null
  const isSetting =
    writes.setLink.isPending &&
    writes.setLink.variables?.cowatchEpisodeId === episode.cowatchEpisodeId
  const canSet = hasAttached && isReady && !writes.isWriting

  function handleSet() {
    const value = input.trim()
    // 빈 입력은 요청하지 않는다.
    if (value === '' || !canSet) return
    writes.setLink.mutate({
      cowatchEpisodeId: episode.cowatchEpisodeId,
      input: value,
      // 입력칸은 빈 행에만 있다 — 그 행의 자동 ID는 사라진 링크 ID뿐이다(web §5).
      autoVideoId: episode.goneVideoId,
    })
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key !== 'Enter' || event.nativeEvent.isComposing) return
    event.preventDefault()
    handleSet()
  }

  return (
    <>
      <tr className={`${TABLE.row} ${linked ? '' : 'bg-red-subtle'}`}>
        <td className={`${TABLE.td} text-right font-bold`}>{number}</td>
        <td className={TABLE.td}>
          <span className="text-secondary/70 mr-1.5 text-[10px]">
            {episodeCode(episode, movie)}
          </span>
          <span>{episodeTitle(episode)}</span>
        </td>
        <td
          className={`${TABLE.td} ${linked ? 'text-secondary' : 'text-secondary/70'}`}
        >
          {netflixTitleText(episode, lookup)}
        </td>
        <td className={TABLE.td}>
          {linked ? (
            <a
              href={netflixWatchUrl(watchId ?? 0)}
              target="_blank"
              rel="noopener noreferrer"
              className="text-brand-coral font-bold"
            >
              {`watch/${watchId}`}
            </a>
          ) : movie ? (
            <span className="text-secondary/70 text-[11px]">
              {COWATCH_MESSAGES.movieAttachHint}
            </span>
          ) : (
            <input
              type="text"
              aria-label={`${number}화 넷플릭스 주소`}
              placeholder="watch 주소 또는 회차 ID"
              value={input}
              disabled={!hasAttached}
              onChange={(event) => setInput(event.target.value)}
              onKeyDown={handleKeyDown}
              className="border-border bg-surface text-primary placeholder:text-secondary/70 w-full min-w-0 rounded-[10px] border px-[14px] py-[6px] text-[11px] disabled:opacity-50"
            />
          )}
        </td>
        <td className={TABLE.td}>
          <Pill tone={sourceTone(episode)}>
            {linkSourceLabel(episode.linkSource, episode.goneVideoId)}
          </Pill>
        </td>
        <td className={TABLE.td}>
          {linked ? (
            <button
              type="button"
              aria-label={`${number}화 링크 떼기`}
              className={BUTTON.small}
              disabled={writes.isWriting}
              onClick={() => writes.clearLink.mutate(episode.cowatchEpisodeId)}
            >
              떼기
            </button>
          ) : movie ? null : (
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                aria-label={`${number}화 확인하고 넣기`}
                className={BUTTON.small}
                disabled={!canSet}
                onClick={handleSet}
              >
                {isSetting ? '확인 중' : '확인하고 넣기'}
              </button>
            </div>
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
