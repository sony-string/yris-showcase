import { useTranslation } from 'react-i18next'
import type { z } from 'zod'
import type {
  abilityTableSchema,
  battleRecordSchema,
  clueBoardSchema,
  deductionBoardSchema,
  episodeSummarySchema,
  musicReleasesSchema,
  timelineSchema,
  seasonSummarySchema,
  worldMemoSchema,
} from '@/schemas/blocks'
import { Markdown } from '@/blocks/Markdown'
import { SpotifyLinkButton } from '@/blocks/SpotifyLinkButton'
import { YouTubeLinkButton } from '@/blocks/YouTubeLinkButton'
import { useDisplayEpisode } from '@/hooks/use-display-episode'

/**
 * 표준 블록 렌더러 9종 (FDH-118 — 관계도는 character-graph 슬라이스 소유).
 *
 * 렌더러는 파싱 완료된 `view` 하나만 받는다 — 회차·진행도·언어 props 금지(받을 이유가 생기면
 * 설계 결함 신호다: 게이팅·언어는 상류에서 끝났다). 시각은 Figma 정본(💻 FDH-7 Guide 607:2 —
 * 2026-07-30 정합)이되 **시맨틱(제목 계층·표)이 계약**이고 테스트도 그것만 단언한다.
 * 카드 크롬(흰 배경·radius 16·shadow·p-32·헤더)은 BlockContainer가 진다 — 여기는 본문뿐.
 */

const chip =
  'bg-body text-secondary rounded-full px-2 py-0.5 text-[13px] font-medium'
const innerCard = 'border-border bg-surface rounded-lg border p-4'
/** 블록 본문 글 — 제목 줄이 아닌 글은 모두 이 크기다. */
const body = 'text-[15px] leading-relaxed'

/**
 * 「S1 · 10화」 — 항목이 나온 회차 표기. 페이저와 같은 문구를 쓴다. 회차 번호는 그 작품의 표시 번호다
 * (payload는 시즌 안 번호 — SPEC-FDH-371-core-web).
 */
function useEpisodeLabel() {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode()
  return (season: number, episode: number) =>
    t('guide.pager.episode', toDisplay({ season, episode }))
}

