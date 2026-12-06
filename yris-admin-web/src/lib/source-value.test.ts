import { describe, expect, it } from 'vitest'
import { containsHangul } from './source-value'

describe('containsHangul', () => {
  it('글 안의 한글을 찾는다', () => {
    expect(containsHangul('Eren 엘런')).toBe(true)
    expect(containsHangul('Eren Yeager')).toBe(false)
  })

  it('배열·객체 속 글까지 펼쳐 본다', () => {
    expect(containsHangul({ typeTag: ['family'], note: ['가족'] })).toBe(true)
    expect(containsHangul({ fought: true, members: ['Eren'] })).toBe(false)
  })

  it('펼칠 수 없는 값은 한글이 없다고 본다', () => {
    expect(containsHangul(undefined)).toBe(false)
  })
})
