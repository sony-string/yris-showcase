import { describe, expect, it } from 'vitest'
import {
  memberDetailSchema,
  memberPageSchema,
  nicknameChangeResultSchema,
} from './members'

/** 회원 응답 스키마 (SPEC-FDH-294-admin-fe §4 케이스 56). */

const ROW = {
  uid: '01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07',
  nickname: '아리스',
  nicknameCode: '184233',
  joinedAt: '2026-10-01T03:00:00Z',
}

const PAGE = { items: [ROW], page: 1, size: 20, totalCount: 45 }

const CHANGE = {
  actorName: 'admin-example',
  changedAt: '2026-10-20T01:05:00Z',
  beforeNickname: '길동01012345678',
  beforeNicknameCode: '507311',
  afterNickname: '아리스',
  afterNicknameCode: '052781',
  reason: '전화번호 포함',
}

const DETAIL = {
  uid: '0199a3c7-5b2e-7f10-8d64-3e9f1a7c2b58',
  nickname: '아리스',
  nicknameCode: '052781',
  joinedAt: '2026-09-12T03:00:00Z',
  provider: 'GOOGLE',
  email: 'gildong.yris@gmail.com',
  emailVerified: true,
  nicknameChanges: [CHANGE],
}

const RESULT = { nickname: '아리스', nicknameCode: '052781' }

function without<T extends object>(value: T, key: keyof T) {
  return Object.fromEntries(
    Object.entries(value).filter(([name]) => name !== key),
  )
}

describe('케이스 56 · 키 집합은 strict', () => {
  it('세 응답의 계약 모양은 통과한다', () => {
    expect(memberPageSchema.safeParse(PAGE).success).toBe(true)
    expect(memberDetailSchema.safeParse(DETAIL).success).toBe(true)
    expect(nicknameChangeResultSchema.safeParse(RESULT).success).toBe(true)
  })

  it.each([
    ['목록 응답에 모르는 키', memberPageSchema, { ...PAGE, cursor: null }],
    [
      '목록 행에 모르는 키(email)',
      memberPageSchema,
      { ...PAGE, items: [{ ...ROW, email: 'yris.user@gmail.com' }] },
    ],
    ['목록 응답에 빠진 키', memberPageSchema, without(PAGE, 'totalCount')],
    [
      '목록 행에 빠진 키',
      memberPageSchema,
      { ...PAGE, items: [without(ROW, 'joinedAt')] },
    ],
    [
      '상세에 모르는 키(birthDate)',
      memberDetailSchema,
      { ...DETAIL, birthDate: '2000-01-01' },
    ],
    ['상세에 빠진 키', memberDetailSchema, without(DETAIL, 'emailVerified')],
    [
      '변경 기록에 모르는 키',
      memberDetailSchema,
      { ...DETAIL, nicknameChanges: [{ ...CHANGE, actorId: 3 }] },
    ],
    [
      '변경 기록에 빠진 키',
      memberDetailSchema,
      { ...DETAIL, nicknameChanges: [without(CHANGE, 'reason')] },
    ],
    [
      '변경 결과에 모르는 키',
      nicknameChangeResultSchema,
      { ...RESULT, actorName: 'admin-example' },
    ],
    [
      '변경 결과에 빠진 키',
      nicknameChangeResultSchema,
      without(RESULT, 'nicknameCode'),
    ],
  ] as const)('%s → 파싱 실패', (_, schema, value) => {
    expect(schema.safeParse(value).success).toBe(false)
  })

  it.each([
    ['소수 초 없음', '2026-10-01T03:00:00Z'],
    ['밀리초 3자리', '2026-10-01T03:00:00.123Z'],
    ['마이크로초 6자리', '2026-10-01T03:00:00.123456Z'],
  ])('실서버 시각(%s) — joinedAt·changedAt 모두 받는다', (_, instant) => {
    expect(
      memberPageSchema.safeParse({
        ...PAGE,
        items: [{ ...ROW, joinedAt: instant }],
      }).success,
    ).toBe(true)
    expect(
      memberDetailSchema.safeParse({
        ...DETAIL,
        joinedAt: instant,
        nicknameChanges: [{ ...CHANGE, changedAt: instant }],
      }).success,
    ).toBe(true)
  })

  it('표시용 값 칸은 문자열이면 받는다 — 0 채움 코드 "000123"·모르는 로그인 수단 "KAKAO"', () => {
    const parsed = memberDetailSchema.parse({
      ...DETAIL,
      nicknameCode: '000123',
      provider: 'KAKAO',
    })
    expect(parsed.nicknameCode).toBe('000123')
    expect(parsed.provider).toBe('KAKAO')
    expect(
      memberPageSchema.parse({
        ...PAGE,
        items: [{ ...ROW, nicknameCode: '000123' }],
      }).items[0].nicknameCode,
    ).toBe('000123')
  })
})
