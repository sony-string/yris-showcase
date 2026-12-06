import { Tooltip } from '@astryxdesign/core'
import type { EpisodeSeasonCount } from '@/schemas/anime'

interface EpisodeCountChipsProps {
  /** 시즌 오름차순. 비어 있으면 회차 축이 없는 작품이라 아무것도 그리지 않는다. */
  seasons: EpisodeSeasonCount[]
}

interface Totals {
  registered: number
  generated: number
  published: number
  hidden: number
}

function totalsOf(seasons: EpisodeSeasonCount[]): Totals {
  return seasons.reduce<Totals>(
    (sum, season) => ({
      registered: sum.registered + season.registeredCount,
      generated: sum.generated + season.generatedCount,
      published: sum.published + season.publishedCount,
      hidden: sum.hidden + season.hiddenCount,
    }),
    { registered: 0, generated: 0, published: 0, hidden: 0 },
  )
}

function Chip({
  label,
  value,
  isLagging = false,
}: {
  label: string
  value: number
  isLagging?: boolean
}) {
  return (
    <span
      className={`inline-flex items-baseline gap-1 rounded border px-1.5 py-0.5 text-[11px] ${
        isLagging
          ? 'border-brand-coral-soft bg-brand-coral-tint text-brand-coral'
          : 'border-border bg-surface text-secondary'
      }`}
    >
      {label}
      <span
        className={`text-[12px] tabular-nums ${isLagging ? '' : 'text-primary'}`}
      >
        {value}
      </span>
    </span>
  )
}

/** 툴팁은 반전 색(어두운 바탕) 위라 강조를 밝은 코랄로 한다. */
function Cell({ value, isLagging }: { value: number; isLagging: boolean }) {
  return (
    <td
      className={`py-1 pl-3.5 text-right tabular-nums ${
        isLagging ? 'text-brand-coral-soft font-bold' : ''
      }`}
    >
      {value}
    </td>
  )
}

function SeasonTable({
  seasons,
  totals,
}: {
  seasons: EpisodeSeasonCount[]
  totals: Totals
}) {
  return (
    <table className="text-[12px]">
      <thead>
        <tr className="text-[11px] opacity-70">
          <th scope="col">
            <span className="sr-only">시즌</span>
          </th>
          {['등록', '생성', '게시', '숨김'].map((label) => (
            <th
              key={label}
              scope="col"
              className="pl-3.5 text-right font-normal"
            >
              {label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {seasons.map((season) => (
          <tr key={season.season ?? 'unknown'}>
            <th scope="row" className="py-1 pr-2 text-left font-normal">
              {season.season === null ? '시즌 미상' : `시즌 ${season.season}`}
            </th>
            <Cell value={season.registeredCount} isLagging={false} />
            <Cell value={season.generatedCount} isLagging={false} />
            <Cell
              value={season.publishedCount}
              isLagging={season.generatedCount > season.publishedCount}
            />
            <Cell
              value={season.hiddenCount}
              isLagging={season.hiddenCount > 0}
            />
          </tr>
        ))}
      </tbody>
      {seasons.length > 1 && (
        <tfoot className="font-bold">
          <tr>
            <th scope="row" className="pt-1.5 pr-2 text-left">
              합계
            </th>
            <Cell value={totals.registered} isLagging={false} />
            <Cell value={totals.generated} isLagging={false} />
            <Cell value={totals.published} isLagging={false} />
            <Cell value={totals.hidden} isLagging={false} />
          </tr>
        </tfoot>
      )}
    </table>
  )
}

/**
 * 작품 이름 옆 회차 칩 — 등록·생성·게시 시즌 합계 (SPEC-FDH-338 §3).
 *
 * 마우스를 올리거나 초점을 옮기면 시즌별 표를 지연 없이 띄운다. 숨김은 표에만 있다.
 * 목록 행은 제목 링크가 행 전체를 덮으므로 칩을 그 위(z-10)로 올려야 마우스가 닿는다 —
 * 그래서 칩을 눌러도 작품으로 이동하지 않는다. 칩 묶음을 버튼으로 두는 것은 키보드 초점을
 * 받아 툴팁을 열기 위해서다(누르는 동작은 없다).
 */
export function EpisodeCountChips({ seasons }: EpisodeCountChipsProps) {
  if (seasons.length === 0) return null

  const totals = totalsOf(seasons)

  return (
    <Tooltip
      content={<SeasonTable seasons={seasons} totals={totals} />}
      placement="below"
      alignment="start"
      delay={0}
      hideDelay={0}
      hasHoverIndication={false}
    >
      <button
        type="button"
        aria-label={`등록 ${totals.registered}화 · 생성 ${totals.generated}화 · 게시 ${totals.published}화`}
        className="focus-visible:outline-brand-coral relative z-10 inline-flex cursor-default gap-1 rounded focus-visible:outline-2 focus-visible:outline-offset-2"
      >
        <Chip label="등록" value={totals.registered} />
        <Chip label="생성" value={totals.generated} />
        <Chip
          label="게시"
          value={totals.published}
          isLagging={totals.generated > totals.published}
        />
      </button>
    </Tooltip>
  )
}
