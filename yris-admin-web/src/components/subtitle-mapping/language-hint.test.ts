import { describe, expect, it } from 'vitest'
import { extractLanguageHints, fileNameFromUrl } from './language-hint'

/**
 * 언어 힌트 추출 규칙 (SPEC-FDH-142-web §5 · 케이스 5).
 *
 * 화이트리스트 밖 2자 코드를 채택하지 않는 것이 규칙의 요점이다 — 제목 영단어 토큰(`it`·`no`·`is`
 * 류)의 오탐이 배지 신뢰를 깎는다. 힌트는 정식 검증이 아니라 파일명·주소의 표기일 뿐이다(SD-3).
 */
describe('extractLanguageHints', () => {
  it('지역 결합 토큰을 그대로 채택한다', () => {
    expect(extractLanguageHints('one-piece-02.ja-jp[sdh].srt', null)).toEqual([
      'ja-jp',
    ])
  })

  it('단독 언어 토큰을 채택한다', () => {
    expect(extractLanguageHints('one-piece-02.ja.srt', null)).toEqual(['ja'])
  })

  it('힌트 없는 이름은 빈 목록이다', () => {
    expect(extractLanguageHints('one-piece-02.srt', null)).toEqual([])
  })

  it('화이트리스트 밖 2자 토큰은 채택하지 않는다', () => {
    expect(extractLanguageHints('It Is No Time.srt', null)).toEqual([])
  })

  it('파일명이 비면 주소의 마지막 경로 세그먼트에서 추출한다', () => {
    expect(
      extractLanguageHints('', 'https://subs.example/files/one-piece-02.ko.srt'),
    ).toEqual(['ko'])
  })

  it('다중 매치는 등장순·중복 제거다', () => {
    expect(extractLanguageHints('op.en.ja.en.srt', null)).toEqual(['en', 'ja'])
  })

  it('원천이 둘 다 비면 빈 목록이다', () => {
    expect(extractLanguageHints(null, null)).toEqual([])
  })
})

describe('fileNameFromUrl', () => {
  it('마지막 경로 세그먼트를 URL 디코딩해 돌려준다', () => {
    expect(
      fileNameFromUrl('https://subs.example/files/one%20piece-02.ja.srt'),
    ).toBe('one piece-02.ja.srt')
  })

  it('주소가 비면 null이다', () => {
    expect(fileNameFromUrl(null)).toBeNull()
  })
})
