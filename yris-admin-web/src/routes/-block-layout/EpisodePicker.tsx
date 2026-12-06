import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  Button,
  CheckboxInput,
  EmptyState,
  TextInput,
} from '@astryxdesign/core'
import { AreaError } from '@/components/AreaError'
import { useEpisodeDisplayLabel } from '@/lib/use-episode-display-label'
import {
  EPISODE_PAGE_SIZE,
  episodeListQueryOptions,
  findEpisodePage,
  seasonCatalogQueryOptions,
} from '@/api/block-layout'
import type { AdminEpisodeRow } from '@/schemas/block-layout'
import type { LayerDraft } from './layer-draft'
import { overlayEpisodeRow } from './layer-draft'

interface EpisodePickerProps {
  animeId: number
  selected: AdminEpisodeRow | null
  onSelect: (row: AdminEpisodeRow) => void
  /** 회차별 편집분 — 서버가 모르는 「방금 만든 예외」를 이 값으로 덧칠한다. */
  draftsByEpisodeId: Record<number, LayerDraft | undefined>
  /** 고른 회차가 지금 상속 중인가. 아직 읽지 못했으면 null. */
  inherited: boolean | null
}

/**
 * 회차 선택 (Figma `06.2A` 「EpisodePicker」 · FR-10·FR-11·NFR-1 · 케이스 20~23c).
 *
 * **1000화를 목록이 아니라 번호판으로 편다** — 시안이 정한 조형이다. 한 페이지 100칸이 10열로 서고,
 * 칸에 적힌 수는 시즌과 무관하게 언제나 <strong>통산 회차 번호</strong>다. 시즌 탭은 걸러 보는
 * 장치일 뿐 번호를 다시 매기지 않는다.
 *
 * 각 칸의 색이 지는 뜻이 둘이다 — 코랄은 「직접 설정됨」, 흰 칸은 「작품 기본 상속」. 이 판정은 서버
 * 응답 하나로 만들지 못한다: 서버는 화면의 편집분을 모르므로 방금 만들어 둔 예외가 상속 중으로
 * 보인다. 그래서 페이지를 그릴 때마다 편집분을 덧칠한다(`ARCH §6 D-14`).
 */
