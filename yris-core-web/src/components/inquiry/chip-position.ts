/**
 * 선택 끝점 아래에 칩을 놓는다.
 *
 * 기준점이 선택의 **마지막 줄 끝**인 것은 드래그가 끝난 자리이기 때문이다 — 손이 이미 거기
 * 있으므로 가장 가까운 자리에 버튼을 둔다. 선택의 중앙 위에 띄우면 손을 되돌려야 하고,
 * 모바일에서는 롱프레스가 띄운 네이티브 복사·공유 메뉴와 겹친다.
 */

/** 끝점에서 왼쪽으로 물리는 양 — 칩이 끝점에 딱 붙으면 글자와 맞닿아 읽기 어렵다. */
const OFFSET_X = 12

/** 선택 아래로 띄우는 간격. 뒤집을 때는 위로 같은 간격을 둔다. */
const OFFSET_Y = 6

/** 뷰포트 가장자리에서 남기는 여백 — 칩이 화면 끝에 붙어 잘리지 않게 한다. */
const EDGE_MARGIN = 8

export interface Rect {
  top: number
  bottom: number
  right: number
}

export interface Size {
  width: number
  height: number
}

export interface Viewport {
  width: number
  height: number
  scrollX: number
  scrollY: number
}

export interface Position {
  left: number
  top: number
}

/**
 * 뷰포트 좌표의 선택 사각형을 **문서 좌표의 칩 위치**로 옮긴다.
 *
 * 문서 좌표인 이유는 칩이 절대 배치라서다. 뷰포트 좌표로 두면 스크롤할 때마다 다시 계산해야
 * 하는데, 스크롤은 칩을 없애는 조건이라 다시 계산할 일 자체가 없다.
 *
 * 아래 공간이 모자라면 선택 위로 뒤집는다 — 화면 밖에 놓느니 가리는 쪽이 낫다.
 *
 * @param preferAbove 터치로 고른 선택인가. 롱프레스 선택 아래에는 네이티브 복사·공유 메뉴가
 *   뜨므로 칩을 위에 둔다 — 겹치면 사용자가 칩을 누를 수 없다. 위에 자리가 없으면 아래로 내린다
 */
export function chipPosition(
  selection: Rect,
  chip: Size,
  viewport: Viewport,
  preferAbove = false,
): Position {
  const below = selection.bottom + OFFSET_Y
  const above = selection.top - OFFSET_Y - chip.height
  const flips = preferAbove ? above >= 0 : below + chip.height > viewport.height
  const top = flips ? above : below

  const maxLeft = viewport.width - chip.width - EDGE_MARGIN
  const left = Math.min(
    Math.max(selection.right - OFFSET_X, EDGE_MARGIN),
    Math.max(maxLeft, EDGE_MARGIN),
  )

  return { left: left + viewport.scrollX, top: top + viewport.scrollY }
}
