/**
 * 작품 풀 순서 옮기기 — 순서 저장은 DELETED 아닌 작품 전부를 받는다(ARCH-FDH-392 §5 `PUT /items/order`).
 *
 * 거른 화면(노출만·검색)에서 옮기면 보이는 작품끼리만 자리를 바꾸고, 안 보이는 작품은 전체 순서에서
 * 제자리에 둔다 — 보이는 작품들이 차지하던 칸들을 새 순서로 다시 채운다.
 */
export function moveInOrder(
  order: number[],
  visible: number[],
  id: number,
  toIndex: number,
): number[] {
  const rest = visible.filter((visibleId) => visibleId !== id)
  const position = Math.max(0, Math.min(toIndex, rest.length))
  const nextVisible = [...rest.slice(0, position), id, ...rest.slice(position)]
  const isVisible = new Set(visible)
  let cursor = 0
  return order.map((orderId) =>
    isVisible.has(orderId) ? nextVisible[cursor++] : orderId,
  )
}

/**
 * 임시 순서를 지금 작품 풀에 맞춘다 — 그사이 빠진 작품은 버리고 새로 생긴 작품은 끝에 붙인다.
 * 서버 순서를 그대로 두는 것이 아니라 «옮기던 순서»를 지킨다.
 */
export function alignOrder(draft: number[], current: number[]): number[] {
  const live = new Set(current)
  const kept = draft.filter((id) => live.has(id))
  const known = new Set(kept)
  return [...kept, ...current.filter((id) => !known.has(id))]
}
