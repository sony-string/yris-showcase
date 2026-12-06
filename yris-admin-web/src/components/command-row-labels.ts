/**
 * 대기 원천 사실 명령의 이름표 — 사실 목록의 대기 표시와 개요·블록 뷰 명령 행이 같이 쓴다.
 *
 * 실패 사유·범위·동작은 계약이 늘릴 수 있는 열린 어휘라 모르는 값은 받은 글자 그대로 그린다.
 */

const DIGEST_FAILURE_LABELS: Record<string, string> = {
  CorrectionItemStale: '사실이 그사이 바뀌어 대상을 찾지 못함',
  ItemRemovalBelowBound: '마지막 항목이라 지울 수 없음 — 회차 사실 삭제로',
  CorrectionTargetAmbiguous: '같은 대상 키가 둘 이상',
  FieldNotEditable: '고칠 수 없는 필드',
  digest_returned_false: '반영이 거절됨',
}

/** 소화 실패 사유 이름표. */
export function describeDigestFailure(kind: string) {
  return DIGEST_FAILURE_LABELS[kind] ?? kind
}

/** 대기 단위 이름표 — 범위·동작 조합. 항목 고치기의 루트 경로(`""`)는 사실 자체 필드다. */
export function describePendingUnit(
  scope: string,
  action: string,
  factPath: string | null,
) {
  if (action === 'correct') {
    return (factPath ?? '') === ''
      ? '고치기 대기(사실 자체 필드)'
      : '고치기 대기'
  }
  if (action === 'remove') {
    if (scope === 'item') return '항목 삭제 대기'
    if (scope === 'fact') return '회차 사실 삭제 대기'
    if (scope === 'subject') return '대상 전체 삭제 대기'
  }
  return `${action} · ${scope}`
}
