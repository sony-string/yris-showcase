import type { z } from 'zod'
import type {
  abilityTableSchema,
  battleRecordSchema,
  clueBoardSchema,
  deductionBoardSchema,
  episodeSummarySchema,
  musicReleasesSchema,
  recentTimelineSchema,
  seasonSummarySchema,
  worldMemoSchema,
} from '@/schemas/guide-blocks'

/**
 * 표준 블록 렌더러 9종 (FDH-118 — 관계도는 character-graph 슬라이스 소유).
 *
 * 렌더러는 파싱 완료된 `view` 하나만 받는다 — 회차·진행도·언어 props 금지(받을 이유가 생기면
 * 설계 결함 신호다: 게이팅·언어는 상류에서 끝났다). 시각은 Figma 정본(💻 FDH-7 Guide 607:2 —
 * 2026-07-30 정합)이되 **시맨틱(제목 계층·표)이 계약**이고 테스트도 그것만 단언한다.
 * 카드 크롬(흰 배경·radius 16·shadow·p-32·헤더)은 BlockContainer가 진다 — 여기는 본문뿐.
 */

const chip =
  'bg-body text-secondary rounded-full px-2 py-0.5 text-xs font-medium'
const innerCard = 'border-border bg-surface rounded-lg border p-4'

export function EpisodeSummaryBlock({
  view,
}: {
  view: z.infer<typeof episodeSummarySchema>
}) {
  return (
    <div className="flex flex-col gap-6">
      <p className="text-primary text-[17px] leading-[1.4]">{view.synopsis}</p>
      <ol className="flex flex-col gap-3">
        {view.beats.map((beat, index) => (
          <li key={index} className="bg-body flex gap-4 rounded-lg p-4">
            <span className="bg-accent text-on-accent flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-medium">
              {index + 1}
            </span>
            <div className="min-w-0">
              <h3 className="text-primary text-sm font-bold">{beat.title}</h3>
              <p className="text-secondary text-sm">{beat.description}</p>
            </div>
          </li>
        ))}
      </ol>
    </div>
  )
}

export function SeasonSummaryBlock({
  view,
}: {
  view: z.infer<typeof seasonSummarySchema>
}) {
  return (
    <ul className="grid gap-4 sm:grid-cols-2">
      {view.seasons.map((season) => (
        <li key={season.seasonNumber} className={innerCard}>
          <p className="text-brand-coral text-xs font-medium tracking-[1.5px] uppercase">
            Season {season.seasonNumber}
          </p>
          <h3 className="text-primary mt-1 text-sm font-bold">
            S{season.seasonNumber}
            {season.title ? ` · ${season.title}` : null}
          </h3>
          <p className="text-secondary text-xs">{season.episodeRange}</p>
          <p className="text-secondary mt-2 text-sm">{season.description}</p>
        </li>
      ))}
    </ul>
  )
}

export function ClueBoardBlock({
  view,
}: {
  view: z.infer<typeof clueBoardSchema>
}) {
  return (
    <ul className="grid gap-3 sm:grid-cols-2">
      {view.clues.map((clue, index) => (
        <li key={index} className={innerCard}>
          <div className="flex items-center justify-between gap-2">
            <h3 className="text-primary text-sm font-bold">{clue.title}</h3>
            {clue.episodeLabel ? (
              <span className={`${chip} shrink-0`}>{clue.episodeLabel}</span>
            ) : null}
          </div>
          <p className="text-secondary mt-1 text-sm">{clue.description}</p>
        </li>
      ))}
    </ul>
  )
}

export function RecentTimelineBlock({
  view,
}: {
  view: z.infer<typeof recentTimelineSchema>
}) {
  return (
    <ol className="flex flex-col gap-4">
      {view.entries.map((entry, index) => (
        <li key={index} className="flex gap-3">
          {/* 타임라인 도트 — 현재 회차는 coral(시안 마지막 항목 강조). */}
          <span
            aria-hidden
            className={`mt-1.5 size-2 shrink-0 rounded-full ${
              entry.isCurrent ? 'bg-brand-coral' : 'bg-skeleton'
            }`}
          />
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <span
                className={
                  entry.isCurrent
                    ? 'bg-accent text-on-accent rounded-full px-2 py-0.5 text-xs font-medium'
                    : chip
                }
              >
                {entry.episodeLabel}
              </span>
              <h3 className="text-primary text-sm font-bold">{entry.title}</h3>
              {entry.isCurrent ? (
                <span className={chip}>{'지금 여기'}</span>
              ) : null}
            </div>
            <p className="text-secondary mt-1 text-sm">{entry.description}</p>
          </div>
        </li>
      ))}
    </ol>
  )
}

