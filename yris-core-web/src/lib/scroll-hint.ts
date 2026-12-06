/**
 * 스크롤 힌트(PRD-FDH-351)의 판정 — 스크롤 위치가 앞·뒤로 더 볼 내용을 남겼는가.
 *
 * 가로 줄(큐레이션)과 세로 페이지(랜딩)가 같은 판정을 쓴다. 1px 여유는 소수점 스크롤 값 때문에 끝에 닿아도
 * 0.5px쯤 남는 브라우저가 있어서다.
 */
export function scrollRemains(
  offset: number,
  viewportSize: number,
  contentSize: number,
): { before: boolean; after: boolean } {
  return {
    before: offset > 1,
    after: offset + viewportSize < contentSize - 1,
  }
}
