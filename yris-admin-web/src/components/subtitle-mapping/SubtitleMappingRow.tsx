import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  mapSubtitleFile,
  subtitleMappingsQueryOptions,
} from '@/api/subtitle-mapping'
// 회차 메타 탭의 워크스페이스 표 조형을 그대로 쓴다 — 같은 시안 계열(Figma 04.x)이라 복제하지 않는다.
import { MetadataChip } from '@/components/anime-metadata/MetadataChip'
import type { ChipTone } from '@/components/anime-metadata/MetadataChip'
import { SOLID_BUTTON } from '@/components/anime-metadata/controls'
import type { SubtitleMappingRow as SubtitleMappingRowData } from '@/schemas/subtitle-mapping'
import { extractLanguageHints, fileNameFromUrl } from './language-hint'
import {
  STATUS_LABELS,
  SUBTITLE_MESSAGES,
  describeMapFailure,
  formatAbsence,
  formatExtraFiles,
} from './messages'

/** 상태 배지의 색 — 부재 의심만 손댈 일이 남았다는 색이고, 수기는 재수집이 덮지 않는다는 색이다. */
const STATUS_TONES: Record<SubtitleMappingRowData['status'], ChipTone> = {
  auto: 'neutral',
  manual: 'green',
  none: 'quiet',
  absence_suspected: 'coral',
}

interface SubtitleMappingRowProps {
  animeId: string
  row: SubtitleMappingRowData
}

/**
 * 회차 한 줄 — 서버가 판정한 상태를 보여 주고, 행 인라인으로 주소를 매단다(ARCH §6 D-5).
 *
 * 행 로컬 상태는 입력 값·행 알림 둘뿐이다(SPEC §3). 성공 처리도 로컬에 남기지 않는다 — 즉시
 * 쓰기라 무효화 재조회가 수기 전환·부재 걷힘을 그대로 그린다(낙관적 업데이트 없음, ARCH §3).
 */
export function SubtitleMappingRow({ animeId, row }: SubtitleMappingRowProps) {
  const queryClient = useQueryClient()
  const [url, setUrl] = useState('')
  const [notice, setNotice] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: (fileUrl: string) =>
      mapSubtitleFile(animeId, row.episodeOrdinal, fileUrl),
    onSuccess: () => {
      setUrl('')
      setNotice(null)
      void queryClient.invalidateQueries({
        queryKey: subtitleMappingsQueryOptions(animeId).queryKey,
      })
    },
    onError: (error) => setNotice(describeMapFailure(error)),
  })

  const trimmed = url.trim()
  const isMapped = row.status === 'auto' || row.status === 'manual'
  const actionLabel = isMapped ? SUBTITLE_MESSAGES.remap : SUBTITLE_MESSAGES.map

  /**
   * 클라이언트 측 검증은 이 둘이 전부다(SPEC §2) — 빈 값은 버튼 비활성, https 아님은 제출 없이
   * 행 안내. 그 외 형식 검증은 두지 않는다 — 계약 거부(409)의 `detail` 표시로 일원화한다.
   */
  function submit() {
    if (!trimmed.startsWith('https://')) {
      setNotice(SUBTITLE_MESSAGES.httpsRequired)
      return
    }
    setNotice(null)
    mutation.mutate(trimmed)
  }

  return (
    <tr className="border-border border-t align-top">
      <td className="text-primary py-[13px] pr-[14px] pl-[22px] text-[13px] font-bold">
        {row.episodeOrdinal}화
      </td>
      <td className="py-[13px] pr-[14px]">
        <MetadataChip tone={STATUS_TONES[row.status]} className="w-[84px]">
          {STATUS_LABELS[row.status]}
        </MetadataChip>
      </td>
      <td className="min-w-0 py-[13px] pr-[14px]">
        <MappedSubtitle row={row} />
      </td>
      <td className="py-[13px] pr-[22px]">
        <div className="flex items-center gap-[8px]">
          <input
            type="text"
            aria-label={`${row.episodeOrdinal}화 주소`}
            placeholder={SUBTITLE_MESSAGES.urlPlaceholder}
            className="border-border-emphasized bg-surface text-primary w-full min-w-0 rounded-[8px] border border-dashed px-[11px] py-[7px] text-[13px]"
            value={url}
            onChange={(event) => setUrl(event.target.value)}
          />
          <button
            type="button"
            className={`${SOLID_BUTTON} w-[84px] shrink-0`}
            aria-label={`${row.episodeOrdinal}화 ${actionLabel}`}
            disabled={trimmed === '' || mutation.isPending}
            onClick={submit}
          >
            {actionLabel}
          </button>
        </div>
        {notice && (
          <p role="status" className="text-brand-coral mt-1 text-[12px]">
            {notice}
          </p>
        )}
      </td>
    </tr>
  )
}

