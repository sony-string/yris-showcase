import { useState } from 'react'
import { TextInput } from '@astryxdesign/core'
import { correctEpisodeTitle } from '@/api/anime-metadata'
import type { EpisodeTitleField } from '@/api/anime-metadata'
import type {
  EpisodeMetadataRow,
  MetadataTitle,
} from '@/schemas/anime-metadata'
import { MetadataChip } from './MetadataChip'
import { OUTLINE_BUTTON, SOLID_BUTTON } from './controls'
import {
  METADATA_MESSAGES,
  applyStateTone,
  describeApplyState,
  describeCorrectionFailure,
  describeProvenance,
  provenanceTone,
} from './messages'

const STATE_SOURCE_MAPPING_UNRESOLVED = 'source-mapping-unresolved'

interface EpisodeTitleRowProps {
  animeId: string
  row: EpisodeMetadataRow
  /** 사용자에게 보이는 번호(`S2 · 0화`). 못 만들면 `null`이고 통산 회차만 적는다(PRD-FDH-371 NFR-2). */
  displayLabel: string | null
  /** 저장이 하나라도 성공하면 부른다 — 조회 3종을 무효화하는 자리는 목록이 소유한다. */
  onSaved: () => void
  /** 「소스 매핑 미확정」 배지에서 원인을 닫는 자리로 보내는 수단. */
  onGoToSourceMapping: () => void
}

/** 편집 중인 두 칸의 입력값. 편집을 시작할 때 수집값으로 채운다. */
type Draft = Record<EpisodeTitleField, string>

/**
 * 회차 한 줄 — 두 축 표시와 **칸 단위** 인라인 교정.
 *
 * 저장은 바뀐 칸마다 요청을 따로 보낸다(US-2.2). 한 요청에 묶으면 한 칸이 실패했을 때 다른 칸의
 * 결과가 그 실패에 가려지고, 화면은 무엇이 저장됐는지 말할 수 없다.
 */
