import { describe, expect, it } from 'vitest'
import { factSearchSchema } from './search-schema'

describe('factSearchSchema', () => {
  it('형식이 틀린 칸만 버리고 나머지는 살린다', () => {
    expect(
      factSearchSchema.parse({ episode: 0, block: 'clue-board', risk: 'x' }),
    ).toStrictEqual({
      episode: undefined,
      block: 'clue-board',
      risk: undefined,
    })
  })

  it('글 하나·숫자 하나로 온 대상도 배열로 받는다', () => {
    expect(factSearchSchema.parse({ subject: 'eren' }).subject).toStrictEqual([
      'eren',
    ])
    expect(factSearchSchema.parse({ subject: 123 }).subject).toStrictEqual([
      '123',
    ])
    expect(
      factSearchSchema.parse({ subject: ['a', 'b'] }).subject,
    ).toStrictEqual(['a', 'b'])
  })

  it('대상이 50개를 넘거나 빈 글이면 대상 칸을 버린다', () => {
    const many = Array.from({ length: 51 }, (_, index) => `k${index}`)

    expect(factSearchSchema.parse({ subject: many }).subject).toBe(undefined)
    expect(factSearchSchema.parse({ subject: ['  '] }).subject).toBe(undefined)
  })

  it('글로 온 회차는 숫자로 읽는다', () => {
    expect(factSearchSchema.parse({ episode: '7' }).episode).toBe(7)
  })
})
