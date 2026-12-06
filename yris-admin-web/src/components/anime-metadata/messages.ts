import { ApiError } from '@/lib/fetch-client'
import { formatEpisodeDisplayLabel } from '@/lib/use-episode-display-label'
import type { ChipTone } from './MetadataChip'

/**
 * 작품 회차 메타 탭의 화면 문구. 스펙의 표 셋(상태 표기·실패 갈래 문구·화면 문구)이 원천이고,
 * 코드에서는 이 파일이 그 표다 — 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 */

/** 반영 상태 배지 — 서버가 판정해 내린 값을 그대로 옮긴다. 화면이 두 값을 비교해 만들지 않는다. */
const APPLY_STATE_LABELS: Record<string, string> = {
  applied: '반영됨',
  'missing-in-serving': '운영 DB에 없음',
  diverged: '값이 갈림',
  'episode-absent': '회차가 없어 반영 불가',
  'source-mapping-unresolved': '소스 매핑 미확정',
}

/** 수집 방식 배지. 「수기 교정」은 그 값이 재수집에 덮이지 않는다는 뜻이다. */
const PROVENANCE_LABELS: Record<string, string> = {
  collected: '자동 수집',
  manual: '수기 교정',
}

/** 소스 매핑 실패 갈래 — PRD FR-5의 실패 유형 3종. */
const MARKER_LABELS: Record<string, string> = {
  tmdb_mapping_unresolved: '회차 후보 없음',
  tmdb_mapping_air_date_ambiguous: '같은 방영일에 후보가 여럿',
  tmdb_mapping_ordinal_taken: '그 회차에 이미 다른 항목이 붙어 있음',
}

/** 매핑 갈래 — 처리해야 할 일이라는 뜻은 검수 필요에만 붙는다. */
export const MAPPING_STATE_REVIEW_REQUIRED = 'review_required'

/** 매핑 갈래 문구. §3 표기 표에 없는 축이라 표시 이름은 이 화면이 정한다. */
const MAPPING_STATE_LABELS: Record<string, string> = {
  auto_mapped: '자동으로 붙음',
  review_required: '검수 필요',
}

/** 반영이 끝난 상태 — 접힘의 기준이자 「처리 대상」의 여집합이다. */
export const APPLY_STATE_APPLIED = 'applied'

/** 반영 결과 — 서빙에 실제로 쓴 행. */
export const APPLY_OUTCOME_APPLIED = 'applied'

export const METADATA_MESSAGES = {
  loading: '불러오는 중',
  pendingBarEmpty: '손댈 것이 없습니다',
  animeTitleSectionDescription:
    '이 탭에서는 한국어 제목만 교정합니다 — 영어 제목은 작품 관리에서 고치고, 원어·로마자는 고치는 곳이 없습니다',
  episodeSectionDescription:
    '교정하면 운영 DB와 파이프라인 양쪽에 즉시 반영되고 재수집이 덮지 않습니다',
  sourceMappingSectionDescription:
    '회차 제목이 비는 근본 원인을 닫는 자리입니다 — 확정은 즉시 반영이 아니라 다음 증분 잡이 소화합니다',
  applyLocked:
    '작품 게시 후에 반영할 수 있습니다 — 운영 DB에 회차가 아직 없습니다',
  emptyEpisodes: '수집된 회차가 없습니다 — 가이드 생성 잡을 먼저 실행하세요',
  emptySourceMappings: '소스 항목이 없습니다',
  blankValue: '제목을 입력하세요 — 빈 값으로는 저장할 수 없습니다',
  contractRejected: '이 값을 계약이 받지 않았습니다 — 다시 시도해도 같습니다',
  halfWritten:
    '파이프라인에는 반영됐고 운영 DB 반영이 실패했습니다 — 같은 값으로 다시 저장하세요',
  applyNotPublished: '작품 게시가 먼저입니다 — 목록을 다시 읽습니다',
  confirmQueued: '확정을 적재했습니다 — 다음 증분 잡이 소화합니다',
  sourceSnapshotColumn: '소스가 준 제목 · 방영일 (정본 아님)',
  pendingBarAction: '처리 대상만 보기',
  animeTitleTiming: '운영 DB·파이프라인 양쪽 즉시 반영',
  episodeTiming: '운영 DB·파이프라인 양쪽 즉시 반영',
  sourceMappingTiming: '명령 적재 · 다음 증분 잡이 소화',
  seasonSectionDescription:
    '사용자 화면·챗봇이 회차를 적을 때 쓰는 번호입니다. 시즌 첫 회차를 몇 화로 적을지 정하면 나머지는 차례로 이어집니다. 주소와 진행도는 바뀌지 않습니다.',
  seasonTiming: '게시 없이 즉시 반영',
  seasonFootnote:
    '저장하면 게시 없이 바로 사용자 화면에 반영됩니다. 앞으로 메타 게시로 더해지는 회차도 이 번호에 이어 붙습니다.',
  emptySeasons:
    '작품 게시 후에 정할 수 있습니다 — 운영 DB에 시즌이 아직 없습니다',
  invalidStartNumber: '0~9999 사이 정수를 넣어 주세요',
  seasonNotFound: '이 시즌이 운영 DB에 없습니다 — 목록을 다시 읽습니다',
}

