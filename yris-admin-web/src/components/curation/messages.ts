import { ApiError } from '@/lib/fetch-client'

/**
 * 큐레이션 화면 문구. 스펙의 문구 표가 원천이고, 코드에서는 이 파일이 그 표다 —
 * 같은 문장이 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 */
export const CURATION_MESSAGES = {
  loading: '불러오는 중',
  emptySections: '큐레이션이 없습니다 — 새 큐레이션으로 시작하세요',
  clearAllGate: '반영하면 메인에서 큐레이션이 모두 사라집니다 — 계속할까요?',
  leaveGate: '저장하지 않은 변경이 있습니다 — 버리고 이동할까요?',
  liveSave: '게시 중인 섹션입니다 — 저장하면 바로 메인에 반영됩니다',
  spoilerWarning:
    '제목·부제·추천 이유에 스포일러를 넣지 마세요 — 시스템이 걸러 주지 않습니다',
  sectionLimit: '섹션은 최대 20개입니다',
  itemLimit: '한 섹션에 작품은 최대 20개입니다',
  duplicateItem: '이미 이 섹션에 있는 작품입니다',
  hiddenBadge: '메인 미노출',
  hiddenItemNote: '작품이 닫혀 있어 메인에서 이 카드만 빠집니다',
  itemRemoveNote:
    '제거하면 추천 이유도 함께 삭제됩니다 — 다시 추가하면 새로 작성합니다',
  slugLocked: '게시 중에는 슬러그를 바꿀 수 없습니다 — 보관 후 수정하세요',
  deleteLocked: '게시 중인 섹션은 삭제할 수 없습니다 — 보관 후 삭제하세요',
  slugConflict: '이미 사용 중인 슬러그입니다',
  applyRejected:
    '구성이 최신이 아닙니다 — 목록을 새로고침했습니다. 다시 확인 후 반영하세요',
  loadBlocked: '구성의 섹션이 모두 삭제되어 불러올 수 없습니다',
  emptyReleases: '반영 이력이 없습니다',
  releaseCap: '최근 20건까지 표시됩니다',
  sectionMissing: '섹션을 찾을 수 없습니다 — 목록을 새로고침했습니다',
  noPendingChange: '보류 중인 변경이 없습니다.',
  dragHint: '행을 끌어 게시 ↔ 보관 전환 · 순서 이동 — 반영 시 일괄 적용',
  keyboardHint:
    '순서 핸들에 초점을 두고 위·아래 화살표를 누르면 순서를 옮기거나 게시 ↔ 보관을 전환합니다.',
  previewRules:
    '소비 규칙 재현 — 닫힌 작품 카드 제외 · 빈 섹션 숨김 · 한국어 고정',
  previewNoSelection: '섹션을 선택하면 그 섹션만 미리 봅니다',
  previewEmpty: '메인에 나갈 섹션이 없습니다',
}

/** 불러오기가 삭제된 섹션을 걸러 냈을 때, 무엇이 빠졌는지 그때 이름으로 밝힌다. */
export function describeLoadPartial(missingTitles: string[]) {
  return `삭제된 섹션은 제외했습니다 — ${missingTitles.join(' · ')}`
}

/** 게시 구성 패널 머리의 마지막 반영 표시. 이력 목록의 첫 원소를 그대로 쓴다. */
export function describeLastRelease(actorName: string, appliedAt: string) {
  return `마지막 반영 · ${actorName} · ${formatTimestamp(appliedAt)}`
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

export function formatTimestamp(iso: string) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return iso
  return `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(at.getMinutes())}`
}

const SAVE_FAILURE_MESSAGES: Record<string, string> = {
  'slug-conflict': CURATION_MESSAGES.slugConflict,
  'section-published': CURATION_MESSAGES.slugLocked,
  'not-found': CURATION_MESSAGES.sectionMissing,
  'invalid-request': '서버 검증을 통과하지 못해 저장하지 못했습니다',
}

export function describeSaveFailure(error: unknown) {
  if (error instanceof ApiError && error.type) {
    return SAVE_FAILURE_MESSAGES[error.type] ?? '섹션을 저장하지 못했습니다'
  }
  return '섹션을 저장하지 못했습니다'
}

export function describeDeleteFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.type === 'section-published')
      return CURATION_MESSAGES.deleteLocked
    if (error.type === 'not-found') return CURATION_MESSAGES.sectionMissing
  }
  return '섹션을 삭제하지 못했습니다'
}

/**
 * 반영 실패 안내. 400은 그 사이 섹션이 사라진 낡은 구성이라 재조회·재조립까지 안내가
 * 이어지고, 그 외 실패는 다시 시도하면 되는 일이다.
 */
export function describeApplyFailure(error: unknown) {
  if (error instanceof ApiError && error.status === 400) {
    return CURATION_MESSAGES.applyRejected
  }
  return '게시 구성을 반영하지 못했습니다'
}

export function describeCreateFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.type === 'slug-conflict') return CURATION_MESSAGES.slugConflict
    if (error.type === 'invalid-request') return CURATION_MESSAGES.sectionLimit
  }
  return '섹션을 만들지 못했습니다'
}
