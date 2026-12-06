import { useState } from 'react'
import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { useConfirm } from '@/components/confirm/use-confirm'
import { clampPage, pageSlice } from '@/lib/pagination'
import type { CowatchEpisode, CowatchTitle } from '@/schemas/cowatch-titles'
import {
  canSaveEpisodeRuntime,
  episodeTitle,
  isManualNumber,
  isMovie,
  parseRuntimeInput,
  runtimeCounts,
  runtimeText,
  seasonEpisodeCode,
  titleName,
  tmdbNumberNote,
} from './display'
import { EpisodeGroupDialog } from './EpisodeGroupDialog'
import {
  EpisodeAddForm,
  NumberEditor,
  WriteFeedbackBanner,
} from './EpisodeNumbering'
import { COWATCH_MESSAGES, runtimeSourceLabel } from './messages'
import { StepLink } from './StepLink'
import { BUTTON, Banner, Pill, StepActions, TABLE, TableCard } from './ui'
import type { PillTone } from './ui'
import type { TitleWrites, WriteKind } from './use-title-writes'

const PANEL_TITLE = '① TMDB 회차'

/** ① 막대 아래 한 자리에 그리는 쓰기 결과 — 다시 받기·시즌 나누기·지우기와 추가 성공. */
const BAR_FEEDBACK_KINDS: WriteKind[] = [
  'tmdb-refresh',
  'episode-group',
  'episode-delete',
]

/**
 * 칸 여백·글자 크기만 — `TABLE.td`는 text-primary를 함께 싣는다. 회색 칸은 같은 속성 유틸리티 둘이
 * 겹치지 않게 이것에 색을 붙인다(HistoryTable과 같은 방식).
 */
const CELL = 'px-3 py-3 text-[11px]'

/**
 * 표 칸 — 시안 1D `thead`(칸 너비·정렬 그대로). 「저장」 칸은 행 러닝타임 저장이다. TV 작품은 끝에
 * 회차 칸(번호 고치기·직접 추가한 회차 지우기, SD-36·SD-37)을 더한다 — 영화는 없다.
 */
const COLUMNS = [
  { label: '통산', className: 'w-[60px] text-right' },
  { label: '시즌·화', className: 'w-[90px]' },
  { label: '제목', className: '' },
  { label: '방영일', className: 'w-[110px]' },
  { label: 'TMDB(분)', className: 'w-[80px] text-right' },
  { label: '저장값(초)', className: 'w-[140px]' },
  { label: '출처', className: 'w-[140px]' },
  { label: '', className: 'w-[70px]' },
]
const EPISODE_COLUMN = { label: '', className: 'w-[150px]' }

/** 출처 알약 색 — 수동은 주황, TMDB는 코랄(시안 pill/수동 · pill/TMDB +2분). */
const SOURCE_TONES: Record<string, PillTone> = {
  MANUAL: 'orange',
  TMDB: 'coral',
}

/** 시즌 표기 — 한 시즌이면 「시즌 1」, 여럿이면 「시즌 2개」. */
function seasonLabel(episodes: CowatchEpisode[]): string {
  const seasons = [...new Set(episodes.map((episode) => episode.seasonNumber))]
  return seasons.length === 1
    ? `시즌 ${seasons[0]}`
    : `시즌 ${seasons.length}개`
}

/** 첫 방영 연도 — 회차 방영일 중 가장 이른 날의 연도. 방영일이 없으면 null. */
function firstAirYear(episodes: CowatchEpisode[]): string | null {
  const dates = episodes
    .map((episode) => episode.airDate)
    .filter((date): date is string => date !== null)
    .sort()
  return dates.length === 0 ? null : dates[0].slice(0, 4)
}

/**
 * 머리 없는 단계 카드 — 시안 1D의 StepBody는 제목 줄 없이 「고른 TMDB 작품」 막대로 시작한다
 * (3B도 같은 꼴). 모양은 공용 `StepCard`와 같고, 단계 이름은 화면 읽기용으로만 둔다.
 */
function HeadlessStepCard({
  title,
  children,
}: {
  title: string
  children: ReactNode
}) {
  return (
    <section
      aria-label={title}
      className="bg-surface flex flex-col gap-3 rounded-[14px] px-7 py-5"
    >
      <h2 className="sr-only">{title}</h2>
      {children}
    </section>
  )
}

interface TmdbStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
}

/**
 * ① TMDB 회차(시안 1D) — 러닝타임 고치기와 TMDB 다시 받기(US-1.3·US-1.4).
 *
 * 막대: TMDB 번호·이름(첫 방영 연도)·화수 알약·러닝타임 찬 수, 「TMDB 다시 받기」·「②단계로」.
 * 그 아래 안내 배너와 회차별 러닝타임 표. 다시 받기 요약·실패는 막대 바로 아래 배너 한 줄이다.
 */