/** 잔량 바 한 줄. 셋 다 0이면 손댈 것이 없다고 말한다. */
export function formatPendingBar(pending: {
  titleKoMissing: number
  notApplied: number
  sourceMappingUnresolved: number
}) {
  const total =
    pending.titleKoMissing +
    pending.notApplied +
    pending.sourceMappingUnresolved
  if (total === 0) return METADATA_MESSAGES.pendingBarEmpty
  return `손댈 것 — KO 제목 미확보 ${pending.titleKoMissing}건 · 운영 DB 미반영 ${pending.notApplied}건 · 소스 매핑 확정 필요 ${pending.sourceMappingUnresolved}건`
}

/** 표에 없는 값은 받은 문자열 그대로 그린다 — 계약에 갈래가 늘어도 목록이 죽지 않는다. */
export function describeApplyState(applyState: string) {
  return APPLY_STATE_LABELS[applyState] ?? applyState
}

/**
 * 상태 칩의 색 — 가르는 축은 급함이 아니라 **이 표에서 닫히는가**다.
 *
 * 「운영 DB에 없음」·「값이 갈림」은 같은 표의 반영·교정으로 닫히므로 글자를 가라앉히고,
 * 「회차가 없어 반영 불가」·「소스 매핑 미확정」은 이 표 밖에서만 닫히므로 코랄로 세운다.
 * 모르는 상태는 중립으로 떨어져 목록이 죽지 않는다(Figma `04.1A` 실측).
 */
const APPLY_STATE_TONES: Record<string, ChipTone> = {
  applied: 'neutral',
  'missing-in-serving': 'quiet',
  diverged: 'quiet',
  'episode-absent': 'coral',
  'source-mapping-unresolved': 'coral',
}

export function applyStateTone(applyState: string): ChipTone {
  return APPLY_STATE_TONES[applyState] ?? 'neutral'
}

/** 수기 교정만 색을 갖는다 — 재수집이 덮지 않는다는 사실이 그 칸의 유일한 특별함이다. */
export function provenanceTone(provenance: string | null): ChipTone {
  return provenance === 'manual' ? 'green' : 'neutral'
}

/** 검수 필요·소화 대기는 손댈 행이라 세우고, 자동으로 붙은 항목은 가라앉힌다. */
export function mappingStateTone(
  mappingState: string,
  commandPending: boolean,
): ChipTone {
  return mappingState === MAPPING_STATE_REVIEW_REQUIRED || commandPending
    ? 'coral'
    : 'neutral'
}

export function describeMappingState(mappingState: string) {
  return MAPPING_STATE_LABELS[mappingState] ?? mappingState
}

/**
 * 행 상태 한 마디 — 명령을 적재한 행은 갈래(검수 필요)가 아니라 **소화 대기**로 읽힌다.
 *
 * 적재해 둔 행에 「검수 필요」가 남아 있으면 이미 손댄 행을 다시 확정하러 들어간다(SD-4).
 */
export function describeMappingRowState(
  mappingState: string,
  commandPending: boolean,
) {
  return commandPending ? '소화 대기' : describeMappingState(mappingState)
}

export function describeProvenance(provenance: string | null) {
  if (provenance === null) return null
  return PROVENANCE_LABELS[provenance] ?? provenance
}

export function describeMarker(marker: string | null) {
  if (marker === null) return null
  return MARKER_LABELS[marker] ?? marker
}

/** 소화 대기 행의 표시 — 몇 화로 확정해 뒀는지까지 말해야 재확정을 막는 근거가 된다. */
export function formatPendingConfirm(pendingOrdinal: number | null) {
  return pendingOrdinal === null
    ? '확정함 · 다음 증분 잡이 소화'
    : `${pendingOrdinal}화로 확정함 · 다음 증분 잡이 소화`
}

/**
 * 제목 교정 실패 안내.
 *
 * 슬러그마다 다음 행동이 갈린다 — 계약 거부는 재시도가 영영 실패하므로 재시도를 권하지 않고,
 * 503은 앞 단계가 이미 반영된 상태라 같은 값으로 다시 저장하는 것이 복구 경로다.
 */
export function describeCorrectionFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.type === 'contract-rejected') {
      return METADATA_MESSAGES.contractRejected
    }
    if (error.type === 'upstream-unavailable') {
      return METADATA_MESSAGES.halfWritten
    }
    if (error.type === 'invalid-request') {
      return METADATA_MESSAGES.blankValue
    }
  }
  return '저장에 실패했습니다'
}

/** 반영 실행 실패 안내 — 게시 전 거절만 다른 조치를 안내한다. */
export function describeApplyFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'metadata-not-published') {
    return METADATA_MESSAGES.applyNotPublished
  }
  return '반영에 실패했습니다'
}

