import { describe, expect, it } from 'vitest'
import { PAGE_SIZE, clampPage, pageSlice } from './pagination'

/** 화면 쪽 나누기 (SPEC-FDH-139-web §2 「목록 2종의 쪽 나누기」 · 케이스 24·24b·24c). */

const rows = Array.from({ length: 25 }, (_, index) => index + 1)

describe('clampPage', () => {
  it('모수 밖의 쪽 번호를 마지막 쪽으로 당긴다', () => {
    expect(clampPage(9, 25)).toBe(2)
  })

  it('0건이어도 1쪽에 선다', () => {
    expect(clampPage(3, 0)).toBe(1)
  })
})

describe('pageSlice', () => {
  it('한 쪽에 20행까지 담고 나머지를 다음 쪽에 남긴다', () => {
    expect(pageSlice(rows, 1)).toHaveLength(PAGE_SIZE)
    expect(pageSlice(rows, 2)).toEqual([21, 22, 23, 24, 25])
  })

  it('모수가 줄면 마지막 쪽의 행을 돌려준다', () => {
    expect(pageSlice(rows.slice(0, 5), 2)).toEqual([1, 2, 3, 4, 5])
  })
})
