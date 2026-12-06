import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import { providerLabel } from '@/lib/cowatch-links'
import { formatShortTimestamp, formatTimestamp } from '@/lib/format-timestamp'
import type { CowatchHistoryRow } from '@/schemas/cowatch-titles'
import { detailSummary, failedDetailLine } from './display'
import { actionLabel } from './messages'
import { Pill, TABLE } from './ui'
import type { PillTone } from './ui'

/** 시안 230.5 표 머리 — 칸 너비(px)까지 시안 값이다. */
const COLUMNS: { header: string; width: number }[] = [
  { header: '시각', width: 130 },
  { header: '수행자', width: 110 },
  { header: '작품', width: 220 },
  { header: '한 일', width: 140 },
  { header: '내용', width: 494 },
]

/** 시안 230.5 한 일 알약 색 — 삭제는 빨강, 공개 전환은 코랄, 나머지는 회색. 실패 줄은 한 일과 상관없이 빨강. */
const ACTION_TONES: Record<string, PillTone> = {
  'cowatch_title.delete': 'red',
  'cowatch_title.publish': 'coral',
  'cowatch_title.unpublish': 'coral',
}

/**
 * 칸 여백만 — `TABLE.td`는 글자 11 · text-primary를 함께 싣는데, 이 표는 칸마다 글자 크기·색이 달라
 * (시각 11 회색 · 작품·내용 12) 같은 속성 유틸리티 둘이 겹치지 않게 여백만 따로 둔다.
 */
const CELL = 'px-3 py-3'

/** OTT를 가리는 한 일 — 링크 직접 넣기·떼기는 `detail.provider`로 OTT를 단다(SPEC-FDH-409-admin §3.5). */
const PROVIDER_ACTIONS = ['cowatch_title.link_set', 'cowatch_title.link_clear']

/** 그 줄의 OTT — `provider`가 없는 옛 줄은 넷플릭스로 그린다(W25). OTT를 가리지 않는 한 일이면 null. */
function providerOf(row: CowatchHistoryRow): string | null {
  if (!PROVIDER_ACTIONS.includes(row.action)) return null
  const provider = row.detail?.provider
  return providerLabel(typeof provider === 'string' ? provider : 'NETFLIX')
}

/**
 * 시안의 회색 한 일 알약은 글자가 #3d3d3d(text-primary)다 — 공용 `Pill tone="gray"`는 수행자 알약의
 * #6b6b6b(text-secondary)라 여기서만 글자색을 바꾼 같은 모양을 쓴다.
 */
const ACTION_PILL_GRAY =
  'bg-muted text-primary inline-flex items-center rounded-full px-[9px] py-[3px] text-[10px] leading-[15px] font-bold whitespace-nowrap'

/**
 * 변경 이력 표(시안 230.5 works-table) — 서버 순서(최신순) 그대로. 수행자·한 일은 알약이다.
 * 실패 줄은 한 일 알약이 빨강이고 내용 칸에 「실패」 칩과 단계·사유를 적는다. 그 밖의 내용 칸은
 * `detail`의 키·값 한 줄 요약에 원형 JSON 펼치기를 단다(web §3.5 — 시안의 문장형 내용·넷플릭스
 * 작품명은 이력 응답에 없다, §3.7).
 */
export function HistoryTable({ rows }: { rows: CowatchHistoryRow[] }) {
  return (
    <table
      aria-label="같이보기 변경 이력"
      className={`${TABLE.table} table-fixed`}
    >
      <colgroup>
        {COLUMNS.map((column) => (
          <col key={column.header} style={{ width: column.width }} />
        ))}
      </colgroup>
      <thead>
        <tr className={TABLE.headRow}>
          {COLUMNS.map((column) => (
            <th key={column.header} scope="col" className={TABLE.th}>
              {column.header}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <HistoryRow key={row.id} row={row} />
        ))}
      </tbody>
    </table>
  )
}

function HistoryRow({ row }: { row: CowatchHistoryRow }) {
  const failed = failedDetailLine(row.detail)
  const provider = providerOf(row)
  const tone: PillTone | undefined =
    failed !== null ? 'red' : ACTION_TONES[row.action]

  return (
    <tr className={TABLE.row}>
      <td
        className={`${CELL} text-secondary/70 text-[11px]`}
        title={formatTimestamp(row.createdAt)}
      >
        {formatShortTimestamp(row.createdAt)}
      </td>
      <td className={CELL}>
        <Pill tone="gray">{row.actorName}</Pill>
      </td>
      <td className={`${CELL} text-primary text-[12px] font-medium`}>
        {row.cowatchTitleId === null ? (
          row.targetLabel
        ) : (
          <Link
            to="/cowatch/titles/$cowatchTitleId"
            params={{ cowatchTitleId: String(row.cowatchTitleId) }}
            search={{ step: 1 }}
            className="hover:underline"
          >
            {row.targetLabel}
          </Link>
        )}
      </td>
      <td className={CELL}>
        <span className="flex flex-wrap items-center gap-1">
          {tone === undefined ? (
            <span className={ACTION_PILL_GRAY}>{actionLabel(row.action)}</span>
          ) : (
            <Pill tone={tone}>{actionLabel(row.action)}</Pill>
          )}
          {provider !== null && <Pill tone="gray">{provider}</Pill>}
        </span>
      </td>
      <td className={`${CELL} text-primary text-[12px]`}>
        {failed !== null ? (
          <span className="flex flex-wrap items-center gap-2">
            <Pill tone="red">실패</Pill>
            <span>{failed}</span>
          </span>
        ) : (
          <DetailCell detail={row.detail} />
        )}
      </td>
    </tr>
  )
}

/** 내용 칸 — 한 줄 요약 옆 「펼치기」가 원형 JSON을 아래에 편다. */
function DetailCell({ detail }: { detail: Record<string, unknown> | null }) {
  const [open, setOpen] = useState(false)

  if (detail === null) {
    return <span className="text-secondary/70">{detailSummary(detail)}</span>
  }
  return (
    <div className="flex flex-col gap-2">
      <p className="flex items-baseline gap-2">
        <span className="min-w-0 break-words">{detailSummary(detail)}</span>
        <button
          type="button"
          aria-expanded={open}
          onClick={() => setOpen((value) => !value)}
          className="text-secondary/70 shrink-0 cursor-pointer text-[10px] font-bold hover:underline"
        >
          {open ? '접기' : '펼치기'}
        </button>
      </p>
      {open && (
        <pre className="bg-muted/50 text-primary overflow-x-auto rounded-[8px] px-3 py-2 text-[11px]">
          {JSON.stringify(detail, null, 2)}
        </pre>
      )}
    </div>
  )
}
