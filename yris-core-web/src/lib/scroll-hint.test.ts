import { describe, expect, it } from 'vitest'
import { scrollRemains } from './scroll-hint'

describe('scrollRemains', () => {
  it('맨 앞에서는 뒤에만 더 볼 내용이 남는다', () => {
    expect(scrollRemains(0, 358, 1000)).toEqual({ before: false, after: true })
  })

  it('중간에서는 앞뒤 모두 남는다', () => {
    expect(scrollRemains(300, 358, 1000)).toEqual({ before: true, after: true })
  })

  it('끝에 닿으면 뒤에는 남지 않는다 — 소수점 스크롤 값도 끝으로 본다', () => {
    expect(scrollRemains(641.5, 358, 1000)).toEqual({
      before: true,
      after: false,
    })
  })

  it('내용이 화면보다 짧으면 어느 쪽에도 남지 않는다', () => {
    expect(scrollRemains(0, 358, 300)).toEqual({ before: false, after: false })
  })
})
