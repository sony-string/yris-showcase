import { useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Dialog } from '@astryxdesign/core'
import { tmdbEpisodeGroupsQueryOptions } from '@/api/cowatch-titles'
import type {
  CowatchTitle,
  TmdbEpisodeGroup,
  TmdbEpisodeGroups,
} from '@/schemas/cowatch-titles'
import {
  COWATCH_MESSAGES,
  describeFailure,
  groupTypeLabel,
  unusableReasonMessage,
} from './messages'
import { BUTTON, Banner, Pill } from './ui'
import type { TitleWrites } from './use-title-writes'

interface EpisodeGroupDialogProps {
  title: CowatchTitle
  writes: TitleWrites
  onClose: () => void
}

/**
 * 시즌 나누기(SPEC-FDH-230-web §3.5 ①, SD-35) — 그 작품의 TMDB 에피소드 그룹 후보(#28)를 보이고, 하나를
 * 골라 정하거나 지금 그룹을 푼다(#29).
 *
 * 후보는 창을 열 때마다 새로 받는다. 못 쓰는 그룹은 고를 수 없고 사유를 적는다. 보내면 창을 연 채
 * 기다리고(최대 45초), 끝나면 성공·실패 모두 창을 닫는다 — 요약·오류·겹침 목록은 ① 막대 아래 한
 * 자리에 그린다(다시 받기와 같은 자리). 이 창 위에 다른 창을 열지 않는다(확인창 없음).
 */
export function EpisodeGroupDialog({
  title,
  writes,
  onClose,
}: EpisodeGroupDialogProps) {
  const headingId = useId()
  const groups = useQuery(tmdbEpisodeGroupsQueryOptions(title.cowatchTitleId))
  const [picked, setPicked] = useState<string | null>(null)
  const write = writes.setEpisodeGroup
  const current = title.tmdbEpisodeGroup
  const selectedGroupId = groups.data?.selectedGroupId ?? null
  const choice = picked ?? selectedGroupId
  const chosen = groups.data?.groups.find((group) => group.groupId === choice)
  const canApply =
    chosen !== undefined &&
    chosen.usable &&
    chosen.groupId !== selectedGroupId &&
    !writes.isWriting

  function submit(groupId: string | null, name: string | null) {
    write.mutate({ groupId, name }, { onSettled: onClose })
  }

  return (
    <Dialog
      isOpen
      width={640}
      maxHeight="90vh"
      padding={6}
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            시즌 나누기 · TMDB 에피소드 그룹
          </h2>
          <p className="text-secondary text-[11px]">
            그룹을 고르면 TMDB를 다시 받아 그 묶음대로 같이보기 시즌·화를 바로
            매긴다. 직접 고친 번호와 직접 추가한 회차는 그대로다
          </p>
          <p className="text-primary text-[12px] font-bold">
            {current === null
              ? '지금: 그룹 없음 · TMDB 시즌·화 그대로'
              : `지금: 그룹 「${current.name}」`}
          </p>
        </div>

        <GroupArea
          isLoading={groups.isPending}
          error={groups.error}
          data={groups.data}
          choice={choice}
          onPick={setPicked}
        />

        <div className="flex flex-wrap items-center justify-end gap-2">
          {write.isPending && (
            <span role="status" className="text-secondary mr-auto text-[11px]">
              {`나누는 중 · ${COWATCH_MESSAGES.maxWait}`}
            </span>
          )}
          {current !== null && (
            <button
              type="button"
              className={BUTTON.outlineMd}
              disabled={writes.isWriting}
              onClick={() => submit(null, null)}
            >
              그룹 풀기
            </button>
          )}
          <button type="button" className={BUTTON.outlineMd} onClick={onClose}>
            취소
          </button>
          <button
            type="button"
            className={BUTTON.dark}
            aria-busy={write.isPending}
            disabled={!canApply}
            onClick={() => {
              if (chosen !== undefined) submit(chosen.groupId, chosen.name)
            }}
          >
            이 그룹으로 나누기
          </button>
        </div>
      </div>
    </Dialog>
  )
}

function GroupArea({
  isLoading,
  error,
  data,
  choice,
  onPick,
}: {
  isLoading: boolean
  error: Error | null
  data: TmdbEpisodeGroups | undefined
  choice: string | null
  onPick: (groupId: string) => void
}) {
  if (error !== null) {
    return <Banner tone="error" role="alert" title={describeFailure(error)} />
  }
  if (isLoading || data === undefined) {
    return (
      <p role="status" className="text-secondary py-6 text-center text-[12px]">
        {COWATCH_MESSAGES.loading}
      </p>
    )
  }
  if (data.groups.length === 0) {
    return (
      <p role="status" className="text-primary py-6 text-center text-[12px]">
        {COWATCH_MESSAGES.noEpisodeGroups}
      </p>
    )
  }
  return (
    <div
      role="radiogroup"
      aria-label="TMDB 에피소드 그룹"
      className="flex max-h-[55vh] flex-col gap-2 overflow-y-auto"
    >
      {data.groups.map((group) => (
        <GroupOption
          key={group.groupId}
          group={group}
          isSelected={group.groupId === data.selectedGroupId}
          isChecked={group.groupId === choice}
          onPick={onPick}
        />
      ))}
    </div>
  )
}

function GroupOption({
  group,
  isSelected,
  isChecked,
  onPick,
}: {
  group: TmdbEpisodeGroup
  isSelected: boolean
  isChecked: boolean
  onPick: (groupId: string) => void
}) {
  const typeLabel = groupTypeLabel(group.type)
  return (
    <label
      className={`border-border flex gap-3 rounded-[10px] border px-4 py-3 ${
        group.usable ? 'cursor-pointer' : 'bg-muted/50 cursor-not-allowed'
      }`}
    >
      <input
        type="radio"
        name="tmdb-episode-group"
        aria-label={group.name}
        value={group.groupId}
        checked={isChecked}
        disabled={!group.usable}
        onChange={() => onPick(group.groupId)}
        className="mt-0.5"
      />
      <span className="flex min-w-0 flex-col gap-1.5">
        <span className="flex flex-wrap items-center gap-1.5">
          <span className="text-primary text-[12px] font-bold">
            {group.name}
          </span>
          {typeLabel !== null && <Pill tone="gray">{typeLabel}</Pill>}
          {isSelected && <Pill tone="blue">지금 그룹</Pill>}
        </span>
        {group.usable ? (
          <>
            <span className="flex flex-wrap gap-1.5">
              {group.seasons.map((season) => (
                <Pill key={season.seasonNumber} tone="coral">
                  {`시즌 ${season.seasonNumber} · ${season.episodeCount}화`}
                </Pill>
              ))}
            </span>
            {group.ungroupedCount > 0 && (
              <span className="text-secondary text-[11px]">
                {`그룹에 없는 저장된 회차 ${group.ungroupedCount}화는 TMDB 순서로 앞 회차 시즌에 이어 붙는다`}
              </span>
            )}
          </>
        ) : (
          <span className="text-red-vivid text-[11px]">
            {`고를 수 없다 · ${unusableReasonMessage(group.unusableReason)}`}
          </span>
        )}
      </span>
    </label>
  )
}