export function EpisodeSummaryBlock({
  view,
}: {
  view: z.infer<typeof episodeSummarySchema>
}) {
  // 회차 번호·제목(`epNum`·`epTitle`)은 페이지 헤더가 이미 싣는다 — 여기서 되풀이하지 않는다.
  return (
    <div className="flex flex-col gap-6">
      <Markdown text={view.synopsisText} className={`text-primary ${body}`} />
      <ol className="flex flex-col gap-3">
        {view.summaryBase.map((beat, index) => (
          <li key={index} className="bg-body flex gap-4 rounded-lg p-4">
            <span className="bg-accent text-on-accent flex size-7 shrink-0 items-center justify-center rounded-full text-sm font-medium">
              {index + 1}
            </span>
            <div className="min-w-0">
              <h3 className="text-primary text-lg font-bold">{beat.title}</h3>
              <Markdown
                text={beat.description}
                className={`text-secondary ${body}`}
              />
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
  const { t } = useTranslation()
  return (
    <ul className="grid gap-4 sm:grid-cols-2">
      {view.season.map((season) => (
        <li key={season.seasonNum} className={innerCard}>
          <p className="text-brand-coral text-[13px] font-medium tracking-[1.5px] uppercase">
            Season {season.seasonNum}
          </p>
          <div className="mt-1 flex items-start justify-between gap-2">
            <h3 className="text-primary text-lg font-bold">
              {season.summaryTitle}
            </h3>
            <span className={`${chip} shrink-0`}>
              {season.startEpNum === season.endEpNum
                ? t('guide.episode.single', { episode: season.startEpNum })
                : t('guide.episode.range', {
                    start: season.startEpNum,
                    end: season.endEpNum,
                  })}
            </span>
          </div>
          {season.summaryDescription ? (
            <Markdown
              text={season.summaryDescription}
              className={`text-secondary mt-2 ${body}`}
            />
          ) : null}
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
  const episodeLabel = useEpisodeLabel()
  return (
    <ul className="grid gap-3 sm:grid-cols-2">
      {view.clue.map((clue, index) => (
        <li key={index} className={innerCard}>
          <div className="flex items-start justify-between gap-2">
            <h3 className="text-primary text-lg font-bold">{clue.title}</h3>
            <span className={`${chip} shrink-0`}>
              {episodeLabel(clue.seasonNumber, clue.episodeNumber)}
            </span>
          </div>
          <Markdown
            text={clue.description}
            className={`text-secondary mt-1 ${body}`}
          />
        </li>
      ))}
    </ul>
  )
}

export function TimelineBlock({
  view,
}: {
  view: z.infer<typeof timelineSchema>
}) {
  const { t } = useTranslation()
  const episodeLabel = useEpisodeLabel()
  return (
    <ol className="flex flex-col gap-4">
      {view.timeline.map((entry, index) => {
        // 「지금 여기」 = 이 뷰의 경계 회차에서 나온 항목. 재정렬·필터는 하지 않는다.
        const isCurrent =
          entry.seasonNumber === view.seasonId &&
          entry.episodeNumber === view.episodeId
        return (
          <li key={index} className="flex gap-3">
            {/* 타임라인 도트 — 현재 회차는 coral(시안 마지막 항목 강조). */}
            <span
              aria-hidden
              className={`mt-2.5 size-2 shrink-0 rounded-full ${
                isCurrent ? 'bg-brand-coral' : 'bg-skeleton'
              }`}
            />
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2">
                <span
                  className={
                    isCurrent
                      ? 'bg-accent text-on-accent rounded-full px-2 py-0.5 text-[13px] font-medium'
                      : chip
                  }
                >
                  {episodeLabel(entry.seasonNumber, entry.episodeNumber)}
                </span>
                <h3 className="text-primary text-lg font-bold">
                  {entry.title}
                </h3>
                {isCurrent ? (
                  <span className={chip}>{t('guide.timeline.current')}</span>
                ) : null}
              </div>
              <Markdown
                text={entry.description}
                className={`text-secondary mt-1 ${body}`}
              />
            </div>
          </li>
        )
      })}
    </ol>
  )
}

export function MusicReleasesBlock({
  view,
}: {
  view: z.infer<typeof musicReleasesSchema>
}) {
  // 계약 형태 그대로 — 받은 순서·개수로 그리고, 곡명·종류 외 슬롯(아티스트·설명)은 없다
  // (SD-4). 버튼 2개는 곡마다 항상 선다 — 두 링크는 계약이 항상 채운다(SPEC-FDH-149-web §2).
  return (
    <ul className="flex flex-col gap-3">
      {view.music.map((song, index) => (
        <li key={index} className={`${innerCard} flex flex-col gap-3`}>
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-primary text-lg font-bold">{song.title}</h3>
            {song.type ? <span className={chip}>{song.type}</span> : null}
          </div>
          <div className="flex flex-wrap gap-2">
            <YouTubeLinkButton title={song.title} url={song.youtubeLink} />
            <SpotifyLinkButton title={song.title} url={song.spotifyLink} />
          </div>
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
      {view.worldMemo.map((memo, index) => (
        <li key={index} className="bg-body rounded-lg p-4">
          <h3 className="text-primary text-lg font-bold">{memo.title}</h3>
          <Markdown
            text={memo.description}
            className={`text-secondary mt-1 ${body}`}
          />
        </li>
      ))}
    </ul>
  )
}

type Battle = z.infer<typeof battleRecordSchema>['battle'][number]

const battleFactRow = `grid gap-1 sm:grid-cols-[6.5rem_minmax(0,1fr)] sm:gap-3 ${body}`
const battleFactLabel = 'text-secondary'

export function BattleRecordBlock({
  view,
}: {
  view: z.infer<typeof battleRecordSchema>
}) {
  return (
    <div className="flex flex-col gap-4">
      {view.note ? (
        <Markdown
          text={view.note}
          className="text-secondary -mt-2 text-[15px]"
        />
      ) : null}
      <ul className="flex flex-col gap-4">
        {view.battle.map((battle, index) => (
          <li key={index}>
            <BattleCard battle={battle} />
          </li>
        ))}
      </ul>
    </div>
  )
}

function BattleCard({ battle }: { battle: Battle }) {
  const { t } = useTranslation()
  // 끝나지 않은 전투는 결과·영향이 아직 없다 — 결과 자리에 그 사실을 적고 영향은 세우지 않는다.
  const isOngoing = battle.endEp === null
  return (
    <article
      aria-label={battle.title}
      className="border-border rounded-xl border p-5"
    >
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h3 className="text-primary text-xl font-bold">{battle.title}</h3>
          {battle.titleSub ? (
            <p className="text-secondary text-[15px]">{battle.titleSub}</p>
          ) : null}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <span className={chip}>
            {isOngoing
              ? t('guide.episode.from', { start: battle.startEp })
              : battle.startEp === battle.endEp
                ? t('guide.episode.single', { episode: battle.startEp })
                : t('guide.episode.range', {
                    start: battle.startEp,
                    end: battle.endEp,
                  })}
          </span>
          <span
            className={
              isOngoing
                ? 'bg-brand-coral text-on-accent rounded-full px-2.5 py-0.5 text-[13px] font-medium'
                : 'bg-accent text-on-accent rounded-full px-2.5 py-0.5 text-[13px] font-medium'
            }
          >
            {t(isOngoing ? 'guide.battle.ongoing' : 'guide.battle.ended')}
          </span>
        </div>
      </div>
      <dl className="mt-4 grid gap-3">
        {battle.place ? (
          <div className={battleFactRow}>
            <dt className={battleFactLabel}>{t('guide.battle.place')}</dt>
            <dd className="text-primary">
              <Markdown text={battle.place} />
            </dd>
          </div>
        ) : null}
        {battle.cause ? (
          <div className={battleFactRow}>
            <dt className={battleFactLabel}>{t('guide.battle.cause')}</dt>
            <dd className="text-primary">
              <Markdown text={battle.cause} />
            </dd>
          </div>
        ) : null}
        {battle.sides.length > 0 ? (
          <div className={battleFactRow}>
            <dt className={battleFactLabel}>
              {battle.sidesLabel || t('guide.battle.sides')}
            </dt>
            <dd className="grid gap-3 sm:grid-cols-2">
              {battle.sides.map((side, sideIndex) => (
                <div
                  key={sideIndex}
                  className="border-border flex flex-col gap-1.5 rounded-lg border p-3"
                >
                  <p className="text-primary text-[17px] font-bold">
                    {side.name}
                  </p>
                  {side.forces.map((force, forceIndex) => (
                    <p key={forceIndex} className="flex gap-2 text-[15px]">
                      <span className="text-secondary shrink-0">
                        {force.role}
                      </span>
                      <span className="text-primary min-w-0 break-words">
                        {force.members.join(' · ')}
                      </span>
                    </p>
                  ))}
                </div>
              ))}
            </dd>
          </div>
        ) : null}
        <div className={battleFactRow}>
          <dt className={battleFactLabel}>{t('guide.battle.result')}</dt>
          <dd className={isOngoing ? 'text-secondary' : 'text-primary'}>
            {isOngoing ? (
              t('guide.battle.pendingResult')
            ) : (
              <Markdown text={battle.result} />
            )}
          </dd>
        </div>
        {!isOngoing && battle.aftermath.length > 0 ? (
          <div className={battleFactRow}>
            <dt className={battleFactLabel}>{t('guide.battle.aftermath')}</dt>
            {/* 영향은 문장으로 온다 — 칩이 아니라 줄 목록으로 세운다. */}
            <dd>
              <ul className="text-primary flex flex-col gap-1">
                {battle.aftermath.map((item, itemIndex) => (
                  <li key={itemIndex}>
                    <Markdown text={item} />
                  </li>
                ))}
              </ul>
            </dd>
          </div>
        ) : null}
      </dl>
    </article>
  )
}

/**
 * 추론 보드의 고정 4열 — 순서·제목은 화면이 정한다(payload는 열 키만 준다). 탑 컬러 바는 시안
 * 4색(파랑·초록·보라·오렌지)이다. Astryx hue 유틸은 `<hue>-ring` 이름으로 노출된다 —
 * `border-<hue>` 원시 토큰명은 유틸이 생성되지 않는다.
 */
const DEDUCTION_COLUMNS = [
  { key: 'fact', color: 'border-t-blue-ring' },
  { key: 'evidence', color: 'border-t-green-ring' },
  { key: 'inference', color: 'border-t-purple-ring' },
  { key: 'suspicion', color: 'border-t-orange-ring' },
] as const

export function DeductionBoardBlock({
  view,
}: {
  view: z.infer<typeof deductionBoardSchema>
}) {
  const { t } = useTranslation()
  return (
    <div className="flex flex-col gap-4">
      {view.scope ? (
        <Markdown
          text={view.scope}
          className="text-secondary -mt-2 text-[15px]"
        />
      ) : null}
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {DEDUCTION_COLUMNS.map((column) => {
          const title = t(`guide.deduction.${column.key}`)
          // 추론 열은 근거가 없으면 통째로 빠져 온다 — 부재와 빈 배열을 같게 그린다.
          const cards = view.columns[column.key] ?? []
          return (
            <section
              key={column.key}
              aria-label={title}
              className={`border-border rounded-lg border border-t-2 p-3 ${column.color}`}
            >
              <h3 className="text-primary flex items-center justify-between text-lg font-bold">
                {title}
                <span className="text-secondary text-sm font-medium">
                  {cards.length}
                </span>
              </h3>
              <ul className="mt-2 flex flex-col gap-2">
                {cards.map((cardItem, index) => (
                  <li
                    key={index}
                    className="border-border bg-surface rounded-lg border p-3"
                  >
                    <h4 className="text-primary text-[17px] font-bold">
                      {cardItem.title}
                    </h4>
                    {cardItem.detail ? (
                      <Markdown
                        text={cardItem.detail}
                        className="text-secondary mt-0.5 text-[15px] leading-relaxed"
                      />
                    ) : null}
                  </li>
                ))}
              </ul>
            </section>
          )
        })}
      </div>
    </div>
  )
}

/** 능력 정리의 고정 3열 — 열 헤더는 화면 문구이고 칸은 행의 같은 이름 필드다. */
const ABILITY_COLUMNS = ['user', 'ability', 'description'] as const

export function AbilityTableBlock({
  view,
}: {
  view: z.infer<typeof abilityTableSchema>
}) {
  const { t } = useTranslation()
  // `block`·`rangeLabel`은 카드 헤더(블록 제목·회차 배지)가 이미 싣는 값이라 그리지 않는다.
  return (
    <div className="flex flex-col gap-4">
      {view.caption ? (
        <Markdown
          text={view.caption}
          className="text-secondary -mt-2 text-[15px]"
        />
      ) : null}
      <div className="overflow-x-auto">
        {/* 좁은 화면에서는 열을 짓누르지 않고 표를 가로로 민다(페이지 가로 스크롤은 없다). */}
        <table className={`w-full min-w-xl text-left ${body}`}>
          <thead>
            <tr>
              {ABILITY_COLUMNS.map((column) => (
                <th
                  key={column}
                  scope="col"
                  className="text-secondary border-border border-b p-2.5 font-medium"
                >
                  {t(`guide.ability.${column}`)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {view.rows.map((row, rowIndex) => (
              <tr key={rowIndex}>
                {ABILITY_COLUMNS.map((column, columnIndex) => (
                  <td
                    key={column}
                    className={`text-primary border-border border-b p-2.5 align-top ${
                      columnIndex === 0 ? 'font-bold' : ''
                    } ${columnIndex < 2 ? 'min-w-28' : ''}`}
                  >
                    {column === 'description' ? (
                      <Markdown text={row[column]} />
                    ) : (
                      row[column]
                    )}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}