export function EpisodePicker({
  animeId,
  selected,
  onSelect,
  draftsByEpisodeId,
  inherited,
}: EpisodePickerProps) {
  const [page, setPage] = useState(1)
  const [season, setSeason] = useState<number | undefined>(undefined)
  const [jumpInput, setJumpInput] = useState('')
  const [jumpFailure, setJumpFailure] = useState<string | null>(null)
  const [overriddenOnly, setOverriddenOnly] = useState(false)

  const episodes = useQuery(
    episodeListQueryOptions(animeId, { page, size: EPISODE_PAGE_SIZE, season }),
  )
  const seasons = useQuery(seasonCatalogQueryOptions(animeId))
  const displayLabelOf = useEpisodeDisplayLabel(animeId)

  async function jumpToEpisode() {
    const absoluteNumber = Number(jumpInput)
    if (!Number.isInteger(absoluteNumber) || absoluteNumber < 1) {
      setJumpFailure('회차 번호는 1 이상의 정수입니다.')
      return
    }
    const { page: found, found: exists } = await findEpisodePage(
      animeId,
      absoluteNumber,
      { size: EPISODE_PAGE_SIZE, season },
    )
    if (!exists) {
      // 목록은 그대로 둔다 — 없는 번호를 입력했다고 보고 있던 페이지가 사라지면 다시 찾아야 한다.
      setJumpFailure(`${absoluteNumber}화가 없습니다.`)
      return
    }
    setJumpFailure(null)
    setPage(found)
  }

  const rows = episodes.data?.items ?? []
  const totalCount = episodes.data?.totalCount ?? 0
  const lastPage = Math.max(1, Math.ceil(totalCount / EPISODE_PAGE_SIZE))
  const marks = rows.map((row) => ({
    row,
    ...overlayEpisodeRow(row.overridden, draftsByEpisodeId[row.episodeId]),
  }))
  const shown = overriddenOnly ? marks.filter((mark) => mark.overridden) : marks

  return (
    <section
      aria-label="회차 선택"
      className="border-border bg-surface flex flex-col gap-3 rounded-[16px] border px-5 py-4"
    >
      <div className="flex items-center gap-4">
        <form
          className="flex items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault()
            void jumpToEpisode()
          }}
        >
          {/* 시안의 입력 폭이 좁다 — 세 자리 숫자만 들어오는 칸이라 본문 폭을 먹지 않게 묶는다. */}
          <span className="w-28">
            <TextInput
              label="회차 점프"
              value={jumpInput}
              onChange={(value: string) => setJumpInput(value)}
              size="sm"
            />
          </span>
          <Button
            type="submit"
            variant="secondary"
            size="sm"
            label="이동"
            aria-label="회차 번호로 이동"
          />
        </form>
        {/* 서버에 예외만 거르는 질의가 없다 — 보고 있는 페이지 안에서만 거른다(§3.2 계약 확장 필요). */}
        <CheckboxInput
          label="이 페이지의 직접 설정된 회차만"
          value={overriddenOnly}
          onChange={(value: boolean) => setOverriddenOnly(value)}
        />
        <p className="text-secondary ml-auto flex items-center gap-3 text-[12px]">
          <span className="flex items-center gap-1">
            <span className="bg-brand-coral h-2 w-2 rounded-full" />
            직접 설정
          </span>
          <span className="flex items-center gap-1">
            <span className="bg-border h-2 w-2 rounded-full" />
            작품 기본 상속
          </span>
        </p>
      </div>

      <div role="group" aria-label="시즌 필터" className="flex flex-wrap gap-2">
        <SeasonChip
          label="전체"
          active={season === undefined}
          onClick={() => {
            setSeason(undefined)
            setPage(1)
          }}
        />
        {Array.from(
          { length: seasons.data?.seasonCount ?? 0 },
          (_, index) => index + 1,
        ).map((number) => (
          <SeasonChip
            key={number}
            label={`S${number}`}
            active={season === number}
            onClick={() => {
              setSeason(number)
              // 시즌을 바꾸면 모수가 달라진다 — 보던 페이지 번호를 그대로 쓰면 엉뚱한 구간이 뜬다.
              setPage(1)
            }}
          />
        ))}
      </div>

      <div className="flex items-center gap-3">
        <Button
          variant="secondary"
          size="sm"
          label="<"
          aria-label="이전 페이지"
          isDisabled={page <= 1}
          onClick={() => setPage((current) => current - 1)}
        />
        <span className="text-primary text-[13px] font-bold tabular-nums">
          {rows.length > 0
            ? `${rows[0]?.absoluteNumber}–${rows[rows.length - 1]?.absoluteNumber}화 · ${page} / ${lastPage}`
            : `${page} / ${lastPage}`}
        </span>
        <Button
          variant="secondary"
          size="sm"
          label=">"
          aria-label="다음 페이지"
          isDisabled={page >= lastPage}
          onClick={() => setPage((current) => current + 1)}
        />
        <p className="text-secondary text-[12px]">
          칸의 숫자는 통산 회차입니다 — 시즌 탭은 걸러 보는 장치일 뿐 번호를
          바꾸지 않습니다.
        </p>
      </div>

      {jumpFailure && <p className="text-error text-[12px]">{jumpFailure}</p>}

      {episodes.isError ? (
        <AreaError area="회차 목록" onRetry={() => void episodes.refetch()} />
      ) : shown.length === 0 ? (
        <EmptyState
          title="회차가 없습니다"
          description="이 구간에는 보여 줄 회차가 없습니다. 시즌 탭이나 필터를 바꿔 보세요."
        />
      ) : (
        <ul className="grid grid-cols-10 gap-2">
          {shown.map(({ row, overridden, unpublished }) => (
            <li key={row.episodeId}>
              <button
                type="button"
                aria-current={selected?.episodeId === row.episodeId}
                aria-label={`${row.absoluteNumber}화 · ${
                  overridden ? '직접 설정됨' : '상속 중'
                }${unpublished ? ' · 미반영' : ''}`}
                onClick={() => onSelect(row)}
                className={`w-full rounded-[8px] border py-1.5 text-[13px] tabular-nums ${
                  selected?.episodeId === row.episodeId
                    ? 'bg-accent text-on-accent border-transparent'
                    : overridden
                      ? 'bg-brand-coral-soft text-brand-coral border-transparent'
                      : 'border-border bg-surface text-primary'
                }`}
              >
                {row.absoluteNumber}
                {unpublished && (
                  <span aria-hidden="true" className="text-brand-coral">
                    •
                  </span>
                )}
              </button>
            </li>
          ))}
        </ul>
      )}

      {selected && (
        <div className="border-border flex flex-wrap items-center gap-2 rounded-[12px] border px-4 py-3">
          <span className="text-primary text-[13px] font-bold tabular-nums">
            {selected.absoluteNumber}화
          </span>
          <span className="text-secondary text-[12px]">
            {/* 보이는 번호를 못 만들면 시즌만 적는다(PRD-FDH-371 NFR-2). */}
            통산 {selected.absoluteNumber}화 ·{' '}
            {displayLabelOf(selected.absoluteNumber) ??
              `시즌 ${selected.seasonNumber}`}
            {selected.title ? ` · ${selected.title}` : ''}
          </span>
          {inherited !== null && (
            <span
              className={`rounded-[6px] px-2 py-0.5 text-[11px] font-bold ${
                inherited
                  ? 'bg-muted text-secondary'
                  : 'bg-brand-coral-soft text-brand-coral'
              }`}
            >
              {inherited ? '작품 기본 상속 중' : '직접 설정됨'}
            </span>
          )}
          <span className="text-secondary text-[12px]">
            {inherited
              ? '작품 기본 구성이 그대로 적용됩니다. 이 회차만 다르게 하려면 예외를 먼저 만듭니다.'
              : '이 회차만 다른 구성을 씁니다. 상속으로 되돌리면 회차 구성이 지워집니다.'}
          </span>
        </div>
      )}
    </section>
  )
}

function SeasonChip({
  label,
  active,
  onClick,
}: {
  label: string
  active: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={`rounded-[8px] border px-3 py-1.5 text-[13px] font-bold ${
        active
          ? 'bg-accent text-on-accent border-transparent'
          : 'border-border bg-surface text-primary'
      }`}
    >
      {label}
    </button>
  )
}
