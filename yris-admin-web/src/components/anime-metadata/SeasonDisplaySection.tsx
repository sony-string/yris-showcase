import { useState } from 'react'
import type { ReactNode } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { TextInput } from '@astryxdesign/core'
import {
  animeSeasonsQueryOptions,
  saveDisplayStartNumber,
} from '@/api/anime-seasons'
import { AreaError } from '@/components/AreaError'
import type { AnimeSeason } from '@/schemas/anime-seasons'
import { MetadataSection } from './MetadataSection'
import { OUTLINE_BUTTON, SOLID_BUTTON } from './controls'
import {
  METADATA_MESSAGES,
  describeStartNumberFailure,
  formatAbsoluteRange,
  formatDisplayRange,
} from './messages'

const SECTION_TITLE = '시즌 표시 번호'

/** 마지막 열은 조작 자리라 머리글을 화면에서만 숨긴다 — 회차 제목 표와 같은 규칙이다. */
const COLUMNS = [
  { label: '시즌', width: 'w-[90px]', isVisible: true },
  { label: '통산 회차', width: 'w-[150px]', isVisible: true },
  { label: '시작 번호', width: 'w-[150px]', isVisible: true },
  { label: '사용자에게 보이는 번호', width: '', isVisible: true },
  { label: '저장', width: 'w-[150px]', isVisible: false },
]

/** 편집 중인 줄 하나 — 한 번에 한 시즌만 고친다. */
interface Editing {
  seasonNumber: number
  draft: string
}

/** 서버·DB 와 같은 상한 — 표시 번호 식의 정수 넘침을 막는다. */
const MAX_START_NUMBER = 9999

/** 0~9999 정수만 받는다(PRD SD-3). `-1`·`1.5`·빈 값·상한 초과는 여기서 걸러 요청을 보내지 않는다. */
function parseStartNumber(draft: string): number | null {
  const trimmed = draft.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const value = Number(trimmed)
  return value <= MAX_START_NUMBER ? value : null
}

/**
 * 시즌 표시 번호 영역 (SPEC-FDH-371-admin-web §2) — 시즌마다 시작 번호를 보고 줄 단위로 고친다.
 *
 * 보이는 번호는 서버가 계산한 값을 그린다(ARCH D-2). 화면이 식을 쓰는 곳은 저장 전 미리보기뿐이다 —
 * 아직 서버에 없는 값이라서. 저장 뒤에는 조회를 무효화해 다시 서버 값으로 서고, 같은 조회를 읽는
 * 병기 네 곳도 함께 바뀐다(D-5).
 */
