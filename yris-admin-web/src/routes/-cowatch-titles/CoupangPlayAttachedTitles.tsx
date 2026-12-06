import { useId, useState } from 'react'
import { Dialog } from '@astryxdesign/core'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitle, OttTitle } from '@/schemas/cowatch-titles'
import {
  attachedCoupangPlayTitles,
  coupangPlayTitleUrl,
  detachCounts,
  episodeCode,
  insertedCount,
  shortUuid,
} from './display'
import { COUPANG_PLAY_MESSAGES } from './messages'
import { BUTTON, Pill, TABLE, TableCard } from './ui'
import type { TitleWrites } from './use-title-writes'

/** 떼기 확인의 위험 버튼 — 넷플릭스·TVING 떼기 창과 같은 모양. */
const DANGER_BUTTON = BUTTON.outlineMd.replace(
  'border-border bg-surface text-primary',
  'border-red-vivid bg-red-vivid text-on-accent',
)

/** 행의 「떼기」 — 글자색만 붉다. */
const DETACH_BUTTON = BUTTON.small.replace('text-primary', 'text-flag-text')

interface CoupangPlayAttachedTitlesProps {
  title: CowatchTitle
  writes: TitleWrites
  /** 「작품 더 붙이기」 — 입력칸을 연다. */
  onFindMore: () => void
  isReady: boolean
}

/**
 * 붙은 쿠팡플레이 작품 줄(TVING 붙은 작품 줄과 같은 꼴, cowatch-extension#66 계약서 §5.4) — 작품 ID
 * (`/titles?titleId=…` 링크)·시작 회차·남는 회차 수·「떼기」. 판 칸은 없다(더빙은 따로인 작품). 쿠팡플레이
 * 제목은 담지 않는다(NFR-3). 머리에 실패 칩과 「작품 더 붙이기」·「쿠팡플레이 다시 수집」을 둔다.
 */
export function CoupangPlayAttachedTitles({
  title,
  writes,
  onFindMore,
  isReady,
}: CoupangPlayAttachedTitlesProps) {
  const [detaching, setDetaching] = useState<OttTitle | null>(null)
  const attached = attachedCoupangPlayTitles(title)
  const status = title.ottStatus.find((row) => row.provider === 'COUPANG_PLAY')
  const failure = status?.lastError ?? null
  const episodesById = new Map(
    title.episodes.map((episode) => [episode.cowatchEpisodeId, episode]),
  )

  function startText(row: OttTitle) {
    if (row.startCowatchEpisodeId === null) {
      return `「${COUPANG_PLAY_MESSAGES.afterPrevious}」(비움)`
    }
    const episode = episodesById.get(row.startCowatchEpisodeId)
    return episode === undefined
      ? `「${COUPANG_PLAY_MESSAGES.afterPrevious}」(지운 회차)`
      : episodeCode(episode, false)
  }

  return (
    <>
      <TableCard
        label={COUPANG_PLAY_MESSAGES.attachedHead}
        head={
          <>
            <p className="text-primary text-[12px] font-bold">
              {COUPANG_PLAY_MESSAGES.attachedHead}
            </p>
            <Pill tone="gray">{String(attached.length)}</Pill>
            <span className="ml-auto flex flex-wrap items-center gap-2">
              {failure !== null && (
                <Pill tone="red">
                  {`쿠팡플레이 실패 · ${formatShortTimestamp(failure.at)}`}
                </Pill>
              )}
              {writes.refreshCoupangPlay.isPending && (
                <span role="status" className="text-secondary/70 text-[10px]">
                  쿠팡플레이에서 모으는 중
                </span>
              )}
              <button
                type="button"
                className={BUTTON.small}
                disabled={writes.isWriting || !isReady}
                onClick={onFindMore}
              >
                {COUPANG_PLAY_MESSAGES.findMore}
              </button>
              <button
                type="button"
                className={BUTTON.small}
                disabled={writes.isWriting || !isReady}
                onClick={() => writes.refreshCoupangPlay.mutate(undefined)}
              >
                {COUPANG_PLAY_MESSAGES.refresh}
              </button>
            </span>
          </>
        }
      >
        <table
          aria-label={COUPANG_PLAY_MESSAGES.attachedHead}
          className={TABLE.table}
        >
          <thead>
            <tr className={TABLE.headRow}>
              {['순서', '작품 ID', '시작 회차', '남는 회차'].map((label) => (
                <th key={label} scope="col" className={TABLE.th}>
                  {label}
                </th>
              ))}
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
                    href={coupangPlayTitleUrl(row.titleId)}
                    target="_blank"
                    rel="noopener noreferrer"
                    title={row.titleId}
                    className="text-brand-coral font-bold"
                  >
                    {`titleId=${shortUuid(row.titleId)}…`}
                  </a>
                </td>
                <td className={TABLE.td}>{startText(row)}</td>
                <td className={TABLE.td}>{row.leftoverVideoIds.length}</td>
                <td className={TABLE.td}>
                  <button
                    type="button"
                    aria-label={`쿠팡플레이 ${row.titleId} 떼기`}
                    className={DETACH_BUTTON}
                    disabled={writes.isWriting}
                    onClick={() => setDetaching(row)}
                  >
                    {COUPANG_PLAY_MESSAGES.detach}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </TableCard>

      {detaching !== null && (
        <CoupangPlayDetachDialog
          attached={detaching}
          title={title}
          isSubmitting={writes.detachCoupangPlay.isPending}
          onClose={() => setDetaching(null)}
          onConfirm={() => {
            const coupangPlayTitleId = detaching.titleId
            setDetaching(null)
            writes.detachCoupangPlay.mutate(coupangPlayTitleId)
          }}
        />
      )}
    </>
  )
}

