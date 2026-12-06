import { useState } from 'react'
import type { CommandEnqueueRequest, CorrectionMode } from '@/api/review'
import { containsHangul } from '@/lib/source-value'
import type { CorrectionTarget } from './CorrectionComposer'
import { CORRECTION_MODES, correctionModeBlocker } from './correction-modes'
import { REVIEW_MESSAGES } from './messages'
import { userWebHiddenReason } from './user-web-check'

/**
 * 문자열이 아닌 현재 값(목록·객체·숫자·null)은 JSON 원문으로 고친다.
 *
 * 계약이 고칠 수 있는 필드로 내주는 것 중에는 전투의 진영 목록·인물의 관계선처럼 값 자체가
 * 목록인 필드가 있다. 그것을 한 줄 문자열로 받아 보내면 서버는 값을 대조하지 않으므로 적재는
 * 되고 게시본의 목록이 문자열로 덮인다 — 형태를 지키는 편집 칸이 그 길을 막는다. null도 같다 —
 * 끝나지 않은 전투의 `endEp`처럼 「정수 또는 null」인 칸을 문자열 칸으로 열면 손대지 않아도 빈
 * 문자열이, 숫자를 적어도 문자열이 나간다.
 */
function isJsonField(value: unknown) {
  return value !== undefined && typeof value !== 'string'
}

export function draftOf(value: unknown) {
  if (value === undefined) return ''
  return typeof value === 'string' ? value : JSON.stringify(value, null, 2)
}

/** 본문에 실제로 있는 필드 — 없는 필드는 값도 형태도 몰라 선택지에서 뺀다. */
function presentFields(values: Record<string, unknown>) {
  return Object.keys(values).filter((name) => values[name] !== undefined)
}

interface CorrectionDraftInputs {
  viewKey: string
  lang: string
  /** 블록 종류 — 이 뷰만 고치기를 사용자 웹의 그 블록 스키마로 미리 파싱한다. */
  blockType: string
  /** 대표 판 봉투 — 이 뷰만 고치기를 얹어 볼 본문이다. */
  payload: unknown
  target: CorrectionTarget
}

/**
 * 값 교정 폼의 편집 상태 — 방식·회차 사실·필드·새 값과 명령 본문 조립.
 *
 * 방식마다 현재 값이 다르다. 이 뷰만 고치기는 지목한 카드 값, 원천 사실 고치기는 고른 회차
 * 사실의 영어 값이다(두 언어 뷰 모두). 방식·회차·필드를 바꾸면 새 값도 그 현재 값에서 다시
 * 시작한다. 이 뷰만 고치기는 값이 그대로 게시되므로, 사용자 웹이 그 블록을 숨기게 되는 값이면
 * 적재 전에 막는다.
 */
