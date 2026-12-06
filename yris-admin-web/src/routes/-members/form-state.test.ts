import { describe, expect, it } from 'vitest'
import { evaluateNicknameForm } from './form-state'

/** 닉네임 변경 폼의 저장 가능 판정 (SPEC-FDH-294-admin-fe §4 케이스 37~39). */

const CURRENT = '길동01012345678'

function evaluate(nickname: string, reason: string, isSaving = false) {
  return evaluateNicknameForm({
    nickname,
    reason,
    currentNickname: CURRENT,
    isSaving,
  })
}

describe('케이스 37 · 저장 꺼짐', () => {
  it.each([
    ['아리스', ''],
    ['아리스', '   '],
    [CURRENT, 'x'],
    ['', 'x'],
  ])('(%s, %s) → 꺼짐', (nickname, reason) => {
    expect(evaluate(nickname, reason).canSave).toBe(false)
  })

  it('(아리스, 전화번호 포함) → 켜짐', () => {
    expect(evaluate('아리스', '전화번호 포함').canSave).toBe(true)
  })

  it('저장 요청 중이면 꺼진다', () => {
    expect(evaluate('아리스', '전화번호 포함', true).canSave).toBe(false)
  })
})

describe('케이스 38 · 꺼진 이유', () => {
  it.each([
    ['아리스', '', ['reason-empty'], false],
    ['아리스', '   ', ['reason-empty'], false],
    [CURRENT, 'x', ['same-nickname'], true],
    [CURRENT, '', ['same-nickname', 'reason-empty'], true],
    ['', 'x', [], false],
    ['아리스', '전화번호 포함', [], false],
  ] as const)(
    '(%s, %s) → 이유 %j · 같은 닉네임 힌트 %s',
    (nickname, reason, blocked, same) => {
      const state = evaluate(nickname, reason)
      expect(state.blockedReasons).toEqual(blocked)
      expect(state.isSameNickname).toBe(same)
    },
  )

  it('닉네임은 글자 그대로 비교한다 — 앞뒤 공백이 붙으면 다른 닉네임이다', () => {
    expect(evaluate(` ${CURRENT}`, 'x').isSameNickname).toBe(false)
  })
})

describe('케이스 39 · 사유 길이', () => {
  const body200 = '가'.repeat(200)

  it('200자 → 켜짐, 「200/200」 자리 값 200', () => {
    const state = evaluate('아리스', body200)
    expect(state.canSave).toBe(true)
    expect(state.reasonLength).toBe(200)
    expect(state.isReasonTooLong).toBe(false)
  })

  it('201자 → 꺼짐 · 상한 넘음', () => {
    const state = evaluate('아리스', `${body200}가`)
    expect(state.canSave).toBe(false)
    expect(state.isReasonTooLong).toBe(true)
    expect(state.reasonLength).toBe(201)
  })

  it('앞뒤 공백 둘 + 본문 200자 → 켜짐(공백을 뺀 길이로 잰다)', () => {
    const state = evaluate('아리스', ` ${body200} `)
    expect(state.canSave).toBe(true)
    expect(state.reasonLength).toBe(200)
  })

  it('길이는 UTF-16 단위다 — Java String.length()와 같다', () => {
    // 이모지 하나는 UTF-16 두 단위다.
    expect(evaluate('아리스', '😀').reasonLength).toBe(2)
  })
})
