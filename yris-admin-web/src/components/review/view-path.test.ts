import { describe, expect, it } from 'vitest'
import { readCardFields, readViewPath } from './view-path'

const PAYLOAD = {
  view: {
    epTitle: '이번 회차 요약',
    summaryBase: [
      { title: '기록소 개방', description: '봉인이 풀린다' },
      {
        title: '누락된 좌표',
        description: '좌표가 등대와 이어진다',
        tags: ['등대', '좌표'],
      },
    ],
  },
}

describe('readViewPath', () => {
  it('숫자 마디를 배열 인덱스로 읽는다', () => {
    expect(readViewPath(PAYLOAD.view, 'summaryBase.1')).toStrictEqual({
      title: '누락된 좌표',
      description: '좌표가 등대와 이어진다',
      tags: ['등대', '좌표'],
    })
  })

  it('빈 문자열은 본문 최상위다', () => {
    expect(readViewPath(PAYLOAD.view, '')).toBe(PAYLOAD.view)
  })

  it('없는 자리는 undefined로 돌아온다', () => {
    expect(readViewPath(PAYLOAD.view, 'summaryBase.9.title')).toBe(undefined)
  })
})

describe('readCardFields', () => {
  it('봉투를 받아 본문 기준 자리로 그 카드의 필드만 지금 값으로 채운다', () => {
    expect(
      readCardFields(PAYLOAD, 'summaryBase.1', ['title', 'description']),
    ).toStrictEqual({
      title: '누락된 좌표',
      description: '좌표가 등대와 이어진다',
    })
  })

  it('봉투 접두어가 붙은 자리는 계약 표기가 아니라 빈 값이다', () => {
    // 계약은 본문 기준(`summaryBase.1`)으로 자리를 낸다 — 봉투 기준으로 읽으면 한 카드도 안 맞는다.
    expect(
      readCardFields(PAYLOAD, 'view.summaryBase.1', ['title']),
    ).toStrictEqual({ title: undefined })
  })

  it('문자열이 아닌 값은 형태 그대로 넘긴다 — 목록을 문자열로 뭉개지 않는다', () => {
    expect(readCardFields(PAYLOAD, 'summaryBase.1', ['tags'])).toStrictEqual({
      tags: ['등대', '좌표'],
    })
  })

  it('고칠 필드가 없는 카드는 빈 폼이 된다', () => {
    expect(readCardFields(PAYLOAD, 'summaryBase.0', [])).toStrictEqual({})
  })

  it('봉투가 객체가 아니면 빈 값으로 연다', () => {
    expect(readCardFields(null, 'summaryBase.0', ['title'])).toStrictEqual({
      title: undefined,
    })
  })
})
