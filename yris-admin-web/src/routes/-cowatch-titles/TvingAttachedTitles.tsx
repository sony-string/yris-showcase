import { useId, useState } from 'react'
import { Dialog } from '@astryxdesign/core'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitle, OttTitle } from '@/schemas/cowatch-titles'
import {
  attachedTvingTitles,
  detachCounts,
  episodeCode,
  insertedCount,
  tvingTitleUrl,
} from './display'
import { TVING_MESSAGES, versionLabel } from './messages'
import { BUTTON, Pill, TABLE, TableCard } from './ui'
import type { TitleWrites } from './use-title-writes'

/** 떼기 확인의 위험 버튼 — 넷플릭스 떼기 창과 같은 모양. */
const DANGER_BUTTON = BUTTON.outlineMd.replace(
  'border-border bg-surface text-primary',
  'border-red-vivid bg-red-vivid text-on-accent',
)

/** 행의 「떼기」 — 글자색만 붉다(Figma 409.A2E). */
const DETACH_BUTTON = BUTTON.small.replace('text-primary', 'text-flag-text')

interface TvingAttachedTitlesProps {
  title: CowatchTitle
  writes: TitleWrites
  /** 「작품 더 찾기」 — 검색칸을 연다. */
  onFindMore: () => void
  isReady: boolean
}

/**
 * 붙은 TVING 작품 줄(SPEC-FDH-409-admin §3.11 · Figma 409.A2E~A2G) — 코드(`/contents/P…` 링크)·판·시작
 * 회차·남는 회차 수·「떼기」. TVING 제목은 담지 않는다(NFR-3). 머리에 TVING 실패 칩과 「작품 더 찾기」·
 * 「TVING 다시 수집」을 둔다.
 */
