import { afterEach, describe, expect, it, vi } from 'vitest'
import type { DragEvent } from 'react'
import { endRowDrag, startRowDrag } from './row-drag'

/**
 * 끌기 그림 — 커서에 매달리는 것이 행 한 줄인지.
 *
 * 화면에 선 행을 그대로 넘기면 조상에 걸린 흐림·변형까지 함께 그려져 화면 전체를 찍은 듯한
 * 그림이 매달린다(실브라우저 실측). 여기서는 그 대신 세우는 복제본이 행 크기로 못 박혀
 * 본문 밑에 서는지, 끝난 뒤 걷히는지를 본다 — 그림 자체의 모습은 브라우저만 안다.
 */

const ROW_WIDTH = 320
const ROW_HEIGHT = 64

function mountRow() {
  const list = document.createElement('ul')
  const row = document.createElement('li')
  row.className = 'border-border bg-surface flex'
  const handle = document.createElement('button')
  const reason = document.createElement('textarea')
  reason.value = '추천 이유 한 줄'
  row.append(handle, reason)
  list.append(row)
  document.body.append(list)

  row.getBoundingClientRect = () =>
    ({ left: 100, top: 50, width: ROW_WIDTH, height: ROW_HEIGHT }) as DOMRect

  return { row, handle }
}

function dragEventFrom(target: HTMLElement) {
  return {
    currentTarget: target,
    clientX: 140,
    clientY: 70,
    dataTransfer: {
      effectAllowed: '',
      setData: vi.fn(),
      setDragImage: vi.fn(),
    },
  } as unknown as DragEvent<HTMLElement>
}

function ghosts() {
  return document.querySelectorAll<HTMLElement>('[data-row-drag-ghost]')
}

afterEach(() => {
  endRowDrag()
  document.body.replaceChildren()
})

describe('startRowDrag', () => {
  it('행 크기로 못 박은 복제본을 세우고 잡은 지점을 앵커로 넘긴다', () => {
    const { row, handle } = mountRow()
    const event = dragEventFrom(handle)

    startRowDrag(event, 41)

    const [ghost] = ghosts()
    expect(ghost).toBeDefined()
    expect(ghost).not.toBe(row)
    expect(ghost.style.position).toBe('fixed')
    expect(ghost.style.width).toBe(`${ROW_WIDTH}px`)
    expect(ghost.style.height).toBe(`${ROW_HEIGHT}px`)
    expect(event.dataTransfer.setDragImage).toHaveBeenCalledWith(ghost, 40, 20)
    expect(event.dataTransfer.setData).toHaveBeenCalledWith('text/plain', '41')
  })

  it('입력칸에 적힌 글자까지 복제본에 옮긴다', () => {
    const { handle } = mountRow()

    startRowDrag(dragEventFrom(handle), 41)

    const [ghost] = ghosts()
    expect(ghost.querySelector('textarea')?.value).toBe('추천 이유 한 줄')
  })

  it('끌기를 다시 걸어도 복제본은 한 벌만 남는다', () => {
    const { handle } = mountRow()

    startRowDrag(dragEventFrom(handle), 41)
    startRowDrag(dragEventFrom(handle), 41)

    expect(ghosts()).toHaveLength(1)
  })
})

describe('endRowDrag', () => {
  it('끝난 끌기의 복제본을 걷어 낸다', () => {
    const { handle } = mountRow()
    startRowDrag(dragEventFrom(handle), 41)

    endRowDrag()

    expect(ghosts()).toHaveLength(0)
  })
})
