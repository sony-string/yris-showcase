import { Fragment, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { CowatchTitleRow } from '@/schemas/cowatch-titles'
import { attachedOttStatus, isMovie, relativeTime, titleName } from './display'
import type { OttTab } from './display'
import { COWATCH_MESSAGES, REFRESH_CHIPS, REFRESH_MESSAGES } from './messages'
import { outcomeLine } from './refresh-flow'
import type {
  OttOutcome,
  RefreshDetailRow,
  RefreshOutcome,
} from './refresh-flow'
import { BUTTON, Pill, TABLE } from './ui'
import type { PillTone } from './ui'
import { useAutoRefreshWrite } from './use-auto-refresh'
import type { RefreshStage } from './use-refresh-run'

/**
 * 정기 갱신 표(SPEC-FDH-230-web §3.5 정기 갱신, 시안 230.7B~7E) — 왼쪽은 대상 작품, 오른쪽은 작품별
 * 결과 칸이다. 「완료」 행에 「자세히」 표 행이 있으면 펼쳐 TMDB 제목과 넷플릭스 제목을 나란히 본다
 * (SD-19 당겨짐을 사람이 확인하는 자리).
 */

/** 도는 작품의 단계 문구(§3.4). */
export function stageText(stage: RefreshStage | null, found: number | null) {
  switch (stage) {
    case 'tmdb':
      return REFRESH_MESSAGES.stageTmdb
    case 'netflix':
      return `넷플릭스 수집 중 · 회차 ${found ?? 0}개 찾음`
    case 'tving':
      return REFRESH_MESSAGES.stageTving
    case 'coupang-play':
      return REFRESH_MESSAGES.stageCoupangPlay
    case 'upload':
      return REFRESH_MESSAGES.stageUpload
    default:
      return ''
  }
}

interface RefreshBoardProps {
  rows: CowatchTitleRow[]
  outcomes: Record<number, RefreshOutcome>
  /** 지금 도는 작품. 없으면 null. */
  currentId: number | null
  stage: RefreshStage | null
  /** 확장 `progress.found`(다시 수집 자리). */
  found: number | null
  /** 도는 동안은 「빼기」를 끈다. */
  canRemove: boolean
  onRemoved: (cowatchTitleId: number) => void
}

export function RefreshBoard({
  rows,
  outcomes,
  currentId,
  stage,
  found,
  canRemove,
  onRemoved,
}: RefreshBoardProps) {
  return (
    <div className="border-border bg-surface overflow-hidden rounded-[12px] border">
      <table
        aria-label={REFRESH_MESSAGES.targetsHead}
        className={`${TABLE.table} table-fixed`}
      >
        <colgroup>
          <col style={{ width: 440 }} />
          <col />
        </colgroup>
        <thead>
          <tr className={TABLE.headRow}>
            <th
              scope="col"
              className="border-border border-r px-5 py-[13px] text-left"
            >
              <span className="flex items-center justify-between gap-3">
                <span className="text-primary text-[11px] font-bold">
                  {`${REFRESH_MESSAGES.targetsHead} · ${rows.length}작품`}
                </span>
                <span className="text-secondary/70 text-[10px] font-normal">
                  {REFRESH_MESSAGES.targetsNote}
                </span>
              </span>
            </th>
            <th scope="col" className="px-5 py-[13px] text-left">
              <span className="flex items-center justify-between gap-3">
                <span className="text-primary text-[11px] font-bold">
                  {REFRESH_MESSAGES.resultsHead}
                </span>
                <span className="text-secondary/70 text-[10px] font-normal">
                  {REFRESH_MESSAGES.resultsNote}
                </span>
              </span>
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <RefreshRow
              key={row.cowatchTitleId}
              row={row}
              outcome={outcomes[row.cowatchTitleId]}
              isCurrent={row.cowatchTitleId === currentId}
              stage={stage}
              found={found}
              canRemove={canRemove}
              onRemoved={onRemoved}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}

interface RefreshRowProps {
  row: CowatchTitleRow
  outcome: RefreshOutcome | undefined
  isCurrent: boolean
  stage: RefreshStage | null
  found: number | null
  canRemove: boolean
  onRemoved: (cowatchTitleId: number) => void
}

function RefreshRow({
  row,
  outcome,
  isCurrent,
  stage,
  found,
  canRemove,
  onRemoved,
}: RefreshRowProps) {
  const [isOpen, setIsOpen] = useState(false)
  const name = titleName(row)
  const remove = useAutoRefreshWrite(row.cowatchTitleId, {
    onSuccess: () => onRemoved(row.cowatchTitleId),
  })
  // 끝난 작품은 마지막 응답 `result`로 그린다.
  const result =
    outcome !== undefined && 'result' in outcome ? outcome.result : null
  const published = result?.published ?? row.published
  const lastCollectedAt = result?.lastCollectedAt ?? row.lastCollectedAt
  const status = result ?? row
  // 실패는 TMDB(옛 `lastError`)와 붙은 OTT 상태 행 둘 다 본다(SD-14).
  const failed =
    status.lastError !== null ||
    attachedOttStatus(status).some((ott) => ott.lastError !== null)
  const netflixCount = result?.netflixTitles.length ?? row.netflixTitleCount
  const tvingCount =
    status.ottStatus.find((ott) => ott.provider === 'TVING')?.titleCount ?? 0
  const coupangPlayCount =
    status.ottStatus.find((ott) => ott.provider === 'COUPANG_PLAY')
      ?.titleCount ?? 0
  const details =
    outcome !== undefined &&
    'details' in outcome &&
    outcome.kind !== 'unchanged' &&
    outcome.details.length > 0
      ? outcome
      : null

  return (
    <Fragment>
      <tr
        className={`border-border border-t align-middle ${
          isCurrent ? 'bg-muted/40' : ''
        }`}
      >
        <td className="border-border border-r px-5 py-3">
          <div className="flex items-center gap-3">
            <span
              aria-hidden
              className="bg-muted h-11 w-8 shrink-0 rounded-[6px]"
            />
            <div className="flex min-w-0 flex-1 flex-col gap-1">
              <p className="text-primary flex flex-wrap items-center gap-1.5 text-[12px] font-bold">
                <span>{name}</span>
                {isMovie(row) && (
                  <Pill tone="blue">{COWATCH_MESSAGES.movie}</Pill>
                )}
              </p>
              <p className="text-secondary/70 text-[10px]">
                {`넷플릭스 ${netflixCount}${tvingCount > 0 ? ` · TVING ${tvingCount}` : ''}${coupangPlayCount > 0 ? ` · 쿠팡플레이 ${coupangPlayCount}` : ''} · ${published ? '공개 중' : '비공개'} · 마지막 수집 `}
                <span title={formatTimestamp(lastCollectedAt)}>
                  {relativeTime(lastCollectedAt)}
                </span>
                {failed && ' · 실패'}
              </p>
              {remove.errorText !== null && (
                <p role="alert" className="text-red-vivid text-[10px]">
                  {remove.errorText}
                </p>
              )}
            </div>
            <button
              type="button"
              className={BUTTON.small}
              aria-label={`${name} ${REFRESH_MESSAGES.remove}`}
              disabled={!canRemove || remove.mutation.isPending}
              onClick={() => remove.mutation.mutate(false)}
            >
              {REFRESH_MESSAGES.remove}
            </button>
          </div>
        </td>
        <td className="px-5 py-3">
          <div className="flex items-start gap-3">
            <div className="flex min-w-0 flex-1 flex-col gap-1.5">
              <ResultChips
                outcome={outcome}
                isCurrent={isCurrent}
                stage={stage}
                found={found}
              />
              <ResultLine row={row} outcome={outcome} />
            </div>
            {details !== null && (
              <button
                type="button"
                aria-expanded={isOpen}
                aria-label={`${name} ${REFRESH_MESSAGES.detailToggle}`}
                className="text-secondary shrink-0 text-[10px] font-bold"
                onClick={() => setIsOpen((open) => !open)}
              >
                {`${REFRESH_MESSAGES.detailToggle} ${isOpen ? '⌃' : '⌄'}`}
              </button>
            )}
          </div>
        </td>
      </tr>
      {details !== null && isOpen && (
        <tr>
          <td colSpan={2} className="px-5 pb-4">
            <DetailTable
              name={name}
              cowatchTitleId={row.cowatchTitleId}
              rows={details.details}
              linked={details.detailLinked}
              missing={details.missingLinks}
              hasTving={details.tving !== null}
              hasCoupangPlay={details.coupangPlay !== null}
            />
          </td>
        </tr>
      )}
    </Fragment>
  )
}

/** 늘어난 수 칩 — 0이면 회색, 늘었으면 초록(시안 7D). */
function CountPill({ label, value }: { label: string; value: number }) {
  return <Pill tone={value > 0 ? 'green' : 'gray'}>{`${label} +${value}`}</Pill>
}

/**
 * OTT 칩(SPEC-FDH-409-admin §3.11 · Figma 409.A4A) — 「넷플릭스 새 링크 0」·「TVING 새 링크 1」, 실패면
 * 「넷플릭스 실패」. 붙은 작품이 없는 OTT(null)는 칩이 없다.
 */
function OttPill({ name, outcome }: { name: string; outcome: OttOutcome }) {
  if (outcome === null) return null
  if (outcome.kind === 'failed') {
    return <Pill tone="red">{`${name} 실패`}</Pill>
  }
  return (
    <Pill tone={outcome.newLinks > 0 ? 'green' : 'gray'}>
      {`${name} 새 링크 ${outcome.newLinks}`}
    </Pill>
  )
}

const OUTCOME_CHIPS: Record<
  RefreshOutcome['kind'],
  { label: string; tone: PillTone }
> = {
  done: { label: REFRESH_CHIPS.done, tone: 'green' },
  unchanged: { label: REFRESH_CHIPS.unchanged, tone: 'gray' },
  conflict: { label: REFRESH_CHIPS.conflict, tone: 'orange' },
  'tmdb-failed': { label: REFRESH_CHIPS.failed, tone: 'red' },
  'ott-failed': { label: REFRESH_CHIPS.failed, tone: 'red' },
}

function ResultChips({
  outcome,
  isCurrent,
  stage,
  found,
}: {
  outcome: RefreshOutcome | undefined
  isCurrent: boolean
  stage: RefreshStage | null
  found: number | null
}) {
  if (outcome === undefined) {
    if (isCurrent) {
      return (
        <p className="flex flex-wrap items-center gap-2">
          <Pill tone="blue">{REFRESH_CHIPS.running}</Pill>
          <span className="text-blue-vivid text-[10px] font-bold">
            {stageText(stage, found)}
          </span>
        </p>
      )
    }
    return (
      <p className="flex flex-wrap items-center gap-2">
        <Pill tone="gray">{REFRESH_CHIPS.waiting}</Pill>
        <span className="text-secondary/50 text-[11px]">—</span>
      </p>
    )
  }
  const chip = OUTCOME_CHIPS[outcome.kind]
  return (
    <p className="flex flex-wrap items-center gap-1.5">
      <Pill tone={chip.tone}>{chip.label}</Pill>
      {'added' in outcome && (
        <>
          <CountPill label="회차" value={outcome.added} />
          <OttPill name="넷플릭스" outcome={outcome.netflix} />
          <OttPill name="TVING" outcome={outcome.tving} />
          <OttPill name="쿠팡플레이" outcome={outcome.coupangPlay} />
        </>
      )}
    </p>
  )
}

/** 실패한 첫 OTT의 ② 탭 — 넷플릭스 → TVING → 쿠팡플레이 순. 넷플릭스면 탭 값 없음(기본). */
function failedOttTab(
  outcome: Extract<RefreshOutcome, { added: number }>,
): 'tving' | 'coupang-play' | undefined {
  if (outcome.netflix?.kind === 'failed') return undefined
  if (outcome.tving?.kind === 'failed') return 'tving'
  if (outcome.coupangPlay?.kind === 'failed') return 'coupang-play'
  return undefined
}

/** 결과 칸 아래 줄 — 링크 없는 회차(완료)·확인 필요·실패 사유와 작품 화면 링크(§3.4). */
function ResultLine({
  row,
  outcome,
}: {
  row: CowatchTitleRow
  outcome: RefreshOutcome | undefined
}) {
  if (outcome === undefined) return null
  if (outcome.kind === 'done' || outcome.kind === 'unchanged') {
    return outcome.kind === 'done' && outcome.missingLinks > 0 ? (
      <p className="text-orange-vivid text-[10px]">
        {`링크 없는 회차 ${outcome.missingLinks} — 넷플릭스에 아직 없음`}
      </p>
    ) : null
  }
  const line = outcomeLine(outcome)
  if (line === null) return null
  const isConflict = outcome.kind === 'conflict'
  return (
    <p
      className={`flex flex-wrap items-center gap-x-2 text-[10px] ${
        isConflict ? 'text-orange-vivid' : 'text-red-vivid'
      }`}
    >
      <span>{line}</span>
      <TitleLink
        cowatchTitleId={row.cowatchTitleId}
        step={outcome.kind === 'ott-failed' ? 2 : 1}
        ott={outcome.kind === 'ott-failed' ? failedOttTab(outcome) : undefined}
        label={
          isConflict
            ? REFRESH_MESSAGES.conflictLink
            : REFRESH_MESSAGES.titleLink
        }
      />
    </p>
  )
}

function TitleLink({
  cowatchTitleId,
  step,
  ott,
  label,
}: {
  cowatchTitleId: number
  step: 1 | 2
  /** ② 탭 — 실패한 OTT 탭으로 연다(§3.11 실패 이동). */
  ott?: OttTab
  label: string
}) {
  return (
    <Link
      to="/cowatch/titles/$cowatchTitleId"
      params={{ cowatchTitleId: String(cowatchTitleId) }}
      search={ott === undefined ? { step } : { step, ott }}
      className="text-brand-coral font-bold"
    >
      {label}
      <span aria-hidden> →</span>
    </Link>
  )
}

/** 「자세히」 표(시안 7E) — 새로 끼운 링크와 링크 없는 회차를 제목과 나란히 본다. */
function DetailTable({
  name,
  cowatchTitleId,
  rows,
  linked,
  missing,
  hasTving,
  hasCoupangPlay,
}: {
  name: string
  cowatchTitleId: number
  rows: RefreshDetailRow[]
  linked: number
  missing: number
  /** TVING 단계가 돈 작품 — TVING 제목·링크 칸을 더한다. */
  hasTving: boolean
  /** 쿠팡플레이 단계가 돈 작품 — 쿠팡플레이 제목·링크 칸을 더한다. */
  hasCoupangPlay: boolean
}) {
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <p className="text-primary text-[11px] font-bold">
          {`새로 끼운 링크 ${linked} · 링크 없는 회차 ${missing}`}
        </p>
        <p className="text-secondary text-[11px]">
          {REFRESH_MESSAGES.detailGuide}
        </p>
        <span className="ml-auto text-[11px]">
          <TitleLink
            cowatchTitleId={cowatchTitleId}
            step={2}
            label={REFRESH_MESSAGES.titleLink}
          />
        </span>
      </div>
      <div className="border-border overflow-hidden rounded-[10px] border">
        <table aria-label={`${name} 자세히`} className={TABLE.table}>
          <thead>
            <tr className={TABLE.headRow}>
              <th scope="col" className={TABLE.th}>
                통산
              </th>
              <th scope="col" className={TABLE.th}>
                시즌·화
              </th>
              <th scope="col" className={TABLE.th}>
                TMDB 제목
              </th>
              <th scope="col" className={TABLE.th}>
                넷플릭스 제목
              </th>
              <th scope="col" className={TABLE.th}>
                링크
              </th>
              {hasTving && (
                <>
                  <th scope="col" className={TABLE.th}>
                    TVING 제목
                  </th>
                  <th scope="col" className={TABLE.th}>
                    TVING 링크
                  </th>
                </>
              )}
              {hasCoupangPlay && (
                <>
                  <th scope="col" className={TABLE.th}>
                    쿠팡플레이 제목
                  </th>
                  <th scope="col" className={TABLE.th}>
                    쿠팡플레이 링크
                  </th>
                </>
              )}
            </tr>
          </thead>
          <tbody>
            {rows.map((detail) => (
              <tr key={detail.cumulativeNumber} className={TABLE.row}>
                <td className={TABLE.td}>{detail.cumulativeNumber}</td>
                <td className={TABLE.td}>{detail.code}</td>
                <td className={TABLE.td}>{detail.tmdbTitle}</td>
                <td className={TABLE.td}>
                  {detail.netflixTitle ?? (
                    <span className="text-secondary/50">—</span>
                  )}
                </td>
                <td className={TABLE.td}>
                  {detail.linkLabel === null ? (
                    <Pill tone="orange">{REFRESH_MESSAGES.emptyLink}</Pill>
                  ) : (
                    <Pill tone="green">{detail.linkLabel}</Pill>
                  )}
                </td>
                {hasTving && (
                  <>
                    <td className={TABLE.td}>
                      {detail.tvingTitle ?? (
                        <span className="text-secondary/50">—</span>
                      )}
                    </td>
                    <td className={TABLE.td}>
                      {detail.tvingLinkLabel === null ? (
                        <Pill tone="orange">{REFRESH_MESSAGES.emptyLink}</Pill>
                      ) : (
                        <Pill tone="green">{detail.tvingLinkLabel}</Pill>
                      )}
                    </td>
                  </>
                )}
                {hasCoupangPlay && (
                  <>
                    <td className={TABLE.td}>
                      {detail.coupangPlayTitle ?? (
                        <span className="text-secondary/50">—</span>
                      )}
                    </td>
                    <td className={TABLE.td}>
                      {detail.coupangPlayLinkLabel === null ? (
                        <Pill tone="orange">{REFRESH_MESSAGES.emptyLink}</Pill>
                      ) : (
                        <Pill tone="green">{detail.coupangPlayLinkLabel}</Pill>
                      )}
                    </td>
                  </>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}