export function MusicReleasesBlock({
  view,
}: {
  view: z.infer<typeof musicReleasesSchema>
}) {
  return (
    <ul className="flex flex-col gap-3">
      {view.tracks.map((track, index) => (
        <li key={index} className={`${innerCard} flex items-center gap-4`}>
          {/* role 뱃지 — 시안의 보라 사각 타일. 팔레트 이식 전까지 accent 근사. */}
          <span className="bg-accent text-on-accent flex size-10 shrink-0 items-center justify-center rounded-lg text-xs font-bold">
            {track.role}
          </span>
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-center gap-2">
              <h3 className="text-primary text-sm font-bold">{track.title}</h3>
              {track.note ? <span className={chip}>{track.note}</span> : null}
            </div>
            {track.description ? (
              <p className="text-secondary mt-0.5 text-sm">
                {track.description}
              </p>
            ) : null}
          </div>
          {track.links && track.links.length > 0 ? (
            <ul className="flex shrink-0 gap-2">
              {track.links.map((link) => (
                <li key={link.url}>
                  <a
                    href={link.url}
                    target="_blank"
                    rel="noreferrer"
                    className="border-border text-primary hover:bg-overlay-hover flex h-9 items-center gap-1 rounded-xl border px-3 text-sm"
                  >
                    {link.label}
                    <span aria-hidden className="text-secondary text-xs">
                      ↗
                    </span>
                  </a>
                </li>
              ))}
            </ul>
          ) : null}
        </li>
      ))}
    </ul>
  )
}

export function WorldMemoBlock({
  view,
}: {
  view: z.infer<typeof worldMemoSchema>
}) {
  return (
    <ul className="grid gap-3 sm:grid-cols-2">
      {view.memos.map((memo, index) => (
        <li key={index} className="bg-body rounded-lg p-4">
          <h3 className="text-primary text-sm font-bold">{memo.title}</h3>
          <p className="text-secondary mt-1 text-sm">{memo.description}</p>
        </li>
      ))}
    </ul>
  )
}

export function BattleRecordBlock({
  view,
}: {
  view: z.infer<typeof battleRecordSchema>
}) {
  return (
    <ul className="flex flex-col gap-4">
      {view.battles.map((battle, index) => (
        <li key={index} className="border-border rounded-xl border p-5">
          <div className="flex flex-wrap items-start justify-between gap-2">
            <div className="min-w-0">
              <h3 className="text-primary text-[17px] font-bold">
                {battle.title}
              </h3>
              {battle.subtitle ? (
                <p className="text-secondary text-xs">{battle.subtitle}</p>
              ) : null}
            </div>
            <div className="flex shrink-0 items-center gap-2">
              <span className={chip}>{battle.episodeRange}</span>
              {battle.status ? (
                <span className="bg-accent text-on-accent rounded-full px-2.5 py-0.5 text-xs font-medium">
                  {battle.status}
                </span>
              ) : null}
            </div>
          </div>
          <dl className="mt-4 grid gap-2">
            {battle.facts.map((fact) => (
              <div key={fact.label} className="flex gap-3 text-sm">
                <dt className="text-secondary w-20 shrink-0">{fact.label}</dt>
                <dd className="text-primary font-medium">{fact.value}</dd>
              </div>
            ))}
          </dl>
          {battle.aftermath && battle.aftermath.length > 0 ? (
            <ul className="mt-3 flex flex-wrap gap-2">
              {battle.aftermath.map((item) => (
                <li key={item} className={chip}>
                  {item}
                </li>
              ))}
            </ul>
          ) : null}
        </li>
      ))}
    </ul>
  )
}

/**
 * 추론 보드 컬럼의 탑 컬러 바 — 시안 4색 순환(파랑·초록·보라·오렌지). Astryx hue 유틸은
 * `<hue>-ring` 이름으로 노출된다 — `border-<hue>` 원시 토큰명은 유틸이 생성되지 않는다.
 */
const DEDUCTION_COLUMN_COLORS = [
  'border-t-blue-ring',
  'border-t-green-ring',
  'border-t-purple-ring',
  'border-t-orange-ring',
]

export function DeductionBoardBlock({
  view,
}: {
  view: z.infer<typeof deductionBoardSchema>
}) {
  return (
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
      {view.columns.map((column, columnIndex) => (
        <section
          key={column.title}
          className={`border-border rounded-lg border border-t-2 p-3 ${
            DEDUCTION_COLUMN_COLORS[
              columnIndex % DEDUCTION_COLUMN_COLORS.length
            ]
          }`}
        >
          <h3 className="text-primary flex items-center justify-between text-sm font-bold">
            {column.title}
            <span className="text-secondary text-xs font-medium">
              {column.cards.length}
            </span>
          </h3>
          <ul className="mt-2 flex flex-col gap-2">
            {column.cards.map((cardItem, index) => (
              <li
                key={index}
                className="border-border bg-surface rounded-lg border p-3"
              >
                <h4 className="text-primary text-sm font-bold">
                  {cardItem.title}
                </h4>
                <p className="text-secondary mt-0.5 text-xs">
                  {cardItem.description}
                </p>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  )
}

export function AbilityTableBlock({
  view,
}: {
  view: z.infer<typeof abilityTableSchema>
}) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead>
          <tr>
            {view.columns.map((column) => (
              <th
                key={column}
                scope="col"
                className="text-secondary border-border border-b p-2.5 text-xs font-medium"
              >
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {view.rows.map((row, rowIndex) => (
            <tr key={rowIndex}>
              {row.map((cell, cellIndex) => (
                <td
                  key={cellIndex}
                  className={`text-primary border-border border-b p-2.5 ${
                    cellIndex === 0 ? 'font-bold' : ''
                  }`}
                >
                  {cell}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
