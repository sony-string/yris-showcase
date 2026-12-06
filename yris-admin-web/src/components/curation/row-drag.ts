import type { DragEvent } from 'react'

/**
 * 목록 행 끌기의 공통 조작.
 *
 * 두 목록(게시 구성·작품 구성)이 같은 규칙을 밟는다 — 지나가는 자리로 행이 곧바로 끼어들고,
 * 원래 자리는 빈 슬롯으로 남으며, 커서를 따라다니는 것은 행 전체의 스냅샷이다. 놓기 전에
 * 결과가 보이지 않으면 "어디에 떨어질지" 를 손으로 더듬어 맞춰야 한다.
 */

/**
 * 지금 끌고 있는 행의 자리 표시 — 내용은 흐려지고 점선 테두리에 바닥색이 깔린다.
 *
 * 테두리는 평소보다 진한 쪽을 쓴다. 옅은 선으로는 빈 슬롯인지 그냥 행인지가 갈리지 않는다.
 */
export const DRAGGING_ROW_CLASS =
  'border-border-emphasized border-dashed bg-muted [&>*]:opacity-30'

/** 끌 수 있는 자리라는 신호를 손잡이에 준다. */
export const DRAG_HANDLE_CLASS =
  'border-border text-secondary shrink-0 cursor-grab rounded-md border px-1.5 py-1 text-[13px] leading-none select-none active:cursor-grabbing'

export const DRAG_HANDLE_TITLE = '끌어서 순서 변경 · 초점을 두고 위·아래 화살표'

/** 커서를 따라다니는 복제본에 붙이는 표식 — 끝난 뒤 이것으로 찾아 걷어 낸다. */
const GHOST_MARK = 'data-row-drag-ghost'

/**
 * 입력칸에 적힌 글자는 속성이 아니라 DOM 프로퍼티라 복제에 딸려 오지 않는다.
 * 옮기지 않으면 작품 행 그림에서 추천 이유만 빈칸으로 뜬다.
 */
function copyFieldValues(row: HTMLElement, ghost: HTMLElement) {
  const selector = 'input, textarea'
  const copies = ghost.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>(
    selector,
  )
  row
    .querySelectorAll<HTMLInputElement | HTMLTextAreaElement>(selector)
    .forEach((field, index) => {
      const copy = copies[index]
      if (copy) copy.value = field.value
    })
}

/**
 * 끌기 그림을 행의 복제본으로 만든다 — 화면에 서 있는 행 자체를 넘기지 않는 이유가 있다.
 *
 * 브라우저는 넘겨받은 요소를 그 자리의 조상들과 함께 그린다. 행 위쪽 어딘가에 흐림·변형이
 * 걸려 있으면 캡처 범위가 그 조상만큼 넓어져, 커서에 화면 전체를 찍은 듯한 그림이 매달린다
 * (실측). 복제본을 본문 바로 밑에 세워 행 크기로 못 박으면 그 굴레에서 벗어난다.
 */
function buildGhost(row: HTMLElement, rect: DOMRect) {
  const ghost = row.cloneNode(true) as HTMLElement
  copyFieldValues(row, ghost)
  // 원본이 이미 빈 슬롯 차림이면 그림까지 흐려진다 — 복제본은 평소 차림으로 되돌린다.
  for (const token of DRAGGING_ROW_CLASS.split(' '))
    ghost.classList.remove(token)
  ghost.setAttribute(GHOST_MARK, '')
  // 화면 밖에 선 그림일 뿐이다 — 보조 기술에 같은 행이 두 번 읽히면 안 된다.
  ghost.setAttribute('aria-hidden', 'true')
  ghost.style.cssText = [
    'position:fixed',
    'top:-9999px',
    'left:0',
    `width:${rect.width}px`,
    `height:${rect.height}px`,
    'margin:0',
    'box-sizing:border-box',
    'pointer-events:none',
  ].join(';')
  return ghost
}

/** 끌기가 끝났다 — 남은 복제본을 걷어 낸다. 끌기마다 하나씩 쌓이면 본문이 불어난다. */
export function endRowDrag() {
  for (const ghost of document.querySelectorAll(`[${GHOST_MARK}]`)) {
    ghost.remove()
  }
}

/**
 * 커서를 따라다니는 그림을 행 전체로 잡되, 잡은 지점을 그대로 앵커로 둔다.
 *
 * 앵커를 고정값으로 주면 드는 순간 그림이 커서 밑에서 옆으로 미끄러진다.
 */
function attachRowDragImage(event: DragEvent<HTMLElement>) {
  const row = event.currentTarget.closest('li')
  if (!row || typeof event.dataTransfer.setDragImage !== 'function') return

  endRowDrag()
  const rect = row.getBoundingClientRect()
  const ghost = buildGhost(row, rect)
  document.body.append(ghost)
  event.dataTransfer.setDragImage(
    ghost,
    event.clientX - rect.left,
    event.clientY - rect.top,
  )
}

/** 행을 집는다 — 옮기는 조작임을 브라우저에도 알려 커서가 복사 모양으로 뜨지 않게 한다. */
export function startRowDrag(event: DragEvent<HTMLElement>, id: number) {
  event.dataTransfer.effectAllowed = 'move'
  event.dataTransfer.setData('text/plain', String(id))
  attachRowDragImage(event)
}
