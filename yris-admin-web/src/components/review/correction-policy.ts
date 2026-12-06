/**
 * 값 교정을 닫아 두는 블록.
 *
 * 삽입곡 정리의 사실은 자막 추출이 아니라 곡 자산의 거울이라, 여기서 고쳐도 다음 수집이 자산
 * 값으로 조용히 되돌린다. 곡 값의 정본 통로는 곡 저장(삽입곡 링크 탭)이다 — 서버도 같은 블록의
 * 값 교정 적재를 거절한다.
 */
export const CORRECTION_BLOCKED_BLOCK_TYPES: ReadonlySet<string> = new Set([
  'music-releases',
])

export function isCorrectionBlocked(blockType: string) {
  return CORRECTION_BLOCKED_BLOCK_TYPES.has(blockType)
}