export function TvingAttachedTitles({
  title,
  writes,
  onFindMore,
  isReady,
}: TvingAttachedTitlesProps) {
  const [detaching, setDetaching] = useState<OttTitle | null>(null)
  const attached = attachedTvingTitles(title)
  const status = title.ottStatus.find((row) => row.provider === 'TVING')
  const failure = status?.lastError ?? null
  const episodesById = new Map(
    title.episodes.map((episode) => [episode.cowatchEpisodeId, episode]),
  )

  function startText(row: OttTitle) {
    if (row.startCowatchEpisodeId === null) {
      return `「${TVING_MESSAGES.afterPrevious}」(비움)`
    }
    const episode = episodesById.get(row.startCowatchEpisodeId)
    return episode === undefined
      ? `「${TVING_MESSAGES.afterPrevious}」(지운 회차)`
      : episodeCode(episode, false)
  }

  return (
    <>
      <TableCard
        label={TVING_MESSAGES.attachedHead}
        head={
          <>
            <p className="text-primary text-[12px] font-bold">
              {TVING_MESSAGES.attachedHead}
            </p>
            <Pill tone="gray">{String(attached.length)}</Pill>
            <Pill tone="blue">
              {versionLabel(attached[0]?.version ?? null)}
            </Pill>
            <span className="ml-auto flex flex-wrap items-center gap-2">
              {failure !== null && (
                <Pill tone="red">
                  {`TVING 실패 · ${formatShortTimestamp(failure.at)}`}
                </Pill>
              )}
              {writes.refreshTving.isPending && (
                <span role="status" className="text-secondary/70 text-[10px]">
                  TVING에서 모으는 중
                </span>
              )}
              <button
                type="button"
                className={BUTTON.small}
                disabled={writes.isWriting || !isReady}
                onClick={onFindMore}
              >
                {TVING_MESSAGES.findMore}
              </button>
              <button
                type="button"
                className={BUTTON.small}
                disabled={writes.isWriting || !isReady}
                onClick={() => writes.refreshTving.mutate(undefined)}
              >
                {TVING_MESSAGES.refresh}
              </button>
            </span>
          </>
        }
      >
        <table aria-label={TVING_MESSAGES.attachedHead} className={TABLE.table}>
          <thead>
            <tr className={TABLE.headRow}>
              {['순서', '작품 코드', '판', '시작 회차', '남는 회차'].map(
                (label) => (
                  <th key={label} scope="col" className={TABLE.th}>
                    {label}
                  </th>
                ),
              )}
              <th scope="col" className={TABLE.th}>
                <span className="sr-only">떼기</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {attached.map((row, index) => (
              <tr key={row.titleId} className={TABLE.row}>
                <td className={TABLE.td}>{index + 1}</td>
                <td className={TABLE.td}>
                  <a
                    href={tvingTitleUrl(row.titleId)}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="text-brand-coral font-bold"
                  >
                    {`/contents/${row.titleId}`}
                  </a>
                </td>
                <td className={TABLE.td}>{versionLabel(row.version)}</td>
                <td className={TABLE.td}>{startText(row)}</td>
                <td className={TABLE.td}>{row.leftoverVideoIds.length}</td>
                <td className={TABLE.td}>
                  <button
                    type="button"
                    aria-label={`TVING ${row.titleId} 떼기`}
                    className={DETACH_BUTTON}
                    disabled={writes.isWriting}
                    onClick={() => setDetaching(row)}
                  >
                    {TVING_MESSAGES.detach}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </TableCard>

      {detaching !== null && (
        <TvingDetachDialog
          attached={detaching}
          title={title}
          isSubmitting={writes.detachTving.isPending}
          onClose={() => setDetaching(null)}
          onConfirm={() => {
            const tvingTitleId = detaching.titleId
            setDetaching(null)
            writes.detachTving.mutate(tvingTitleId)
          }}
        />
      )}
    </>
  )
}

/**
 * TVING 작품 떼기 확인(W11) — 그 작품이 출처인 링크 줄(자동·직접·사라짐)을 모두 지운다. 러닝타임·우리
 * 회차 연결·다른 작품 링크는 그대로다(§3.2 T8).
 */
function TvingDetachDialog({
  attached,
  title,
  isSubmitting,
  onConfirm,
  onClose,
}: {
  attached: OttTitle
  title: CowatchTitle
  isSubmitting: boolean
  onConfirm: () => void
  onClose: () => void
}) {
  const counts = detachCounts(title.episodes, 'TVING', attached.titleId)
  const total = counts.cumulativeNumbers.length
  const headingId = useId()
  return (
    <Dialog
      isOpen
      width={520}
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <h2 id={headingId} className="text-primary text-[16px] font-bold">
          이 TVING 작품을 뗄까요?
        </h2>
        <p className="text-secondary text-[11px]">
          {`TVING ${attached.titleId} · ${versionLabel(attached.version)}`}
        </p>
        <ul className="bg-muted/50 text-primary flex flex-col gap-2 rounded-[10px] p-[14px] text-[12px]">
          <li>
            {`· 링크 ${total}개(자동 ${counts.auto}·직접 ${counts.manual}${counts.gone > 0 ? `·사라짐 ${counts.gone}` : ''})를 지워요`}
          </li>
          <li>· 이 작품은 「TVING 다시 수집」 대상에서 빠진다</li>
          <li>· 러닝타임 · 우리 회차 연결 · 다른 작품의 링크는 그대로다</li>
        </ul>
        <div className="flex justify-end gap-2">
          <button type="button" className={BUTTON.outlineMd} onClick={onClose}>
            취소
          </button>
          <button
            type="button"
            className={DANGER_BUTTON}
            disabled={isSubmitting}
            onClick={onConfirm}
          >
            {TVING_MESSAGES.detach}
          </button>
        </div>
      </div>
    </Dialog>
  )
}

/** 붙은 작품 요약 칩(검색 중 머리 줄, Figma 409.A2A) — 「TVING P001336142 · 자막판 · 24화 끼움」. */
export function TvingAttachedPills({ title }: { title: CowatchTitle }) {
  const attached = attachedTvingTitles(title)
  if (attached.length === 0) return null
  return (
    <ul aria-label="붙은 TVING 작품 요약" className="flex flex-wrap gap-1.5">
      {attached.map((row) => {
        const inserted = insertedCount(title.episodes, 'TVING', row.titleId)
        return (
          <li key={row.titleId}>
            <Pill tone="green">
              {`TVING ${row.titleId} · ${versionLabel(row.version)} · ${inserted}화 끼움`}
            </Pill>
          </li>
        )
      })}
    </ul>
  )
}
