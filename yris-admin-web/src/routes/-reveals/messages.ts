import type { RevealResult } from '@/schemas/name-reveals'

/** 공개 회차 탭의 문구 — 화면에 보이는 글자는 전부 여기서 읽는다. */
export const REVEAL_MESSAGES = {
  description: '이 회차 전까지 가이드·챗봇에서 이름을 가립니다.',
  kindGroup: '종류',
  kindPerson: '인물',
  kindAbilityBattle: '능력·전투',
  searchLabel: '이름 검색',
  tableLabel: '공개 회차 목록',
  columnName: '이름',
  columnMasked: '가림',
  columnFirst: '첫 등장',
  columnReveal: '공개 회차',
  none: '—',
  untilEnd: '끝까지 가림(미정)',
  notUniform: '표기마다 다름',
  abilityChip: '능력',
  battleChip: '전투',
  edit: '수정',
  close: '닫기',
  revertAuto: '↺ 자동값으로',
  pinnedFooter:
    '직접 고친 값은 다음 잡이 덮지 않습니다 · 「↺ 자동값으로」로 되돌립니다',
  loading: '불러오는 중…',
  emptyAll: '가리는 이름이 없습니다',
  emptyFiltered: '조건에 맞는 이름이 없습니다',
  modeGroup: '수정 방식',
  modeBulk: '일괄',
  modePerLine: '표기별',
  modePerLineHint: '표기마다 회차를 정합니다',
  bulkLabel: '공개 회차',
  bulkWarning: '값을 바꾸면 모든 줄이 이 값으로 바뀝니다',
  lineTable: '공개 회차 줄',
  columnCurrent: '현재',
  columnChange: '변경',
  episodeSuffix: '화부터',
  revertLine: '↺ 되돌리기',
  justChanged: '방금 바뀜',
  reasonLabel: '사유',
  reasonPlaceholder: '필수',
  reasonRequired: '사유를 적어야 저장할 수 있습니다',
  reasonTooLong: '사유는 1,000자까지입니다',
  noChange: '변경 없음',
  previewLoading: '미리보기 계산 중…',
  previewFailed: '미리보기를 불러오지 못했습니다',
  cancel: '취소',
  save: '저장',
  saving: '저장 중…',
  saved: '저장했습니다 · 챗봇은 바로 적용, 가이드는 반영 실행 때 다시 만듭니다',
  applyLink: '반영 실행 ↗',
  conflict:
    '다른 어드민이 방금 바꿨습니다 — 지금 값을 확인하고 다시 저장하세요',
  groupGone: '이름 묶음이 바뀌었습니다 — 목록을 다시 불러왔습니다',
  notEditable: '고칠 수 없는 이름입니다',
  saveFailed: '저장하지 못했습니다',
  retry: '다시 시도',
  discardConfirm: '입력한 내용이 사라집니다',
  discardAccept: '버리고 이동',
  discardKeep: '계속 고치기',
  revertTitle: '자동값으로 되돌릴까요?',
  revertBody:
    '직접 고친 표시만 풀립니다. 값은 다음 반영 실행이 다시 계산하고, 값이 바뀌면 그 구간 뷰는 다시 승인해야 합니다.',
  revertConfirm: '자동값으로 되돌리기',
  alreadyAuto: '이미 자동값입니다',
  revertConflict: '다른 어드민이 방금 바꿨습니다',
  revertFailed: '되돌리지 못했습니다',
  detailArea: '수정 칸',
} as const

/** 역할 이름표 — 레지스트리 줄은 묶음 종류에 따라 갈린다. 모르는 역할은 받은 글자 그대로다. */
export function roleLabel(role: string, kind: string): string {
  if (role === 'registry') {
    if (kind === 'ability') return '능력 정보'
    if (kind === 'battle') return '전투 정보'
    return '인물 정보'
  }
  if (role === 'roster') return '인물 목록'
  if (role === 'alias') return '별칭'
  if (role === 'subtitle') return '자막'
  if (role === 'manual') return '수동'
  return role
}

export function formatEpisode(revealStart: number | null): string {
  return revealStart === null ? REVEAL_MESSAGES.untilEnd : `${revealStart}화`
}

export function formatMasked(count: number, pending: boolean): string {
  if (count === 0) return REVEAL_MESSAGES.none
  return pending ? `${count}곳 · 반영 대기` : `${count}곳`
}

export function formatHumanEdit(actor: string | null, time: string): string {
  return ['직접 고침', actor, time].filter(Boolean).join(' · ')
}

/**
 * 「1화가 풀림」·「끝까지 가림(미정)이 풀림」 — 조사는 화면이 아는 값 뒤에만 붙인다. 새 표기는 라틴·받침
 * 끝이 섞여 조사를 정할 수 없어 「추가로」로 잇는다.
 */
export function formatRecheck(
  surfaces: string[],
  released: number | null,
): string {
  const value = formatEpisode(released)
  const particle = released === null ? '이' : '가'
  return `새 표기 ${surfaces.join(' · ')} 추가로 직접 고친 ${value}${particle} 풀림 — 다시 확인`
}

export function formatCountLine(from: number, to: number, total: number) {
  return `${from}–${to} / ${total} · 가림 많은 순 → 첫 등장보다 늦음 → 나머지 · 같은 순위는 가나다순`
}

export function formatLineHeader(lineCount: number, surfaceCount: number) {
  return `줄 ${lineCount}개 · 표기 ${surfaceCount}개`
}

export function savedRevisitTail(adminEdited: number) {
  return adminEdited > 0
    ? ` · 다시 볼 뷰 ${adminEdited}개 — 블록 뷰에 표시됩니다`
    : ''
}

export type PreviewTone = 'unmask' | 'mask' | 'mixed'

/**
 * 미리보기 한 줄 — 방향 · 구간 뷰 수 · 승인 영향(+ 다시 볼 뷰). 구간은 바뀐 줄들의 시작 최소~끝 최대다.
 * 바뀐 줄이 없으면 null이다.
 */
export function describePreview(
  result: RevealResult,
): { tone: PreviewTone; text: string } | null {
  const moving = result.rows.filter((row) => row.direction !== 'none')
  if (moving.length === 0) return null
  const hasUnmask = moving.some((row) => row.direction === 'unmask')
  const hasMask = moving.some((row) => row.direction === 'mask')
  const tone: PreviewTone =
    hasUnmask && hasMask ? 'mixed' : hasMask ? 'mask' : 'unmask'
  const direction =
    tone === 'mixed' ? '앞당김·늦춤' : tone === 'mask' ? '늦춤' : '앞당김'
  const starts = moving.flatMap((row) =>
    row.rangeFrom === null ? [] : [row.rangeFrom],
  )
  const ends = moving.flatMap((row) =>
    row.rangeTo === null ? [] : [row.rangeTo],
  )
  const range =
    starts.length > 0 && ends.length > 0
      ? `${Math.min(...starts)}~${Math.max(...ends)}화 `
      : ''
  const { views } = result
  const approval =
    views.mask === 0
      ? '승인 유지'
      : views.unmask === 0
        ? '재승인 필요'
        : '일부 재승인'
  const revisit =
    views.adminEdited > 0 ? ` · 다시 볼 뷰 ${views.adminEdited}개` : ''
  return {
    tone,
    text: `${direction} · ${range}뷰 ${views.total}개 다시 만듦 · ${approval}${revisit}`,
  }
}
