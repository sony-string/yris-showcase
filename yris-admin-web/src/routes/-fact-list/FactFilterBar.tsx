import type { FocusEvent, FormEvent } from 'react'
import { Link } from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import { factListQueryOptions } from '@/api/fact-list'
import {
  describeBlockType,
  orderBlockTypes,
} from '@/components/review/block-types'
import { BLOCK_TYPES } from '@/components/review/block-types'
import type { FactFieldRules } from '@/schemas/fact-list'
import {
  FACT_LIST_MESSAGES,
  RISK_FILTER_LABELS,
  subjectChipLabel,
} from './messages'
import { FACT_RISK_FILTERS } from './search-schema'
import type { FactSearch } from './search-schema'

const CONTROL =
  'border-border bg-surface text-primary rounded-[8px] border px-[12px] py-[7px] text-[12.5px]'
const CHIP =
  'border-border bg-muted text-primary rounded-full border px-[10px] py-[3px] text-[12px]'

interface FactFilterBarProps {
  animeId: number
  search: FactSearch
  /** 필드 규칙의 블록 순서 — 규칙을 못 읽었으면 undefined라 아는 블록 목록으로 물러선다. */
  rules: FactFieldRules | undefined
  onChange: (next: Partial<FactSearch>) => void
}

/** 블록 선택지 — 규칙 순서, 규칙이 없으면 아는 블록에서 시즌 요약(사실 없음)을 뺀 목록. */
function blockOptions(rules: FactFieldRules | undefined) {
  if (rules) return rules.blocks.map((block) => block.blockType)
  return orderBlockTypes([...BLOCK_TYPES]).filter(
    (blockType) => blockType !== 'season-summary',
  )
}

/**
 * 필터 바 — 회차·블록·위험·대상. 값의 원천은 주소이고 이 컴포넌트는 바꿀 값만 올린다.
 *
 * 회차는 숫자 입력이다(진행 회차 조회는 개요 폴링을 끌어온다). 입력 중 값은 입력 칸이 들고
 * 확정(Enter·초점 이동) 때 올린다 — 글자마다 주소를 바꾸면 그때마다 첫 쪽부터 다시 받는다.
 * 주소의 회차가 바뀌면 칸을 새로 세워 그 값에서 다시 시작한다.
 */
export function FactFilterBar({
  animeId,
  search,
  rules,
  onChange,
}: FactFilterBarProps) {
  const list = useInfiniteQuery(factListQueryOptions(animeId, search))
  // 대상 칩 이름 — 받은 대상의 영어 이름(저장 키·대표 키 모두로), 없으면 키를 그대로 쓴다.
  const subjectNames = new Map(
    (list.data?.pages.flatMap((page) => page.subjects) ?? []).flatMap(
      (subject) =>
        [subject.subjectKey, ...subject.foldKeys].map(
          (key) => [key, subject.labelEn] as const,
        ),
    ),
  )
  function commitEpisode(input: HTMLInputElement) {
    const raw = input.value
    const value = Number(raw)
    const next =
      raw.trim() === '' || !Number.isInteger(value) || value < 1
        ? undefined
        : value
    if (next !== search.episode) onChange({ episode: next })
    if (next === undefined) input.value = ''
  }

  function handleEpisodeSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const input = event.currentTarget.elements.namedItem('episode')
    if (input instanceof HTMLInputElement) commitEpisode(input)
  }

  const subjects = search.subject ?? []

  return (
    <section
      aria-label={FACT_LIST_MESSAGES.filterRegion}
      className="border-border bg-surface flex flex-wrap items-end gap-3 rounded-lg border px-[18px] py-3"
    >
      <form onSubmit={handleEpisodeSubmit}>
        <label className="flex flex-col gap-1 text-[12px]">
          <span className="text-secondary">
            {FACT_LIST_MESSAGES.episodeFilter} (
            {FACT_LIST_MESSAGES.episodeFilterHint})
          </span>
          <input
            type="number"
            min={1}
            inputMode="numeric"
            className={`${CONTROL} w-24`}
            name="episode"
            key={search.episode ?? 'all'}
            defaultValue={search.episode ?? ''}
            onBlur={(event: FocusEvent<HTMLInputElement>) =>
              commitEpisode(event.currentTarget)
            }
          />
        </label>
      </form>

      <label className="flex flex-col gap-1 text-[12px]">
        <span className="text-secondary">{FACT_LIST_MESSAGES.blockFilter}</span>
        <select
          className={CONTROL}
          value={search.block ?? ''}
          onChange={(event) =>
            onChange({ block: event.target.value || undefined })
          }
        >
          <option value="">{FACT_LIST_MESSAGES.filterAll}</option>
          {blockOptions(rules).map((blockType) => (
            <option key={blockType} value={blockType}>
              {describeBlockType(blockType)}
            </option>
          ))}
        </select>
      </label>

      <label className="flex flex-col gap-1 text-[12px]">
        <span className="text-secondary">{FACT_LIST_MESSAGES.riskFilter}</span>
        <select
          className={CONTROL}
          value={search.risk ?? ''}
          onChange={(event) =>
            onChange({
              risk:
                (event.target.value as FactSearch['risk'] | '') || undefined,
            })
          }
        >
          <option value="">{FACT_LIST_MESSAGES.filterAll}</option>
          {FACT_RISK_FILTERS.map((risk) => (
            <option key={risk} value={risk}>
              {RISK_FILTER_LABELS[risk]}
            </option>
          ))}
        </select>
      </label>

      {subjects.map((key) => {
        const name = subjectNames.get(key) ?? key
        return (
          <button
            key={key}
            type="button"
            className={CHIP}
            aria-label={`대상 ${name} 필터 풀기`}
            onClick={() => {
              const rest = subjects.filter((other) => other !== key)
              onChange({ subject: rest.length > 0 ? rest : undefined })
            }}
          >
            {subjectChipLabel(name)}
          </button>
        )
      })}

      <Link
        to="/anime/$animeId/facts"
        params={{ animeId: String(animeId) }}
        search={{}}
        className="text-brand-coral py-[7px] text-[12.5px] font-bold"
      >
        {FACT_LIST_MESSAGES.clearFilter}
      </Link>
    </section>
  )
}
