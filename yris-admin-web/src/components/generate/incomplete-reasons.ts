/**
 * 등록 결손 사유의 문면 변환.
 *
 * 계약이 나열한 사유 밖의 값이 와도 화면은 산다 — 원문 슬러그를 괄호에 달아 보여 주므로
 * 어드민이 무슨 일이 났는지 작품 관리에서 확인할 수 있다.
 */
const INCOMPLETE_REASON_MESSAGES: Record<string, string> = {
  registration_missing: '등록 설정이 실리지 않았습니다',
  wiki_entrypoint_missing: '위키 진입점이 등록되지 않았습니다',
  block_selection_empty: '생성 블록 선택이 비어 있습니다',
}

export function describeIncompleteReason(reason: string) {
  return (
    INCOMPLETE_REASON_MESSAGES[reason] ?? `등록 정보가 미완성입니다 (${reason})`
  )
}