export function EpisodeTitleRow({
  animeId,
  row,
  displayLabel,
  onSaved,
  onGoToSourceMapping,
}: EpisodeTitleRowProps) {
  const [draft, setDraft] = useState<Draft | null>(null)
  const [isSaving, setSaving] = useState(false)
  const [notices, setNotices] = useState<
    Partial<Record<EpisodeTitleField, string>>
  >({})

  function startEditing() {
    setNotices({})
    setDraft({
      en: row.collected.en.value ?? '',
      ko: row.collected.ko.value ?? '',
    })
  }

  async function handleSave() {
    if (draft === null) return
    const changed = (['en', 'ko'] as const).filter(
      (field) => draft[field] !== (row.collected[field].value ?? ''),
    )
    // 빈 값은 요청을 보내지 않는다 — 그 칸에만 사유를 붙이고 다른 칸은 그대로 보낸다.
    const blank = changed.filter((field) => draft[field].trim().length === 0)
    const sendable = changed.filter((field) => draft[field].trim().length > 0)

    const nextNotices: Partial<Record<EpisodeTitleField, string>> = {}
    for (const field of blank) {
      nextNotices[field] = METADATA_MESSAGES.blankValue
    }

    setSaving(true)
    const settled = await Promise.allSettled(
      sendable.map((field) =>
        correctEpisodeTitle(animeId, row.episodeOrdinal, field, draft[field]),
      ),
    )
    setSaving(false)

    settled.forEach((result, index) => {
      if (result.status === 'rejected') {
        nextNotices[sendable[index]] = describeCorrectionFailure(result.reason)
      }
    })
    setNotices(nextNotices)

    // 요청을 하나라도 보냈으면 다시 읽는다 — 503은 파이프라인에만 반영된 절반 성공이라
    // 실패로만 처리하면 그 행이 갈렸다는 사실이 화면에 뜨지 않는다(NFR-2).
    if (sendable.length > 0) {
      onSaved()
    }
    if (Object.keys(nextNotices).length === 0) {
      setDraft(null)
    }
  }

  return (
    <tr className="border-border border-t">
      <td className="text-primary py-[13px] pr-[14px] pl-[22px] text-[13px] font-bold">
        {`${row.episodeOrdinal}화`}
        {/* 통산 회차가 주인이고 보이는 번호는 대조용으로 작게 붙인다(PRD-FDH-371 SD-5). */}
        {displayLabel && (
          <span className="text-secondary block text-[11.5px] font-normal">
            {displayLabel}
          </span>
        )}
      </td>
      {(['en', 'ko'] as const).map((field) => (
        <td key={field} className="min-w-0 py-[13px] pr-[14px]">
          {draft === null ? (
            <TitleCell
              collected={row.collected[field]}
              serving={row.serving[field]}
            />
          ) : (
            <TextInput
              label={`${row.episodeOrdinal}화 ${field === 'en' ? 'EN' : 'KO'} 제목`}
              isLabelHidden
              size="sm"
              width="100%"
              value={draft[field]}
              isDisabled={isSaving}
              onChange={(value: string) =>
                setDraft((previous) =>
                  previous === null
                    ? previous
                    : { ...previous, [field]: value },
                )
              }
            />
          )}
          {notices[field] && (
            <p role="status" className="text-brand-coral mt-1 text-[12px]">
              {notices[field]}
            </p>
          )}
        </td>
      ))}
      <td className="py-[13px] pr-[14px]">
        {row.applyState === STATE_SOURCE_MAPPING_UNRESOLVED ? (
          /* 원인을 닫는 자리로 보내는 수단을 배지에 붙인다 — 화살표가 그 이동을 말한다. */
          <button
            type="button"
            aria-label={`${row.episodeOrdinal}화 소스 매핑에서 확정`}
            onClick={onGoToSourceMapping}
            className="block w-[150px]"
          >
            <MetadataChip tone="coral" className="w-full gap-1">
              <span>{describeApplyState(row.applyState)}</span>
              <span aria-hidden>↓</span>
            </MetadataChip>
          </button>
        ) : (
          <MetadataChip
            tone={applyStateTone(row.applyState)}
            className="w-[150px]"
          >
            {describeApplyState(row.applyState)}
          </MetadataChip>
        )}
      </td>
      <td className="py-[13px] pr-[22px] text-right">
        {draft === null ? (
          <button
            type="button"
            className={`${OUTLINE_BUTTON} w-[88px]`}
            aria-label={`${row.episodeOrdinal}화 교정`}
            onClick={startEditing}
          >
            교정
          </button>
        ) : (
          <div className="flex justify-end gap-2">
            <button
              type="button"
              className={`${SOLID_BUTTON} w-[60px]`}
              aria-label={`${row.episodeOrdinal}화 저장`}
              disabled={isSaving}
              onClick={() => void handleSave()}
            >
              저장
            </button>
            <button
              type="button"
              className={`${OUTLINE_BUTTON} w-[60px]`}
              aria-label={`${row.episodeOrdinal}화 취소`}
              onClick={() => {
                setDraft(null)
                setNotices({})
              }}
            >
              취소
            </button>
          </div>
        )}
      </td>
    </tr>
  )
}

/**
 * 한 언어 칸 — 두 값이 다르면 **나란히** 그린다.
 *
 * 갈린 상태를 한 값으로 접으면 어드민이 그 사실을 모른 채 지나간다(NFR-2). 어느 쪽이 화면에
 * 나가는 값인지도 함께 적어야 「고쳤는데 사용자에겐 옛 제목」이 읽힌다.
 */
function TitleCell({
  collected,
  serving,
}: {
  collected: MetadataTitle
  serving: string | null
}) {
  const provenance = describeProvenance(collected.provenance)
  const isDiverged =
    collected.value !== null && serving !== null && collected.value !== serving
  const value = collected.value ?? serving

  return (
    <div className="flex min-w-0 flex-col items-start gap-[5px]">
      {isDiverged ? (
        <>
          <span className="text-primary min-w-0 truncate text-[13px]">{`수집값 ${collected.value}`}</span>
          <span className="text-secondary min-w-0 truncate text-[13px]">{`운영 DB ${serving}`}</span>
        </>
      ) : (
        <span
          title={value ?? undefined}
          className={`min-w-0 truncate text-[13px] ${value === null ? 'text-secondary' : 'text-primary'}`}
        >
          {value ?? '미확보'}
        </span>
      )}
      {provenance && (
        <MetadataChip tone={provenanceTone(collected.provenance)}>
          {provenance}
        </MetadataChip>
      )}
    </div>
  )
}
