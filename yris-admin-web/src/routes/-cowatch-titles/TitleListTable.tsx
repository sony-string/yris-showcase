import { Link } from '@tanstack/react-router'
import { formatTimestamp } from '@/lib/format-timestamp'
import { providerLabel } from '@/lib/cowatch-links'
import type { CowatchTitleRow, OttStatus } from '@/schemas/cowatch-titles'
import { failureShort, isMovie, relativeTime, titleName } from './display'
import { COWATCH_MESSAGES, statusLabel } from './messages'
import { BUTTON, Pill, TABLE, Toggle } from './ui'
import type { PillTone } from './ui'
import { useAutoRefreshWrite } from './use-auto-refresh'

const STATUS_TONES: Record<string, PillTone> = {
  OK: 'green',
  INCOMPLETE: 'orange',
  FAILED: 'red',
}

/**
 * 시안 230.0·230.7A 표 머리 — 칸 순서는 시안 값이고, 「정기 갱신」 칸이 늘어 너비는 시안 230.0에서
 * 조금씩 줄였다. 마지막 이동 칸은 머리 글자가 없다.
 */
const COLUMNS: { header: string; width: number }[] = [
  { header: '작품', width: 180 },
  // OTT마다 링크 칩 한 줄(SPEC-FDH-409-admin §3.11 · Figma 409.A3A) — 옛 「넷플릭스 작품」·「회차 링크」 칸.
  { header: 'OTT 링크', width: 204 },
  { header: '러닝타임', width: 92 },
  { header: '회차 연결', width: 92 },
  { header: '상태', width: 92 },
  { header: '공개', width: 80 },
  { header: '정기 갱신', width: 80 },
  { header: '마지막 수집', width: 112 },
  { header: '이동', width: 108 },
]

/**
 * 같이보기 작품 목록 표(SPEC-FDH-230-web §3.5 목록 · 시안 230.0).
 *
 * **행 전체를 누르게 만들지 않는다**(design-system.md §7). 이동은 마지막 칸의 버튼 하나다 —
 * 누락 작품은 「이어서 하기」, 그 밖은 「관리」이고 둘 다 ① 단계로 연다.
 * 모자란 분수(링크·러닝타임)는 주황 글자로 둔다. 영화 작품은 이름 옆에 「영화」 칩을 달고 회차 연결은
 * 「해당 없음」이다(SD-32).
 */
export function TitleListTable({ rows }: { rows: CowatchTitleRow[] }) {
  return (
    <table
      aria-label="같이보기 작품 목록"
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
              {column.header === '이동' ? (
                <span className="sr-only">이동</span>
              ) : (
                column.header
              )}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <TitleListRow key={row.cowatchTitleId} row={row} />
        ))}
      </tbody>
    </table>
  )
}

function Fraction({ value, total }: { value: number; total: number }) {
  return (
    <span className={value < total ? 'text-orange-vivid' : undefined}>
      {`${value} / ${total}`}
    </span>
  )
}

/**
 * OTT 링크 칩(§3.11) — OTT마다 「넷플릭스 24/47」, 붙은 작품이 없으면 「넷플릭스 없음」. `missing`이면
 * 「누락」, 실패가 있으면 「{OTT} 실패」를 옆에 단다. 안 붙은 OTT는 누락으로 세지 않는다(SD-14).
 */
function OttChips({
  ottStatus,
  total,
}: {
  ottStatus: OttStatus[]
  total: number
}) {
  return (
    <ul aria-label="OTT 링크" className="flex flex-col gap-1">
      {ottStatus.map((ott) => {
        const name = providerLabel(ott.provider)
        const isAttached = ott.titleCount > 0
        return (
          <li key={ott.provider} className="flex flex-wrap items-center gap-1">
            <Pill tone="gray">
              {isAttached
                ? `${name} ${ott.linkCount}/${total}`
                : `${name} ${COWATCH_MESSAGES.none}`}
            </Pill>
            {isAttached && ott.lastError !== null ? (
              <Pill tone="red">{`${name} 실패`}</Pill>
            ) : (
              isAttached &&
              ott.missing && <Pill tone="orange">{OTT_MISSING}</Pill>
            )}
          </li>
        )
      })}
    </ul>
  )
}