/**
 * 쿠팡플레이 작품 떼기 확인 — 그 작품이 출처인 링크 줄(자동·직접·사라짐)을 모두 지운다. 러닝타임·우리
 * 회차 연결·다른 작품 링크는 그대로다.
 */
function CoupangPlayDetachDialog({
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
  const counts = detachCounts(title.episodes, 'COUPANG_PLAY', attached.titleId)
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
          이 쿠팡플레이 작품을 뗄까요?
        </h2>
        <p className="text-secondary text-[11px]">
          {`쿠팡플레이 ${attached.titleId}`}
        </p>
        <ul className="bg-muted/50 text-primary flex flex-col gap-2 rounded-[10px] p-[14px] text-[12px]">
          <li>
            {`· 링크 ${total}개(자동 ${counts.auto}·직접 ${counts.manual}${counts.gone > 0 ? `·사라짐 ${counts.gone}` : ''})를 지워요`}
          </li>
          <li>· 이 작품은 「쿠팡플레이 다시 수집」 대상에서 빠진다</li>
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
            {COUPANG_PLAY_MESSAGES.detach}
          </button>
        </div>
      </div>
    </Dialog>
  )
}

/** 붙은 작품 요약 칩(입력 중 머리 줄) — 「쿠팡플레이 84b84af0 · 23화 끼움」. */
export function CoupangPlayAttachedPills({ title }: { title: CowatchTitle }) {
  const attached = attachedCoupangPlayTitles(title)
  if (attached.length === 0) return null
  return (
    <ul
      aria-label="붙은 쿠팡플레이 작품 요약"
      className="flex flex-wrap gap-1.5"
    >
      {attached.map((row) => {
        const inserted = insertedCount(
          title.episodes,
          'COUPANG_PLAY',
          row.titleId,
        )
        return (
          <li key={row.titleId}>
            <Pill tone="green">
              {`쿠팡플레이 ${shortUuid(row.titleId)} · ${inserted}화 끼움`}
            </Pill>
          </li>
        )
      })}
    </ul>
  )
}
