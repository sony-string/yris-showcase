/**
 * 화면 쪽 나누기 — 서버가 전량을 내리므로 자르는 자리는 여기 하나다.
 *
 * 모수는 **지금 보이는 행**이다. 「처리 대상만」이면 처리 대상 행만 세어 쪽을 만들고, 접힘을
 * 펼치면 그 행까지 포함해 쪽을 다시 만든다 — 서버가 쪽을 나눴다면 이 계산이 성립하지 않는다
 * (쪽마다 보이는 행 수가 들쭉날쭉해진다).
 *
 * 회차 메타 탭에서 공용으로 승격했다(SPEC-FDH-142-web §3) — 전량 응답 + 화면 쪽 나누기를
 * 쓰는 탭이 둘이 되면서, 같은 산식을 복제하지 않게 자리 하나로 모은다.
 */

/** 한 쪽에 담는 행 수. 전량 응답 목록들이 같은 값을 쓴다. */
export const PAGE_SIZE = 20

/**
 * 쪽 번호를 모수 안으로 접는다.
 *
 * 접힘을 접거나 목록이 줄면 지금 보고 있던 쪽이 모수 밖으로 나갈 수 있다 — 그때 빈 화면을
 * 보여 주지 않으려면 마지막 쪽으로 당겨야 한다. 0건이면 1쪽이다(쪽 자체는 늘 하나 있다).
 */
export function clampPage(page: number, totalItems: number): number {
  const lastPage = Math.max(1, Math.ceil(totalItems / PAGE_SIZE))
  return Math.min(Math.max(page, 1), lastPage)
}

/** 그 쪽에 보일 행. 쪽 번호는 1부터다. */
export function pageSlice<T>(items: T[], page: number): T[] {
  const from = (clampPage(page, items.length) - 1) * PAGE_SIZE
  return items.slice(from, from + PAGE_SIZE)
}
