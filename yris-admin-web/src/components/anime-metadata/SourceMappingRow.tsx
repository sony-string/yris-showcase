import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { confirmSourceMapping } from '@/api/anime-metadata'
import type { SourceMappingRow as SourceMappingRowData } from '@/schemas/anime-metadata'
import { MetadataChip } from './MetadataChip'
import { SOLID_BUTTON } from './controls'
import {
  MAPPING_STATE_REVIEW_REQUIRED,
  METADATA_MESSAGES,
  describeConfirmFailure,
  describeMappingRowState,
  describeMarker,
  formatPendingConfirm,
  formatSourceFacts,
  mappingStateTone,
} from './messages'
import { useMetadataRefresh } from './use-metadata-refresh'

interface SourceMappingRowProps {
  animeId: string
  row: SourceMappingRowData
  /** 1부터 회차 목록 전량까지 — 그 작품이 수집한 회차 축의 범위다(SPEC §3). */
  ordinalOptions: { value: string; label: string }[]
}

/**
 * 소스 항목 한 줄 — 소스가 준 값을 보여 주고 통산 회차를 지정한다.
 *
 * 확정은 즉시 반영이 아니라 명령 적재다(US-3.3). 적재한 뒤에는 그 행의 확정 수단을 닫아
 * 같은 행을 두 번 확정하지 않게 한다(SD-4).
 */
export function SourceMappingRow({
  animeId,
  row,
  ordinalOptions,
}: SourceMappingRowProps) {
  const refresh = useMetadataRefresh(animeId)
  const [ordinal, setOrdinal] = useState('')
  const [notice, setNotice] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: (episodeOrdinal: number) =>
      confirmSourceMapping(animeId, row.sourceKey, row.source, episodeOrdinal),
    onSuccess: () => {
      setNotice(METADATA_MESSAGES.confirmQueued)
      refresh()
    },
    onError: (error) => setNotice(describeConfirmFailure(error)),
  })

  const isConfirmable =
    row.mappingState === MAPPING_STATE_REVIEW_REQUIRED && !row.commandPending

  return (
    <tr className="border-border border-t">
      <td className="text-primary py-[13px] pr-[14px] pl-[22px] text-[13px] font-bold">
        {row.sourceKey}
      </td>
      <td className="min-w-0 py-[13px] pr-[14px]">
        <div className="flex min-w-0 flex-col gap-[5px]">
          <span className="text-primary min-w-0 truncate text-[13px]">
            {row.sourceTitleEn ?? row.sourceTitleKo ?? '제목 없음'}
          </span>
          {/* 방영일과 실패 갈래를 한 줄로 붙인다 — 이 둘이 곧 「왜 안 붙었나」다.
           * 정본이 아니라는 표시는 이 열의 머리글이 진다(§3 「소스가 준 값에는 표시를 붙인다」). */}
          <span className="text-secondary min-w-0 truncate text-[11.5px]">
            {formatSourceFacts(row.sourceAirDate, describeMarker(row.marker))}
          </span>
        </div>
      </td>
      <td className="py-[13px] pr-[14px]">
        <MetadataChip
          tone={mappingStateTone(row.mappingState, row.commandPending)}
          className="w-[150px]"
        >
          {describeMappingRowState(row.mappingState, row.commandPending)}
        </MetadataChip>
      </td>
      <td className="py-[13px] pr-[14px]">
        {row.commandPending ? (
          <p className="text-secondary text-[12px]">
            {formatPendingConfirm(row.pendingOrdinal)}
          </p>
        ) : (
          isConfirmable && (
            /* 회차 선택은 네이티브 select다 — 시안이 요구하는 것은 파선 테두리의 단순 선택기이고,
             * 목록 후보가 회차 축 그대로라 검색·다중 선택 같은 살이 필요 없다. */
            <span className="relative inline-block">
              <select
                aria-label={`${row.sourceKey} 회차 선택`}
                className="border-border-emphasized bg-surface text-primary w-[176px] appearance-none rounded-[8px] border border-dashed py-[7px] pr-[26px] pl-[11px] text-[13px]"
                value={ordinal}
                onChange={(event) => setOrdinal(event.target.value)}
              >
                <option value="">회차 선택</option>
                {ordinalOptions.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
              <span
                aria-hidden
                className="text-secondary pointer-events-none absolute top-1/2 right-[11px] -translate-y-1/2 text-[10px]"
              >
                ▾
              </span>
            </span>
          )
        )}
      </td>
      <td className="py-[13px] pr-[22px] text-right">
        {isConfirmable && (
          <button
            type="button"
            className={`${SOLID_BUTTON} w-[84px]`}
            aria-label={`${row.sourceKey} 확정`}
            disabled={ordinal === '' || mutation.isPending}
            onClick={() => mutation.mutate(Number(ordinal))}
          >
            확정
          </button>
        )}
        {notice && (
          <p role="status" className="text-secondary mt-1 text-[12px]">
            {notice}
          </p>
        )}
      </td>
    </tr>
  )
}
