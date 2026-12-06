import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  episodeCode,
  episodeTitle,
  formatRanges,
  seasonRanges,
} from './display'
import {
  COWATCH_MESSAGES,
  TVING_MESSAGES,
  describeFailure,
  versionLabel,
} from './messages'
import { BUTTON, Banner, Pill, TABLE } from './ui'
import type { TitleWrites } from './use-title-writes'
import type { TvingPreviewResult } from './use-tving-preview'

const CIRCLED = ['①', '②', '③', '④', '⑤', '⑥', '⑦', '⑧', '⑨', '⑩']

interface TvingPreviewTableProps {
  title: CowatchTitle
  result: TvingPreviewResult
  writes: TitleWrites
  isReady: boolean
  /** 「다시 고르기」 — 미리보기를 치우고 묶음 고르기로. */
  onRepick: () => void
}

/**
 * ② TVING 미리보기(SPEC-FDH-409-admin §3.11 · Figma 409.A2C) — 작품마다 짝 표(우리 시즌·화 ↔ TVING 화수·
 * 제목), 남는 회차, 다른 작품이 씀, 제목 다름 경고. 쓰기는 없다. 「붙이기」는 이 미리보기에 쓴 모은 결과
 * 그대로 올린다(확장을 다시 부르지 않는다).
 */