export function SeasonDisplaySection({ animeId }: { animeId: string }) {
  const queryClient = useQueryClient()
  const seasonsQuery = animeSeasonsQueryOptions(animeId)
  const { data, isPending, isError, refetch } = useQuery(seasonsQuery)
  const [editing, setEditing] = useState<Editing | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: (variables: { seasonNumber: number; value: number }) =>
      saveDisplayStartNumber(animeId, variables.seasonNumber, variables.value),
    onSuccess: () => {
      setEditing(null)
      setNotice(null)
      void queryClient.invalidateQueries({ queryKey: seasonsQuery.queryKey })
    },
    onError: (error) => {
      setNotice(describeStartNumberFailure(error))
      // 없는 시즌이면 목록이 이미 바뀐 것이다 — 서버 값으로 다시 세운다.
      void queryClient.invalidateQueries({ queryKey: seasonsQuery.queryKey })
    },
  })

  function handleSave() {
    if (editing === null) return
    const value = parseStartNumber(editing.draft)
    if (value === null) {
      setNotice(METADATA_MESSAGES.invalidStartNumber)
      return
    }
    mutation.mutate({ seasonNumber: editing.seasonNumber, value })
  }

  if (isPending) {
    return (
      <SeasonShell>
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {METADATA_MESSAGES.loading}
        </p>
      </SeasonShell>
    )
  }

  if (isError) {
    return (
      <SeasonShell>
        <div className="px-[22px] pb-5">
          <AreaError
            area={SECTION_TITLE}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </SeasonShell>
    )
  }

  if (data.seasons.length === 0) {
    return (
      <SeasonShell>
        <p
          role="status"
          className="border-border text-secondary border-t py-10 text-center text-[13px]"
        >
          {METADATA_MESSAGES.emptySeasons}
        </p>
      </SeasonShell>
    )
  }

  return (
    <SeasonShell>
      <table
        aria-label="시즌 표시 번호 목록"
        className="w-full border-collapse"
      >
        <thead>
          <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
            {COLUMNS.map((column, index) => (
              <th
                key={column.label}
                scope="col"
                className={`py-[9px] font-bold ${column.width} ${index === 0 ? 'pl-[22px]' : ''} ${index === COLUMNS.length - 1 ? 'pr-[22px]' : 'pr-[14px]'}`}
              >
                <span className={column.isVisible ? '' : 'sr-only'}>
                  {column.label}
                </span>
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {data.seasons.map((season) => (
            <SeasonRow
              key={season.seasonNumber}
              season={season}
              draft={
                editing?.seasonNumber === season.seasonNumber
                  ? editing.draft
                  : null
              }
              notice={
                editing?.seasonNumber === season.seasonNumber ? notice : null
              }
              isLocked={editing !== null}
              isSaving={mutation.isPending}
              onEdit={() => {
                setNotice(null)
                setEditing({
                  seasonNumber: season.seasonNumber,
                  draft: String(season.displayStartNumber),
                })
              }}
              onDraftChange={(draft) =>
                setEditing({ seasonNumber: season.seasonNumber, draft })
              }
              onSave={handleSave}
              onCancel={() => {
                setEditing(null)
                setNotice(null)
              }}
            />
          ))}
        </tbody>
      </table>
      <p className="border-border text-secondary border-t px-[22px] pt-[10px] pb-4 text-[12px]">
        {METADATA_MESSAGES.seasonFootnote}
      </p>
    </SeasonShell>
  )
}

interface SeasonRowProps {
  season: AnimeSeason
  /** 이 줄을 고치는 중이면 입력값, 아니면 `null`. */
  draft: string | null
  notice: string | null
  /** 어느 줄이든 고치는 중이면 다른 줄의 「고치기」를 막는다. */
  isLocked: boolean
  isSaving: boolean
  onEdit: () => void
  onDraftChange: (draft: string) => void
  onSave: () => void
  onCancel: () => void
}

function SeasonRow({
  season,
  draft,
  notice,
  isLocked,
  isSaving,
  onEdit,
  onDraftChange,
  onSave,
  onCancel,
}: SeasonRowProps) {
  const name = `시즌 ${season.seasonNumber}`
  const current = formatDisplayRange(
    season.seasonNumber,
    season.episodes.map((episode) => episode.displayEpisodeNumber),
  )
  const next = draft === null ? null : parseStartNumber(draft)
  // 미리보기는 저장 전 값이라 서버가 아직 모른다 — 서버 식(시즌 안 번호 − 1 + 시작 번호)을 그대로 따른다.
  const preview =
    next === null || next === season.displayStartNumber
      ? null
      : formatDisplayRange(
          season.seasonNumber,
          season.episodes.map((episode) => episode.episodeNumber - 1 + next),
        )
  const isEditing = draft !== null

  return (
    <tr
      className={`border-border border-t text-[13px] ${isEditing ? 'bg-brand-coral-tint' : ''}`}
    >
      <td className="text-primary py-[13px] pr-[14px] pl-[22px] font-bold">
        {name}
      </td>
      <td className="text-secondary py-[13px] pr-[14px]">
        {formatAbsoluteRange(
          season.episodes.map((episode) => episode.absoluteNumber),
        )}
      </td>
      <td className="py-[13px] pr-[14px]">
        {isEditing ? (
          <TextInput
            label={`${name} 시작 번호`}
            isLabelHidden
            size="sm"
            width={72}
            value={draft}
            isDisabled={isSaving}
            onChange={(value: string) => onDraftChange(value)}
            onEnter={onSave}
          />
        ) : (
          <span className="text-primary">
            {season.displayStartNumber}
            {season.displayStartNumber === 1 && (
              <span className="text-secondary ml-1 text-[12px]">(기본)</span>
            )}
          </span>
        )}
        {notice && (
          <p role="status" className="text-brand-coral mt-1 text-[12px]">
            {notice}
          </p>
        )}
      </td>
      <td className="text-primary py-[13px] pr-[14px]">
        {preview === null ? (
          current
        ) : (
          <>
            <s className="text-secondary">{current}</s>
            {' → '}
            <b>{preview}</b>
          </>
        )}
      </td>
      <td className="py-[13px] pr-[22px] text-right">
        {isEditing ? (
          <div className="flex justify-end gap-2">
            <button
              type="button"
              className={`${OUTLINE_BUTTON} w-[60px]`}
              aria-label={`${name} 취소`}
              onClick={onCancel}
            >
              취소
            </button>
            <button
              type="button"
              className={`${SOLID_BUTTON} w-[60px]`}
              aria-label={`${name} 저장`}
              disabled={isSaving}
              onClick={onSave}
            >
              저장
            </button>
          </div>
        ) : (
          <button
            type="button"
            className={`${OUTLINE_BUTTON} w-[88px] font-bold`}
            aria-label={`${name} 고치기`}
            disabled={isLocked}
            onClick={onEdit}
          >
            고치기
          </button>
        )}
      </td>
    </tr>
  )
}

/** 로딩·오류·정상이 같은 머리를 쓴다 — 영역 이름과 꼬리표가 상태마다 달라지면 안 된다. */
function SeasonShell({ children }: { children: ReactNode }) {
  return (
    <MetadataSection
      title={SECTION_TITLE}
      description={METADATA_MESSAGES.seasonSectionDescription}
      timing={METADATA_MESSAGES.seasonTiming}
    >
      {children}
    </MetadataSection>
  )
}