/** 붙은 자막 칸 — 값 부재는 오류가 아니라 정상 표기다(FR-6). */
function MappedSubtitle({ row }: { row: SubtitleMappingRowData }) {
  if (row.status === 'absence_suspected' && row.absence) {
    return (
      <div className="flex min-w-0 flex-col gap-[5px]">
        <span className="text-secondary text-[13px]">
          {formatAbsence(row.absence.candidateCount, row.absence.marker)}
        </span>
        {row.absence.sourceEntryUrl === '' ? (
          <span className="text-secondary text-[11.5px]">
            {SUBTITLE_MESSAGES.linkAbsent}
          </span>
        ) : (
          <a
            href={row.absence.sourceEntryUrl}
            target="_blank"
            rel="noreferrer"
            className="text-brand-coral min-w-0 truncate text-[11.5px] underline"
          >
            {row.absence.sourceEntry === ''
              ? row.absence.sourceEntryUrl
              : row.absence.sourceEntry}
          </a>
        )}
      </div>
    )
  }

  if (row.status === 'none') {
    return <span className="text-secondary text-[13px]">—</span>
  }

  // 수기 행의 파일명 자리는 주소의 마지막 세그먼트다 — 합성 키(`manual:{n}`)는 정보가 없어
  // 엔트리를 표시하지 않는다(SPEC §2).
  const isManual = row.status === 'manual'
  const fileName = isManual ? fileNameFromUrl(row.fileUrl) : row.file
  const hints = extractLanguageHints(row.file, row.fileUrl)

  return (
    <div className="flex min-w-0 flex-col gap-[5px]">
      <span className="flex min-w-0 items-center gap-[8px]">
        {row.fileUrl === null ? (
          <span className="text-primary min-w-0 truncate text-[13px]">
            {fileName}
          </span>
        ) : (
          /* 매단 주소를 새 탭 링크로 — 파일을 육안 확인하는 검증 보조다(US-1.7). */
          <a
            href={row.fileUrl}
            target="_blank"
            rel="noreferrer"
            className="text-primary min-w-0 truncate text-[13px] underline"
          >
            {fileName}
          </a>
        )}
        {row.fileCount >= 2 && (
          <span className="text-secondary shrink-0 text-[11.5px]">
            {formatExtraFiles(row.fileCount)}
          </span>
        )}
      </span>
      <span className="flex min-w-0 items-center gap-[6px]">
        {hints.length === 0 ? (
          <span className="text-secondary text-[11.5px]">
            {SUBTITLE_MESSAGES.hintAbsent}
          </span>
        ) : (
          hints.map((hint) => (
            <MetadataChip key={hint} tone="neutral">
              {hint}
            </MetadataChip>
          ))
        )}
        {!isManual && row.entry !== null && (
          <span className="text-secondary min-w-0 truncate text-[11.5px]">
            {row.entryUrl === null ? (
              row.entry
            ) : (
              <a
                href={row.entryUrl}
                target="_blank"
                rel="noreferrer"
                className="underline"
              >
                {row.entry}
              </a>
            )}
          </span>
        )}
      </span>
    </div>
  )
}
