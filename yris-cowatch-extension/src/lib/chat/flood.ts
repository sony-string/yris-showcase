/**
 * 도배 거부 뒤 입력창 글 되돌림(SPEC-FDH-238-flood-ui §3.1). `last`는 직전 되돌림 직후의 입력창 값이다.
 *
 * 거부 응답은 보낸 뒤 수백 ms 안에 온다. 그사이 새로 친 글이 있으면 거부된 글이 먼저 쓴 글이라 앞에 두고,
 * 연달아 거부돼 입력창에 되돌린 글만 있으면 뒤에 붙여 보낸 순서를 지킨다. 합친 글은 자르지 않는다.
 */
export function restoreInput(
  rejected: string,
  current: string,
  last: string | null,
): string {
  if (current === '') return rejected
  if (current === last) return `${current} ${rejected}`
  return `${rejected} ${current}`
}

/** 안내를 지우는 시간 — 서버 제한 시간과 같은 클라이언트 상수(SD-5). */
export const FLOOD_NOTICE_MS = 0 // [비공개] 운영 값은 공개 저장소에서 제외