/** 확정 실패 안내 — 계약 거부는 고른 회차가 축 밖이라는 뜻이다. */
export function describeConfirmFailure(error: unknown) {
  if (error instanceof ApiError && error.type === 'contract-rejected') {
    return METADATA_MESSAGES.contractRejected
  }
  return '확정 적재에 실패했습니다'
}

/** 반영 결과 요약 — 행별 결과가 최종 사실이라 확인 단계의 요약이 아니라 이 값을 그린다. */
export function formatApplyOutcome(results: { outcome: string }[]) {
  const applied = results.filter(
    (row) => row.outcome === APPLY_OUTCOME_APPLIED,
  ).length
  const skipped = results.length - applied
  return skipped === 0
    ? `${applied}건을 반영했습니다`
    : `${applied}건을 반영하고 ${skipped}건은 반영하지 못했습니다`
}

/** 회차 목록 건수 줄. 모수는 전량이고 앞 둘이 그 안의 갈래다. */
export function formatEpisodeCounts(list: {
  totalCount: number
  pendingCount: number
}) {
  const applied = list.totalCount - list.pendingCount
  return `처리 대상 ${list.pendingCount}건 · 반영 완료 ${applied}건 / 전체 ${list.totalCount}건`
}

/** 소스 매핑 건수 줄 — 확정 필요에서 소화 대기를 뺀다. 대기 행은 이미 손을 댄 행이다. */
export function formatSourceMappingCounts(counts: {
  totalCount: number
  reviewRequired: number
  pendingConfirm: number
}) {
  return `확정 필요 ${counts.reviewRequired}건 · 소화 대기 ${counts.pendingConfirm}건 / 전체 ${counts.totalCount}건`
}

/** 소스가 준 값 한 줄 — 방영일과 실패 갈래를 한 줄에 붙인다(Figma `Cell`). */
export function formatSourceFacts(
  airDate: string | null,
  marker: string | null,
) {
  const parts = [airDate === null ? '방영일 없음' : `방영 ${airDate}`]
  if (marker !== null) parts.push(marker)
  return parts.join(' · ')
}

/** 반영 실행 버튼 — 건수가 곧 눌러서 바뀌는 행 수다. */
export function formatApplyButton(targetCount: number) {
  return `수집분 운영 DB 반영 · ${targetCount}건`
}

/** 접힘 여닫이 이름. 건수를 달아야 접힌 채로도 남은 일이 보인다. */
export function formatCollapseLabel(
  name: string,
  count: number,
  isOpen: boolean,
) {
  return isOpen ? `${name} 접기` : `${name} ${count}건 보기`
}

/**
 * 비한국어 3축 여닫이 이름 — 여기만 건수가 아니라 **왜 접혀 있는지**를 단다.
 *
 * 셋은 손댈 수 없는 값이라 「3건」이 남은 일로 읽힌다(다른 두 접힘의 건수는 남은 일이 맞다).
 * 시안 문구가 그 자리에서 「읽기 전용」을 말한다(Figma `Row/펼치기 · 비한국어 3종`).
 */
export function formatReadOnlyAxesLabel(isOpen: boolean) {
  return isOpen
    ? '원어 · 로마자 · 영어 접기'
    : '원어 · 로마자 · 영어 보기 — 읽기 전용'
}

/** 작품 제목 영역 머리의 요약 — 4축 중 손댈 수 있는 것이 하나뿐이라는 사실이 곧 요약이다. */
export function formatAnimeTitleCounts(editableCount: number) {
  return `타이틀 4종 · 교정 가능 ${editableCount}`
}

/** 시작 번호 저장 실패 안내 — 값 거부는 화면 검증과 같은 문구라 어드민이 고칠 것이 하나로 읽힌다. */
export function describeStartNumberFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 400) return METADATA_MESSAGES.invalidStartNumber
    if (error.type === 'season-not-found') {
      return METADATA_MESSAGES.seasonNotFound
    }
  }
  return '저장에 실패했습니다'
}

/** 시즌의 통산 구간 — `1 ~ 23화 (23개)`, 한 개면 `24화 (1개)`. */
export function formatAbsoluteRange(absoluteNumbers: number[]) {
  const first = absoluteNumbers[0]
  const last = absoluteNumbers[absoluteNumbers.length - 1]
  if (first === undefined || last === undefined) return '—'
  return absoluteNumbers.length === 1
    ? `${first}화 (1개)`
    : `${first} ~ ${last}화 (${absoluteNumbers.length}개)`
}

/** 시즌의 보이는 번호 구간 — `S1 · 1화 ~ S1 · 23화`, 한 개면 `S2 · 0화`. */
export function formatDisplayRange(
  seasonNumber: number,
  displayNumbers: number[],
) {
  const first = displayNumbers[0]
  const last = displayNumbers[displayNumbers.length - 1]
  if (first === undefined || last === undefined) return '—'
  const firstLabel = formatEpisodeDisplayLabel(seasonNumber, first)
  return displayNumbers.length === 1
    ? firstLabel
    : `${firstLabel} ~ ${formatEpisodeDisplayLabel(seasonNumber, last)}`
}