export function useCorrectionDraft({
  viewKey,
  lang,
  blockType,
  payload,
  target,
}: CorrectionDraftInputs) {
  const isTranslated = lang !== 'en'
  const sources = target.card.sources
  const [sourceIndex, setSourceIndex] = useState(
    sources ? sources.length - 1 : 0,
  )
  const originValues = sources?.[sourceIndex]?.fields ?? {}
  const viewFields = presentFields(target.values)
  const sourceFields = presentFields(originValues)
  const blockers = Object.fromEntries(
    CORRECTION_MODES.map((entry) => [
      entry.value,
      correctionModeBlocker(entry.value, {
        card: target.card,
        hasViewFields: viewFields.length > 0,
        hasSourceFields: sourceFields.length > 0,
      }),
    ]),
  ) as Record<CorrectionMode, string | null>
  const valuesOf = (next: CorrectionMode) =>
    next === 'source' ? originValues : target.values
  const fieldsOf = (next: CorrectionMode) =>
    next === 'source' ? sourceFields : viewFields
  const initialMode =
    CORRECTION_MODES.find((entry) => blockers[entry.value] === null)?.value ??
    'view'

  const [mode, setMode] = useState<CorrectionMode>(initialMode)
  const [field, setField] = useState(fieldsOf(initialMode)[0] ?? '')
  const [draft, setDraft] = useState(
    draftOf(valuesOf(initialMode)[fieldsOf(initialMode)[0] ?? '']),
  )
  const [valueError, setValueError] = useState<string | null>(null)

  const currentValues = valuesOf(mode)
  const isJson = isJsonField(currentValues[field])
  // 같은 문장을 여러 회차 사실이 함께 내면 한쪽만 고쳐서는 카드가 바뀌지 않는다 — 그 회차들을 알린다.
  const sharedEpisodes =
    mode === 'source' && sources
      ? sources
          .filter(
            (source) =>
              field in source.fields &&
              JSON.stringify(source.fields[field]) ===
                JSON.stringify(originValues[field]),
          )
          .map((source) => source.episodeOrdinal)
      : []

  function changeMode(next: CorrectionMode) {
    const nextField = fieldsOf(next).includes(field)
      ? field
      : (fieldsOf(next)[0] ?? '')
    setMode(next)
    setField(nextField)
    setDraft(draftOf(valuesOf(next)[nextField]))
    setValueError(null)
  }

  function changeSource(next: number) {
    const nextValues = sources?.[next]?.fields ?? {}
    // 다른 회차 문단은 처음부터 다시 고른다 — 그 문단의 첫 필드에서 시작한다.
    const nextField = presentFields(nextValues)[0] ?? ''
    setSourceIndex(next)
    setField(nextField)
    setDraft(draftOf(nextValues[nextField]))
    setValueError(null)
  }

  function changeField(next: string) {
    setField(next)
    setDraft(draftOf(currentValues[next]))
    setValueError(null)
  }

  function changeDraft(next: string) {
    setDraft(next)
    setValueError(null)
  }

  /** 명령 본문 — 값이 형태를 못 맞추면 그 자리에 알리고 `null`이다. */
  function buildRequest(reason: string): CommandEnqueueRequest | null {
    const base = {
      commandType: 'delta_correct',
      targetKey: { viewKey },
      reason,
    }
    if (mode === 'remove') {
      return { ...base, correction: { mode, viewPath: target.viewPath } }
    }
    // 원천 사실은 영어로 저장된다 — 한국어가 섞이면 서버도 거절한다.
    if (mode === 'source' && containsHangul(draft)) {
      setValueError(REVIEW_MESSAGES.correctionSourceEnglishOnly)
      return null
    }
    let nextValue: unknown = draft
    if (isJson) {
      try {
        nextValue = JSON.parse(draft)
      } catch {
        setValueError(REVIEW_MESSAGES.correctionJsonInvalid)
        return null
      }
    }
    const correction = {
      viewPath: target.viewPath,
      correctedFields: { [field]: nextValue },
    }
    if (mode === 'view') {
      // 이 뷰만 고치기는 사람이 쓴 값이 그대로 게시된다 — 사용자 웹이 블록을 숨길 값은 여기서 막는다.
      const hiddenReason = userWebHiddenReason(
        blockType,
        payload,
        correction.viewPath,
        correction.correctedFields,
      )
      if (hiddenReason !== null) {
        setValueError(hiddenReason)
        return null
      }
      // 방식을 생략해 보낸다 — 방식이 생기기 전과 같은 본문이다.
      return { ...base, correction }
    }
    // 회차·사실 경로는 싣지 않는다 — 서버가 고른 순번으로 카드 대응에서 다시 읽는다.
    return {
      ...base,
      correction: sources
        ? { mode, ...correction, sourceIndex }
        : { mode, ...correction },
    }
  }

  return {
    mode,
    blockers,
    isBlocked: blockers[mode] !== null,
    sharedEpisodes: sharedEpisodes.length > 1 ? sharedEpisodes : [],
    isTranslated,
    sources,
    sourceIndex,
    chosenEpisode:
      mode === 'source'
        ? (sources?.[sourceIndex]?.episodeOrdinal ?? null)
        : null,
    originValues,
    currentValues,
    field,
    fields: fieldsOf(mode),
    draft,
    isJson,
    valueError,
    changeMode,
    changeSource,
    changeField,
    changeDraft,
    buildRequest,
  }
}