export function TvingPreviewTable({
  title,
  result,
  writes,
  isReady,
  onRepick,
}: TvingPreviewTableProps) {
  const { response, inputs } = result
  const episodesById = new Map(
    title.episodes.map((episode) => [episode.cowatchEpisodeId, episode]),
  )
  const totalPairs = response.titles.reduce(
    (sum, row) => sum + row.pairs.length,
    0,
  )
  const leftover = response.titles.reduce(
    (sum, row) => sum + row.leftoverCount,
    0,
  )
  const inUse = response.titles.reduce((sum, row) => sum + row.inUseSkipped, 0)
  const version = inputs[0]?.version ?? null
  const attachError =
    writes.feedback?.kind === 'tving-attach' && writes.feedback.tone === 'error'
      ? writes.feedback.text
      : null

  return (
    <section aria-label="TVING 미리보기" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-1.5">
        <Pill tone="green">{`새로 끼울 짝 ${totalPairs}`}</Pill>
        <Pill tone={leftover > 0 ? 'orange' : 'gray'}>
          {`남는 회차 ${leftover}`}
        </Pill>
        <Pill tone="gray">{`다른 작품이 씀 ${inUse}`}</Pill>
        <span className="text-secondary/70 text-[10px]">
          {`미리보기 전 빈 회차 ${response.emptyEpisodeCount} · ${versionLabel(version)} · ${TVING_MESSAGES.previewUnsaved}`}
        </span>
      </div>

      {response.titles.map((row, index) => {
        const collected = inputs[index]?.collected
        const tvingEpisodes = new Map(
          (collected?.episodes ?? []).map((episode) => [
            episode.videoId,
            episode,
          ]),
        )
        const ours = row.pairs.flatMap((pair) => {
          const episode = episodesById.get(pair.cowatchEpisodeId)
          return episode === undefined ? [] : [episode]
        })
        const theirs = row.pairs.flatMap((pair) => {
          const episode = tvingEpisodes.get(pair.videoId)
          return episode === undefined ? [] : [episode.number]
        })
        const start =
          row.startCowatchEpisodeId === null
            ? null
            : (episodesById.get(row.startCowatchEpisodeId) ?? null)
        const startInput = inputs[index]?.startCowatchEpisodeId ?? null
        return (
          <div
            key={row.tvingTitleId}
            role="group"
            aria-label={`${row.title} 미리보기`}
            className="border-border bg-surface flex flex-col overflow-hidden rounded-[12px] border"
          >
            <div className="flex flex-wrap items-center gap-2 px-4 py-3">
              <p className="text-primary text-[12px] font-bold">
                {`${CIRCLED[index] ?? `${index + 1}.`} ${row.title}`}
              </p>
              <span className="text-secondary/70 text-[10px]">
                {`${row.tvingTitleId} · 시작 ${
                  startInput === null
                    ? `「${TVING_MESSAGES.afterPrevious}」 → ${start === null ? COWATCH_MESSAGES.none : episodeCode(start, false)}`
                    : start === null
                      ? COWATCH_MESSAGES.none
                      : episodeCode(start, false)
                }`}
              </span>
              <Pill tone="green">{`짝 ${row.pairs.length}`}</Pill>
              {row.titleMismatch ? (
                <Pill tone="red">{TVING_MESSAGES.titleMismatch}</Pill>
              ) : (
                <Pill tone="green">{TVING_MESSAGES.titleSame}</Pill>
              )}
              {row.inUseSkipped > 0 && (
                <Pill tone="gray">{`다른 작품이 씀 ${row.inUseSkipped}`}</Pill>
              )}
              <span className="ml-auto">
                <Pill tone={row.leftoverCount > 0 ? 'orange' : 'gray'}>
                  {`남는 회차 ${row.leftoverCount}`}
                </Pill>
              </span>
            </div>
            {row.pairs.length > 0 && (
              <p className="text-secondary px-4 pb-2 text-[11px]">
                {`${seasonRanges(ours)} ↔ ${row.title} ${formatRanges(theirs)}`}
              </p>
            )}
            <table aria-label={`${row.title} 짝`} className={TABLE.table}>
              <thead>
                <tr className={TABLE.headRow}>
                  {[
                    '통산',
                    '우리 회차',
                    'TVING 회차(대조용)',
                    'TVING 회차 코드',
                  ].map((label) => (
                    <th key={label} scope="col" className={TABLE.th}>
                      {label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {row.pairs.map((pair) => {
                  const ourEpisode = episodesById.get(pair.cowatchEpisodeId)
                  const theirEpisode = tvingEpisodes.get(pair.videoId)
                  return (
                    <tr key={pair.cowatchEpisodeId} className={TABLE.row}>
                      <td className={`${TABLE.td} font-bold`}>
                        {ourEpisode?.cumulativeNumber ?? '—'}
                      </td>
                      <td className={TABLE.td}>
                        {ourEpisode === undefined ? (
                          '—'
                        ) : (
                          <>
                            <span className="text-secondary/70 mr-1.5 text-[10px]">
                              {episodeCode(ourEpisode, false)}
                            </span>
                            {episodeTitle(ourEpisode)}
                          </>
                        )}
                      </td>
                      <td className={TABLE.td}>
                        {theirEpisode === undefined ? (
                          '—'
                        ) : (
                          <>
                            <span className="text-secondary/70 mr-1.5 text-[10px]">
                              {`${theirEpisode.number}화`}
                            </span>
                            {theirEpisode.title ?? ''}
                          </>
                        )}
                      </td>
                      <td className={`${TABLE.td} text-secondary`}>
                        {pair.videoId}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
            {row.leftoverCount > 0 && (
              <p className="text-orange-vivid px-4 py-[9px] text-[10px]">
                {`TVING 회차 ${row.leftoverCount}개가 남는다 — 빈 회차가 없어 끼우지 않는다. TMDB 작품·시작 회차가 맞는지 본다`}
              </p>
            )}
          </div>
        )
      })}

      {attachError !== null && (
        <Banner tone="error" role="alert" title={attachError} />
      )}
      <div className="flex flex-wrap items-center gap-2">
        <p className="text-secondary/70 mr-auto text-[10px]">
          {TVING_MESSAGES.attachGuide}
        </p>
        <button
          type="button"
          className={BUTTON.outline}
          disabled={writes.isWriting}
          onClick={onRepick}
        >
          {TVING_MESSAGES.repick}
        </button>
        <button
          type="button"
          className={BUTTON.dark}
          disabled={writes.isWriting || !isReady}
          onClick={() => writes.attachTving.mutate(inputs)}
        >
          {TVING_MESSAGES.attach}
        </button>
      </div>
    </section>
  )
}

/** 미리보기 실패(§3.11 실패 상태) — 슬러그 문구와 「다시 시도」. */
export function TvingPreviewError({
  error,
  onRetry,
}: {
  error: unknown
  onRetry: () => void
}) {
  return (
    <Banner tone="error" role="alert" title={describeFailure(error)}>
      <button type="button" className={BUTTON.small} onClick={onRetry}>
        {TVING_MESSAGES.retry}
      </button>
    </Banner>
  )
}
