import { useId, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { PlotBasisLegend } from '@/components/plot-basis/PlotBasisCells'
import {
  CELL_BASE_CLASS,
  CELL_CLASSES,
  CELL_LABELS,
  cellKind,
  isDesignated,
  lastOrdinal,
  tailStart,
} from '@/components/plot-basis/plot-basis'
import type { PlotBasisEpisode, SubtitleBasis } from '@/schemas/anime'
import {
  normalizeSubtitleBasis,
  sortedOrdinals,
} from './registration-form-state'

/**
 * 회차 목록 — 회차별 줄거리 원천을 보이고 수집 전 회차의 원천을 지정한다(SPEC-FDH-135-plot-basis-ui §2).
 *
 * 수집 때 원천이 정해진 회차는 바꿀 수 없다(SD-19) — 정해진 회차의 원천을 바꾸려면 그 회차를 다시
 * 만들어야 하는데, 그 동작은 이 화면에 없다. 그래서 칸은 정해진 원천(면)과 수집 전 지정(테두리)을
 * 모양으로 가르고, 라디오는 수집 전 회차에만 닿는다.
 *
 * 어느 칸을 골랐는지는 이 컴포넌트 안의 상태다 — 폼 값은 지정(`value`) 하나뿐이다(§5).
 */

interface PlotBasisEpisodeListProps {
  episodes: readonly PlotBasisEpisode[]
  value: SubtitleBasis
  onChange: (next: SubtitleBasis) => void
  /** 지정 조작만 잠근다 — 칸을 골라 원천을 보는 것은 잠그지 않는다. */
  disabled?: boolean
}

/** 이보다 회차가 많으면 「찾기」를 둔다 — 세 줄 안이면 눈으로 바로 찾는다. */
const FIND_THRESHOLD = 30

interface Selection {
  /** Shift 구간의 기준 칸. */
  anchor: number
  from: number
  to: number
}

export function PlotBasisEpisodeList({
  episodes,
  value,
  onChange,
  disabled = false,
}: PlotBasisEpisodeListProps) {
  const [selection, setSelection] = useState<Selection | null>(null)
  const [findInput, setFindInput] = useState('')
  const cellRefs = useRef(new Map<number, HTMLButtonElement>())
  const last = lastOrdinal(episodes)
  const selected =
    selection === null
      ? []
      : episodes.filter(
          (episode) =>
            episode.episodeOrdinal >= selection.from &&
            episode.episodeOrdinal <= selection.to,
        )

  function pick(ordinal: number, extend: boolean) {
    if (extend && selection !== null) {
      setSelection({
        anchor: selection.anchor,
        from: Math.min(selection.anchor, ordinal),
        to: Math.max(selection.anchor, ordinal),
      })
      return
    }
    setSelection({ anchor: ordinal, from: ordinal, to: ordinal })
  }

  function find() {
    const ordinal = Number(findInput)
    const cell = cellRefs.current.get(ordinal)
    if (cell === undefined) return
    setSelection({ anchor: ordinal, from: ordinal, to: ordinal })
    // 포커스가 칸까지 스크롤한다 — 긴 목록에서 찾은 칸이 화면 밖에 있을 수 있다.
    cell.focus()
  }

  /**
   * 고른 칸 중 수집 전 회차에만 지정을 건다. 바탕은 지금 목록으로 맞춘 지정이다 — 저장 사이에 목록이
   * 자라 「N화 이후」가 목록 안으로 들어왔어도 칸 하나만 자동으로 돌릴 수 있게.
   */
  function designate(ordinals: readonly number[], subtitle: boolean) {
    const base = normalizeSubtitleBasis(value, episodes)
    const next = new Set(base.ordinals)
    for (const ordinal of ordinals) {
      if (subtitle) next.add(ordinal)
      else next.delete(ordinal)
    }
    onChange({ ...base, ordinals: sortedOrdinals([...next]) })
  }

  function setTail(subtitle: boolean) {
    onChange({
      ...normalizeSubtitleBasis(value, episodes),
      fromOrdinal: subtitle ? last + 1 : null,
    })
  }

  const tail = (
    <SourceRadios
      label={`${tailStart(last, value.fromOrdinal)}화 이후`}
      isLabelVisible
      subtitle={value.fromOrdinal !== null}
      disabled={disabled}
      onChange={setTail}
    />
  )

  // 회차가 없으면(등록 화면 · 잡 실행 이력 없음) 끝 줄 「1화 이후」만 있다.
  if (episodes.length === 0) {
    return <div className="flex flex-col gap-2">{tail}</div>
  }

  return (
    <div className="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center gap-3">
        <PlotBasisLegend />
        {episodes.length > FIND_THRESHOLD && (
          <div className="ml-auto flex items-center gap-1.5">
            <label className="text-secondary flex items-center gap-1.5 text-[12px]">
              회차
              <input
                type="number"
                min={1}
                value={findInput}
                aria-label="찾을 회차"
                onChange={(event) => setFindInput(event.target.value)}
                onKeyDown={(event) => {
                  // 폼 안의 입력이라 Enter가 저장을 부른다 — 찾기로 돌린다.
                  if (event.key !== 'Enter') return
                  event.preventDefault()
                  find()
                }}
                className="border-border text-primary h-8 w-16 rounded-[4px] border px-2 text-[13px]"
              />
            </label>
            <button
              type="button"
              onClick={find}
              className="border-border text-primary h-8 rounded-[4px] border px-3 text-[12px]"
            >
              찾기
            </button>
          </div>
        )}
      </div>

      <div className="flex flex-wrap items-start gap-5">
        <div className="flex flex-col gap-2">
          {/* 10화씩 한 줄 — 긴 목록은 이 안에서만 스크롤한다(폼 전체가 늘어나지 않게). */}
          <div
            role="group"
            aria-label="회차 목록"
            className="grid max-h-[27rem] grid-cols-[repeat(10,2.5rem)] gap-1 overflow-y-auto p-1 select-none"
          >
            {episodes.map((episode) => {
              const kind = cellKind(episode, value)
              const isSelected =
                selection !== null &&
                episode.episodeOrdinal >= selection.from &&
                episode.episodeOrdinal <= selection.to
              return (
                <button
                  key={episode.episodeOrdinal}
                  type="button"
                  ref={(element) => {
                    if (element === null)
                      cellRefs.current.delete(episode.episodeOrdinal)
                    else cellRefs.current.set(episode.episodeOrdinal, element)
                  }}
                  aria-label={`${episode.episodeOrdinal}화 ${CELL_LABELS[kind]}`}
                  aria-pressed={isSelected}
                  onClick={(event) =>
                    pick(episode.episodeOrdinal, event.shiftKey)
                  }
                  className={`${CELL_BASE_CLASS} ${CELL_CLASSES[kind]} cursor-pointer ${
                    isSelected
                      ? 'outline-primary font-bold outline-2 outline-offset-1'
                      : ''
                  }`}
                >
                  {episode.episodeOrdinal}
                </button>
              )
            })}
          </div>
          {tail}
          <p className="text-secondary text-[11px]">Shift+클릭으로 구간 선택</p>
        </div>

        <SelectionPanel
          selected={selected}
          value={value}
          disabled={disabled}
          onDesignate={designate}
        />
      </div>
    </div>
  )
}

/** 고른 칸의 원천 — 하나면 그 회차, 구간이면 수집 전 회차 수와 제외되는 정해진 회차 수. */
function SelectionPanel({
  selected,
  value,
  disabled,
  onDesignate,
}: {
  selected: readonly PlotBasisEpisode[]
  value: SubtitleBasis
  disabled: boolean
  onDesignate: (ordinals: readonly number[], subtitle: boolean) => void
}) {
  const pending = selected
    .filter((episode) => episode.state === 'pending')
    .map((episode) => episode.episodeOrdinal)
  const designatedCount = pending.filter((ordinal) =>
    isDesignated(ordinal, value),
  ).length
  // 구간에 자동과 자막 지정이 섞이면 어느 쪽도 고른 상태로 그리지 않는다.
  const subtitle =
    designatedCount === pending.length
      ? true
      : designatedCount === 0
        ? false
        : null

  return (
    <section
      aria-label="고른 회차"
      className="border-border flex min-w-60 flex-[1_1_15rem] flex-col gap-3 rounded-[6px] border p-4"
    >
      {selected.length === 0 ? (
        <p className="text-secondary text-[12px]">
          칸을 고르면 그 회차의 원천과 위키 줄거리 분량이 보입니다.
        </p>
      ) : selected.length === 1 ? (
        <EpisodeDetail episode={selected[0]} />
      ) : (
        <p className="text-primary text-[16px] font-bold">
          {`${selected[0].episodeOrdinal}–${selected.at(-1)?.episodeOrdinal ?? ''}화 (${selected.length}화)`}
        </p>
      )}

      {selected.length > 0 &&
        (pending.length === 0 ? (
          <LockedNote />
        ) : (
          <div className="flex flex-col gap-2">
            <p className="text-secondary text-[12px]">
              {selected.length === 1
                ? '수집할 때 쓸 원천'
                : `수집 전 ${pending.length}화에 적용${
                    selected.length > pending.length
                      ? ` · 정해진 ${selected.length - pending.length}화는 제외`
                      : ''
                  }`}
            </p>
            <SourceRadios
              label="수집 때 원천"
              subtitle={subtitle}
              disabled={disabled}
              onChange={(next) => onDesignate(pending, next)}
            />
          </div>
        ))}
    </section>
  )
}

function EpisodeDetail({ episode }: { episode: PlotBasisEpisode }) {
  return (
    <>
      <p className="text-primary text-[16px] font-bold">
        {episode.episodeOrdinal}화
      </p>
      <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1.5 text-[13px]">
        <dt className="text-secondary">원천</dt>
        <dd className="text-primary">{describeBasis(episode)}</dd>
        <dt className="text-secondary">위키 줄거리</dt>
        <dd className="text-primary">{describeWikiChars(episode)}</dd>
      </dl>
    </>
  )
}

function describeBasis(episode: PlotBasisEpisode): string {
  if (episode.state === 'pending') return '수집 전'
  // 지정으로 자막이 된 회차는 위키가 길어도 자막이다 — 왜 자막인지 함께 적는다.
  if (episode.reason === 'forced_subtitle') return '자막 (지정)'
  return CELL_LABELS[episode.state]
}

function describeWikiChars(episode: PlotBasisEpisode): string {
  if (episode.wikiEnglishChars === null) return '—'
  const chars = `영어 ${episode.wikiEnglishChars.toLocaleString('ko-KR')}자`
  return episode.reason === 'thin_wiki_plot' ? `${chars} · 기준 미만` : chars
}

function LockedNote() {
  return (
    <p className="text-secondary flex items-center gap-1.5 text-[12px]">
      <svg
        aria-hidden="true"
        width="14"
        height="14"
        viewBox="0 0 14 14"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.4"
      >
        <rect x="2.5" y="6" width="9" height="6" rx="1" />
        <path d="M4.5 6V4.5a2.5 2.5 0 015 0V6" />
      </svg>
      수집 때 정해져 바꿀 수 없음
    </p>
  )
}

/**
 * 「자동 / 자막」 두 칸 라디오. `subtitle`이 `null`이면 섞인 상태라 어느 쪽도 고르지 않은 채로 둔다 —
 * 어느 쪽을 눌러도 바뀐다.
 */
function SourceRadios({
  label,
  isLabelVisible = false,
  subtitle,
  disabled,
  onChange,
}: {
  label: string
  isLabelVisible?: boolean
  subtitle: boolean | null
  disabled: boolean
  onChange: (subtitle: boolean) => void
}) {
  const name = useId()
  return (
    <div className="flex items-center gap-2.5">
      {isLabelVisible && (
        <span aria-hidden="true" className="text-primary text-[13px]">
          {label}
        </span>
      )}
      <div
        role="radiogroup"
        aria-label={label}
        className="border-border flex overflow-hidden rounded-[4px] border"
      >
        <Segment
          name={name}
          checked={subtitle === false}
          disabled={disabled}
          onSelect={() => onChange(false)}
        >
          자동
        </Segment>
        <Segment
          name={name}
          checked={subtitle === true}
          disabled={disabled}
          onSelect={() => onChange(true)}
        >
          자막
        </Segment>
      </div>
    </div>
  )
}

function Segment({
  name,
  checked,
  disabled,
  onSelect,
  children,
}: {
  name: string
  checked: boolean
  disabled: boolean
  onSelect: () => void
  children: ReactNode
}) {
  return (
    <label className="text-primary has-[input:checked]:bg-accent-bg has-[input:checked]:text-on-accent has-[input:focus-visible]:outline-primary flex h-8 min-w-13 cursor-pointer items-center justify-center px-3 text-[12px] has-[input:disabled]:cursor-not-allowed has-[input:disabled]:opacity-50 has-[input:focus-visible]:outline-2 has-[input:focus-visible]:-outline-offset-2">
      <input
        type="radio"
        name={name}
        checked={checked}
        disabled={disabled}
        onChange={onSelect}
        className="sr-only"
      />
      {children}
    </label>
  )
}