/** 붙은 OTT의 링크가 모자란다는 칩. */
const OTT_MISSING = '누락'

function TitleListRow({ row }: { row: CowatchTitleRow }) {
  const name = titleName(row)
  const movie = isMovie(row)
  const moveLabel = row.status === 'INCOMPLETE' ? '이어서 하기' : '관리'

  return (
    <tr className={TABLE.row}>
      <td className={`${TABLE.td} font-bold`}>
        {movie ? (
          <span className="flex flex-wrap items-center gap-1.5">
            <span>{name}</span>
            <Pill tone="blue">{COWATCH_MESSAGES.movie}</Pill>
          </span>
        ) : (
          name
        )}
      </td>
      <td className={TABLE.td}>
        <OttChips ottStatus={row.ottStatus} total={row.episodeCount} />
      </td>
      <td className={TABLE.td}>
        <Fraction value={row.runtimeCount} total={row.episodeCount} />
      </td>
      <td className={TABLE.td}>
        {movie ? (
          <Pill tone="gray">{COWATCH_MESSAGES.notApplicable}</Pill>
        ) : row.animeLink === null ? (
          <Pill tone="gray">미연결</Pill>
        ) : (
          `${row.animeLink.linkedCount} / ${row.episodeCount}`
        )}
      </td>
      <td className={TABLE.td}>
        <Pill tone={STATUS_TONES[row.status] ?? 'gray'}>
          {statusLabel(row.status)}
        </Pill>
      </td>
      <td className={TABLE.td}>
        <Pill tone={row.published ? 'coral' : 'gray'}>
          {row.published ? '공개 중' : '비공개'}
        </Pill>
      </td>
      <td className={TABLE.td}>
        <AutoRefreshCell row={row} name={name} />
      </td>
      <td className={TABLE.td}>
        <p title={formatTimestamp(row.lastCollectedAt)}>
          {row.lastError === null
            ? relativeTime(row.lastCollectedAt)
            : `${relativeTime(row.lastCollectedAt)} · 실패`}
        </p>
        {row.lastError !== null && (
          <p className="text-red-vivid">{failureShort(row.lastError.code)}</p>
        )}
        {/* OTT 실패는 상태 행마다 사유·시각을 따로 남긴다(SD-14). */}
        {row.ottStatus.map(
          (ott) =>
            ott.titleCount > 0 &&
            ott.lastError !== null && (
              <p
                key={ott.provider}
                className="text-red-vivid"
                title={formatTimestamp(ott.lastError.at)}
              >
                {`${providerLabel(ott.provider)} 실패 · ${relativeTime(ott.lastError.at)} · ${failureShort(ott.lastError.code)}`}
              </p>
            ),
        )}
      </td>
      <td className={TABLE.td}>
        <Link
          to="/cowatch/titles/$cowatchTitleId"
          params={{ cowatchTitleId: String(row.cowatchTitleId) }}
          search={{ step: 1 }}
          aria-label={`${name} ${moveLabel}`}
          className={BUTTON.small}
        >
          {moveLabel}
        </Link>
      </td>
    </tr>
  )
}

/**
 * 「정기 갱신」 칸(SD-40) — 누르면 반대 값을 보내고 응답으로 그린다. 보내는 동안 이 토글만 끄고,
 * 실패하면 원래 값 그대로 그 아래에 §3.4 문구를 보인다.
 */
function AutoRefreshCell({
  row,
  name,
}: {
  row: CowatchTitleRow
  name: string
}) {
  const { mutation, errorText } = useAutoRefreshWrite(row.cowatchTitleId)
  return (
    <>
      <Toggle
        label={`${name} 정기 갱신`}
        checked={row.autoRefresh}
        disabled={mutation.isPending}
        onChange={(next) => mutation.mutate(next)}
      />
      {errorText !== null && (
        <p role="alert" className="text-red-vivid mt-1 text-[10px]">
          {errorText}
        </p>
      )}
    </>
  )
}
