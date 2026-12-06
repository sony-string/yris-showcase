import { describe, expect, it } from 'vitest'
import {
  lobbySearchSchema,
  toLobbyFilters,
} from '@/routes/-cowatch-lobby-search'

describe('lobbySearchSchema', () => {
  it('허용값이 아닌 주소 값은 모두 기본값이 된다', () => {
    const parsed = lobbySearchSchema.parse({
      sort: 'foo',
      visibility: 'x',
      cowatchTitleId: 'abc',
      title: '가'.repeat(51),
    })

    expect(parsed).toStrictEqual({
      sort: undefined,
      visibility: undefined,
      cowatchTitleId: undefined,
      title: undefined,
    })
  })

  it('작품 ID 0은 받지 않는다', () => {
    expect(
      lobbySearchSchema.parse({ cowatchTitleId: '0' }).cowatchTitleId,
    ).toBe(undefined)
  })

  it('숫자 문자열 작품 ID는 정수로 바꿔 받는다', () => {
    expect(
      lobbySearchSchema.parse({ cowatchTitleId: '17' }).cowatchTitleId,
    ).toBe(17)
  })

  it('검색어는 앞뒤 공백을 걷고 NFC로 바꾼 값이다', () => {
    const decomposed = '진격'.normalize('NFD')

    expect(lobbySearchSchema.parse({ title: `  ${decomposed} ` }).title).toBe(
      '진격',
    )
  })

  it('걷은 뒤 50자면 받고 51 코드 포인트면 버린다', () => {
    expect(
      lobbySearchSchema.parse({ title: ` ${'가'.repeat(50)} ` }).title,
    ).toBe('가'.repeat(50))
    expect(
      lobbySearchSchema.parse({ title: '😀'.repeat(51) }).title,
    ).toBeUndefined()
  })
})

describe('toLobbyFilters', () => {
  it('정렬이 없으면 시청자 많은 순을 채운다', () => {
    expect(toLobbyFilters({})).toStrictEqual({
      visibility: undefined,
      cowatchTitleId: undefined,
      title: undefined,
      sort: 'viewer_count_desc',
    })
  })
})
