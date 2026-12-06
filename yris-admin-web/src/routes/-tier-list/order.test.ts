import { describe, expect, it } from 'vitest'
import { alignOrder, moveInOrder } from './order'

describe('moveInOrder', () => {
  it('거른 화면에서 옮기면 안 보이는 작품은 제자리에 두고 보이는 작품끼리만 자리를 바꾼다', () => {
    expect(moveInOrder([1, 2, 3, 4, 5], [1, 3, 5], 5, 0)).toStrictEqual([
      5, 2, 1, 4, 3,
    ])
  })

  it('전체 화면에서 한 칸 아래로 옮기면 이웃과 자리를 바꾼다', () => {
    expect(moveInOrder([1, 2, 3], [1, 2, 3], 1, 1)).toStrictEqual([2, 1, 3])
  })
})

describe('alignOrder', () => {
  it('빠진 작품은 버리고 새 작품은 끝에 붙인다', () => {
    expect(alignOrder([3, 1, 2], [1, 2, 4])).toStrictEqual([1, 2, 4])
    expect(alignOrder([3, 1, 2], [1, 2, 3, 4])).toStrictEqual([3, 1, 2, 4])
  })
})