export function TmdbStepPanel({ title, writes }: TmdbStepPanelProps) {
  const [page, setPage] = useState(1)
  const [isGroupOpen, setGroupOpen] = useState(false)
  const [isAddOpen, setAddOpen] = useState(false)
  const [editingId, setEditingId] = useState<number | null>(null)
  const episodes = title.episodes
  const safePage = clampPage(page, episodes.length)
  // 영화는 시즌 나누기·번호 고치기·회차 추가·지우기가 없다(SD-32·SD-35~SD-37).
  const numbering = !isMovie(title)
  const columns = numbering ? [...COLUMNS, EPISODE_COLUMN] : COLUMNS
  const feedback = writes.feedback
  const summary =
    feedback !== null &&
    (BAR_FEEDBACK_KINDS.includes(feedback.kind) ||
      (feedback.kind === 'episode-add' && feedback.tone === 'info'))
      ? feedback
      : null
  const year = firstAirYear(episodes)
  const counts = runtimeCounts(episodes)
  const filledCount = episodes.length - counts.empty

  return (
    <>
      <HeadlessStepCard title={PANEL_TITLE}>
        <div className="bg-muted/50 border-brand-coral-soft flex flex-wrap items-center gap-2 rounded-[10px] border px-4 py-3">
          <span className="text-primary text-[12px] font-bold">
            {`TMDB ${title.tmdbId} · ${titleName(title)}${year === null ? '' : ` (${year})`}`}
          </span>
          <Pill tone="gray">
            {`${episodes.length}화 · ${seasonLabel(episodes)}`}
          </Pill>
          {title.tmdbEpisodeGroup !== null && (
            <Pill tone="blue">{`그룹 ${title.tmdbEpisodeGroup.name}`}</Pill>
          )}
          {title.upcomingSkipped > 0 && (
            <Pill tone="gray">
              {`방영 전 ${title.upcomingSkipped}화는 넣지 않았다`}
            </Pill>
          )}
          <span
            className={`ml-auto text-[11px] font-bold ${
              counts.empty === 0 ? 'text-green-vivid' : 'text-orange-vivid'
            }`}
          >
            {`러닝타임 ${filledCount} / ${episodes.length}`}
          </span>
          {writes.refreshTmdb.isPending && (
            <span className="text-secondary text-[11px]">
              {COWATCH_MESSAGES.maxWait}
            </span>
          )}
          {numbering && (
            <>
              <button
                type="button"
                className={BUTTON.outlineMd}
                disabled={writes.isWriting}
                onClick={() => setGroupOpen(true)}
              >
                시즌 나누기
              </button>
              <button
                type="button"
                className={BUTTON.outlineMd}
                aria-expanded={isAddOpen}
                disabled={writes.isWriting}
                onClick={() => setAddOpen((open) => !open)}
              >
                회차 추가
              </button>
            </>
          )}
          <button
            type="button"
            className={BUTTON.outlineMd}
            aria-busy={writes.refreshTmdb.isPending}
            disabled={writes.isWriting}
            onClick={() => writes.refreshTmdb.mutate(undefined)}
          >
            TMDB 다시 받기
          </button>
          <Link
            to="/cowatch/titles/$cowatchTitleId"
            params={{ cowatchTitleId: String(title.cowatchTitleId) }}
            search={{ step: 2 }}
            className={BUTTON.outlineMd}
          >
            ②단계로
          </Link>
        </div>

        {summary !== null && (
          <WriteFeedbackBanner feedback={summary} episodes={episodes} />
        )}

        {numbering && isAddOpen && (
          <EpisodeAddForm
            title={title}
            writes={writes}
            onAdded={setPage}
            onClose={() => setAddOpen(false)}
          />
        )}

        <Banner
          tone="info"
          title="새로 방영된 회차는 「TMDB 다시 받기」로 더한다. 누르면 바로 저장된다. 방영 전 회차는 방영 뒤에 더해진다"
        >
          손으로 고친 러닝타임은 덮지 않는다. 빈 칸에 초를 넣으면 「수동」이
          된다(비우고 저장하면 TMDB 값으로 돌아간다). TMDB 목록에서 빠진 회차는
          「TMDB에서 빠짐」으로 남긴다
          {numbering &&
            '. 시즌·화는 「시즌 나누기」나 행의 「번호」로 바꾼다. 직접 고친 번호는 다시 받기·시즌 나누기가 덮지 않는다'}
        </Banner>

        <div className="mt-0.5">
          <TableCard
            head={
              <>
                <span className="text-primary text-[12px] font-bold">
                  회차별 러닝타임
                </span>
                {counts.tmdb > 0 && (
                  <Pill tone="green">{`TMDB ${counts.tmdb}건`}</Pill>
                )}
                {counts.manual > 0 && (
                  <Pill tone="orange">{`수동 ${counts.manual}건`}</Pill>
                )}
                {counts.added > 0 && (
                  <Pill tone="blue">{`${COWATCH_MESSAGES.manuallyAdded} ${counts.added}건`}</Pill>
                )}
                {counts.empty > 0 && (
                  <Pill tone="gray">{`없음 ${counts.empty}건`}</Pill>
                )}
                <span className="text-secondary/70 ml-auto text-[10px]">
                  TMDB에 러닝타임이 없는 회차는 「없음」으로 표시한다
                </span>
              </>
            }
            foot="손으로 고친 값은 「TMDB 다시 받기」 뒤에도 남는다"
          >
            <table aria-label="TMDB 회차 표" className={TABLE.table}>
              <thead>
                <tr className={TABLE.headRow}>
                  {columns.map((column, index) => (
                    <th
                      key={index}
                      scope="col"
                      className={`${TABLE.th} ${column.className}`}
                    >
                      {column.label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {pageSlice(episodes, safePage).map((episode) => (
                  <EpisodeRow
                    // 저장이 성공해 값·출처·번호가 바뀌면 입력칸을 새 값으로 다시 세운다.
                    key={`${episode.cowatchEpisodeId}:${episode.runtimeSec}:${episode.runtimeSource}:${episode.seasonNumber}:${episode.episodeNumber}`}
                    episode={episode}
                    episodes={episodes}
                    writes={writes}
                    numbering={numbering}
                    columnCount={columns.length}
                    isEditing={editingId === episode.cowatchEpisodeId}
                    onEdit={(open) =>
                      setEditingId(open ? episode.cowatchEpisodeId : null)
                    }
                  />
                ))}
              </tbody>
            </table>
            <MetadataPagination
              label="TMDB 회차 표"
              page={safePage}
              onPageChange={setPage}
              totalItems={episodes.length}
              countLabel={`${episodes.length}화`}
            />
          </TableCard>
        </div>
      </HeadlessStepCard>

      {isGroupOpen && (
        <EpisodeGroupDialog
          title={title}
          writes={writes}
          onClose={() => setGroupOpen(false)}
        />
      )}

      <StepActions>
        <Link
          to="/cowatch/titles"
          search={{ page: 1 }}
          className={BUTTON.outline}
        >
          이전
        </Link>
        <StepLink title={title} step={2} label="②단계로" isPrimary />
      </StepActions>
    </>
  )
}

/** 시즌·화 칸 — 같이보기 번호와, TMDB 원래 번호가 다르면 아래에 흐리게 「TMDB S1E29」(SD-35·SD-36). */
function SeasonEpisodeCell({ episode }: { episode: CowatchEpisode }) {
  const note = tmdbNumberNote(episode)
  return (
    <span className="flex flex-col gap-0.5">
      <span>
        {seasonEpisodeCode(episode.seasonNumber, episode.episodeNumber)}
      </span>
      {note !== null && (
        <span className="text-secondary/50 text-[10px]">{note}</span>
      )}
    </span>
  )
}

function EpisodeRow({
  episode,
  episodes,
  writes,
  numbering,
  columnCount,
  isEditing,
  onEdit,
}: {
  episode: CowatchEpisode
  episodes: CowatchEpisode[]
  writes: TitleWrites
  /** TV 작품 — 번호 고치기·지우기 칸이 있다. */
  numbering: boolean
  columnCount: number
  isEditing: boolean
  onEdit: (open: boolean) => void
}) {
  const confirm = useConfirm()
  const [input, setInput] = useState(
    episode.runtimeSec === null ? '' : String(episode.runtimeSec),
  )
  const [formatError, setFormatError] = useState(false)
  const number = episode.cumulativeNumber
  const feedback = writes.feedback
  const serverError =
    feedback?.kind === 'runtime' &&
    feedback.cowatchEpisodeId === episode.cowatchEpisodeId
      ? feedback.text
      : null
  const isSaving =
    writes.saveRuntime.isPending &&
    writes.saveRuntime.variables?.cowatchEpisodeId === episode.cowatchEpisodeId
  const isManual = episode.runtimeSource === 'MANUAL'
  const rowTone = isManual ? 'bg-orange-subtle' : undefined
  const code = seasonEpisodeCode(episode.seasonNumber, episode.episodeNumber)

  function handleSave() {
    const parsed = parseRuntimeInput(input)
    if (parsed === 'invalid') {
      setFormatError(true)
      return
    }
    setFormatError(false)
    writes.saveRuntime.mutate({
      cowatchEpisodeId: episode.cowatchEpisodeId,
      runtimeSec: parsed,
    })
  }

  async function handleDelete() {
    const confirmed = await confirm({
      title: '직접 추가한 회차를 지울까요?',
      description: `${code} ${episodeTitle(episode)} — 같이보기 조회와 회차 수에서 빠지고 이 회차의 넷플릭스 링크·우리 회차 연결도 함께 빠진다. 이 회차를 범위 끝으로 두었거나 지금 보는 열린 방은 지금 회차가 끝날 때 끝난다. 변경 이력은 남는다`,
      confirmLabel: '지우기',
      destructive: true,
    })
    if (confirmed) {
      writes.deleteEpisode.mutate({
        cowatchEpisodeId: episode.cowatchEpisodeId,
        code,
      })
    }
  }

  return (
    <>
      <tr className={`${TABLE.row} ${rowTone ?? ''}`}>
        <td className={`${TABLE.td} text-right font-bold`}>{number}</td>
        <td className={`${CELL} text-secondary`}>
          <SeasonEpisodeCell episode={episode} />
        </td>
        <td className={TABLE.td}>
          <span className="inline-flex flex-wrap items-center gap-1.5">
            <span>{episodeTitle(episode)}</span>
            {episode.manuallyAdded && (
              <Pill tone="blue">{COWATCH_MESSAGES.manuallyAdded}</Pill>
            )}
            {isManualNumber(episode) && (
              <Pill tone="gray">{COWATCH_MESSAGES.numberManual}</Pill>
            )}
            {episode.tmdbMissing && (
              <Pill tone="red">{COWATCH_MESSAGES.tmdbMissing}</Pill>
            )}
          </span>
        </td>
        <td className={`${CELL} text-secondary/70`}>
          {episode.airDate ?? COWATCH_MESSAGES.none}
        </td>
        <td className={`${TABLE.td} text-right`}>
          {runtimeText(episode.tmdbRuntimeMin)}
        </td>
        <td className={TABLE.td}>
          <input
            type="text"
            inputMode="numeric"
            aria-label={`${number}화 저장값(초)`}
            value={input}
            onChange={(event) => setInput(event.target.value)}
            className="border-border bg-surface text-primary w-[92px] rounded-[8px] border px-[10px] py-[6px] text-[11px] font-bold"
          />
        </td>
        <td className={TABLE.td}>
          {episode.runtimeSource === null ? (
            <span className="text-secondary/70">
              {runtimeSourceLabel(null)}
            </span>
          ) : (
            <Pill tone={SOURCE_TONES[episode.runtimeSource] ?? 'gray'}>
              {runtimeSourceLabel(episode.runtimeSource)}
            </Pill>
          )}
        </td>
        <td className={TABLE.td}>
          <button
            type="button"
            aria-label={`${number}화 러닝타임 저장`}
            className={BUTTON.small}
            disabled={
              writes.isWriting || !canSaveEpisodeRuntime(input, episode)
            }
            onClick={handleSave}
          >
            {isSaving ? '저장 중' : '저장'}
          </button>
        </td>
        {numbering && (
          <td className={TABLE.td}>
            <span className="flex gap-1.5">
              <button
                type="button"
                aria-label={`${number}화 번호`}
                aria-expanded={isEditing}
                className={BUTTON.small}
                disabled={writes.isWriting && !isEditing}
                onClick={() => onEdit(!isEditing)}
              >
                번호
              </button>
              {episode.manuallyAdded && (
                <button
                  type="button"
                  aria-label={`${number}화 지우기`}
                  className={BUTTON.small}
                  disabled={writes.isWriting}
                  onClick={() => void handleDelete()}
                >
                  지우기
                </button>
              )}
            </span>
          </td>
        )}
      </tr>
      {(formatError || serverError !== null) && (
        <tr className={rowTone}>
          <td
            colSpan={columnCount}
            className="text-red-vivid px-3 pb-2 text-[11px]"
          >
            <span role="alert">
              {formatError ? COWATCH_MESSAGES.runtimeFormat : serverError}
            </span>
          </td>
        </tr>
      )}
      {numbering && isEditing && (
        <tr className={rowTone}>
          <td colSpan={columnCount} className="px-3 pb-3">
            <NumberEditor
              episode={episode}
              episodes={episodes}
              writes={writes}
              onClose={() => onEdit(false)}
            />
          </td>
        </tr>
      )}
    </>
  )
}
