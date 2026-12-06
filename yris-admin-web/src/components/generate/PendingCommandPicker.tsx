import { useQuery } from '@tanstack/react-query'
import { CheckboxInput } from '@astryxdesign/core'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import { AreaError } from '@/components/AreaError'

interface PendingCommandPickerProps {
  animeId: number
  selectedCommandIds: string[]
  onChange: (commandIds: string[]) => void
}

/** 아는 명령 종류의 이름. 계약에 종류가 늘면 원문 슬러그가 그대로 보인다. */
const COMMAND_TYPE_LABELS: Record<string, string> = {
  block_regen: '블록 재생성',
  delta_correct: '값 교정',
  soft_hide: '내림',
  soft_hide_release: '내림 해제',
  retranslate: '재번역',
  glossary_correct: '표기 교정',
  enrich_promote: '보강 승격',
  enrich_reject: '보강 반려',
  mapping_correct: '매핑 교정',
  song_link_confirm: '곡 링크 확인',
  song_link_reject: '곡 링크 반려',
  source_mapping_correct: '소스 매핑 교정',
  subtitle_absence_confirm: '자막 부재 확인',
  entity_merge: '인물 묶기',
  entity_unmerge: '인물 묶음 풀기',
  cast_designate: '출연 목록 지정',
  cast_designate_clear: '출연 목록 지정 해제',
  portrait_reveal: '초상 공개 회차',
  portrait_reveal_clear: '초상 공개 회차 해제',
  entity_split: '회차 기준 나누기',
  entity_split_clear: '나누기 해제',
}

/**
 * 적재 시각은 한국 시간으로 고정해 읽는다 — 어드민이 한 시간대에서 일하고, 브라우저 설정에
 * 따라 같은 명령이 다른 시각으로 보이면 "언제 들어온 판정인가"를 서로 다르게 말하게 된다.
 */
const ENQUEUED_AT_FORMAT = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

function formatEnqueuedAt(createdAt: string) {
  const enqueuedAt = new Date(createdAt)
  return Number.isNaN(enqueuedAt.getTime())
    ? createdAt
    : ENQUEUED_AT_FORMAT.format(enqueuedAt)
}

/**
 * 특정 명령만 고를 때의 체크 목록. 이 컴포넌트가 마운트되는 시점이 곧 조회 시점이다.
 *
 * 조회가 실패해도 작품 선택과 나머지 폼은 그대로 동작한다 — 이 영역만 오류·재시도로 선다.
 * 응답의 활성 잡 값은 읽지 않는다. 발주 잠금은 선택 목록의 행 값이 판정한다.
 */
export function PendingCommandPicker({
  animeId,
  selectedCommandIds,
  onChange,
}: PendingCommandPickerProps) {
  const { data, isPending, isError, refetch } = useQuery(
    pendingCommandsQueryOptions(animeId),
  )

  function toggleCommand(commandId: string, isChecked: boolean) {
    onChange(
      isChecked
        ? [...selectedCommandIds, commandId]
        : selectedCommandIds.filter((id) => id !== commandId),
    )
  }

  if (isPending) {
    return <p className="text-secondary text-[12px]">불러오는 중</p>
  }

  if (isError) {
    return (
      <AreaError
        area="미소화 명령 목록"
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  return (
    <div
      role="group"
      aria-label="미소화 명령 목록"
      className="flex flex-col gap-2"
    >
      {data.items.length === 0 ? (
        <p className="text-secondary text-[12px]">미소화 명령이 없습니다</p>
      ) : (
        // 명령이 많으면 폼이 끝없이 길어진다 — 대여섯 행에서 멈추고 안에서 스크롤한다.
        <ul className="flex max-h-80 flex-col gap-1.5 overflow-y-auto pr-1">
          {data.items.map((command) => (
            <li
              key={command.commandId}
              className="min-w-0 truncate"
              // 대상 라벨은 길면 잘리므로 전체 값을 툴팁으로 남긴다.
              title={command.targetLabel}
            >
              <CheckboxInput
                label={`${COMMAND_TYPE_LABELS[command.commandType] ?? command.commandType} · ${command.targetLabel}`}
                description={formatEnqueuedAt(command.createdAt)}
                value={selectedCommandIds.includes(command.commandId)}
                onChange={(isChecked) =>
                  toggleCommand(command.commandId, isChecked)
                }
              />
            </li>
          ))}
        </ul>
      )}

      {selectedCommandIds.length === 0 && (
        <p className="text-secondary text-[12px]">
          선택한 명령이 없습니다 — 이대로 실행하면 미소화 전체가 소화됩니다
        </p>
      )}
    </div>
  )
}
