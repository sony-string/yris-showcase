import { beforeEach, describe, expect, it } from 'vitest'
import {
  changeMemberNickname,
  fetchMemberDetail,
  searchMembers,
} from '@/api/members'
import { ApiError } from '@/lib/fetch-client'
import {
  MOCK_ARIS_UID,
  MOCK_GILDONG_UID,
  MOCK_WITHDRAWN_UID,
  mockMemberChangeCount,
  mockMemberNickname,
  resetMemberMocks,
  setMockMemberNickname,
} from '@/mocks/member-handlers'
import type { MemberSearchRequest } from '@/schemas/members'

/**
 * 회원 목이 계약을 지나는가 (ARCH-FDH-294 §5 · admin-be 실서버 응답 모양).
 *
 * `api/members.ts`가 응답을 strict 스키마로 `parse`하므로, 이 파일이 빨개지는 것은 목이 실서버
 * 계약보다 좁거나 넓다는 뜻이다. 목 위에서 도는 화면 테스트 전부가 이 그물에 기댄다.
 */

beforeEach(() => {
  resetMemberMocks()
})

const BASE = 'http://localhost:3000'

function body(overrides: Partial<MemberSearchRequest> = {}) {
  return { by: 'nickname', q: '', page: 1, size: 20, ...overrides } as const
}

async function rawPost(path: string, payload: unknown, contentType: string) {
  const response = await fetch(`${BASE}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': contentType },
    body: typeof payload === 'string' ? payload : JSON.stringify(payload),
  })
  return { status: response.status, json: await response.json() }
}

async function failure(promise: Promise<unknown>) {
  const error = await promise.then(
    () => null,
    (caught: unknown) => caught,
  )
  expect(error).toBeInstanceOf(ApiError)
  return error as ApiError
}

const CHANGE = {
  nickname: '아리스',
  reason: '전화번호 포함',
  expectedNickname: '길동01012345678',
  expectedNicknameCode: '507311',
}

/** 실서버 `Instant` 직렬화 꼴 — 소수 초 없음·3자리·6자리. */
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{3}|\.\d{6})?Z$/

describe('목록·검색', () => {
  it('활성 45명을 가입일 최신순으로 주고, 시각은 소수 초 0·3·6자리가 섞인다', async () => {
    const page = await searchMembers(body())

    expect(page.totalCount).toBe(45)
    expect(page.items).toHaveLength(20)
    const joined = page.items.map((row) => row.joinedAt)
    for (const value of joined) expect(value).toMatch(INSTANT)
    expect(joined.slice(0, 3)).toEqual([
      '2026-10-01T03:00:00Z',
      '2026-09-28T03:00:00.250Z',
      '2026-09-27T03:00:00.250731Z',
    ])
    const times = joined.map((value) => Date.parse(value))
    expect([...times].sort((a, b) => b - a)).toEqual(times)
  })

  it('탈퇴 회원은 목록·검색에서 빠진다(SD-9)', async () => {
    const all = await searchMembers(body({ size: 100 }))
    expect(all.items.map((row) => row.uid)).not.toContain(MOCK_WITHDRAWN_UID)
    const byEmail = await searchMembers(
      body({ by: 'email', q: 'left.user@gmail.com' }),
    )
    expect(byEmail.totalCount).toBe(0)
  })

  it('회원 식별번호가 정식 UUID가 아니면 400이 아니라 0건이다', async () => {
    const page = await searchMembers(body({ by: 'uid', q: '01999a4e' }))
    expect(page.totalCount).toBe(0)
    const found = await searchMembers(
      body({ by: 'uid', q: MOCK_ARIS_UID.toUpperCase() }),
    )
    expect(found.items.map((row) => row.uid)).toEqual([MOCK_ARIS_UID])
  })

  it('마지막 쪽 뒤도 200 — 빈 items와 실제 totalCount', async () => {
    const page = await searchMembers(body({ page: 9 }))
    expect(page.items).toHaveLength(0)
    expect(page.totalCount).toBe(45)
  })

  it.each([
    [{ by: 'name' }, 'by is invalid'],
    [{ q: 'a'.repeat(321) }, 'q is invalid'],
    [{ page: 0 }, 'page is invalid'],
    [{ size: 101 }, 'size is invalid'],
  ])(
    '본문 위반 %j → 400 invalid-request, detail 「%s」',
    async (overrides, detail) => {
      const result = await rawPost(
        '/v1/members/search',
        { ...body(), ...overrides },
        'application/json',
      )
      expect(result.status).toBe(400)
      expect(result.json).toMatchObject({ type: 'invalid-request', detail })
    },
  )

  it('JSON이 아닌 본문은 415 invalid-request', async () => {
    const result = await rawPost(
      '/v1/members/search',
      'by=nickname',
      'text/plain',
    )
    expect(result.status).toBe(415)
    expect(result.json).toMatchObject({ type: 'invalid-request' })
  })
})

describe('상세', () => {
  it('여덟 키를 strict 스키마로 지나고, 기록 시각은 마이크로초까지 온다', async () => {
    const detail = await fetchMemberDetail(MOCK_ARIS_UID)

    expect(Object.keys(detail)).toEqual([
      'uid',
      'nickname',
      'nicknameCode',
      'joinedAt',
      'provider',
      'email',
      'emailVerified',
      'nicknameChanges',
    ])
    expect(detail.nicknameChanges).toHaveLength(2)
    for (const change of detail.nicknameChanges) {
      expect(change.changedAt).toMatch(/\.\d{6}Z$/)
    }
  })

  it('없는 회원·형식이 틀린 uid는 404 member-not-found, 탈퇴는 404 member-withdrawn', async () => {
    const missing = await failure(
      fetchMemberDetail('01990000-0000-7000-8000-999999999999'),
    )
    expect([missing.status, missing.type]).toEqual([404, 'member-not-found'])
    const malformed = await failure(fetchMemberDetail('abc'))
    expect([malformed.status, malformed.type]).toEqual([
      404,
      'member-not-found',
    ])
    const left = await failure(fetchMemberDetail(MOCK_WITHDRAWN_UID))
    expect([left.status, left.type]).toEqual([404, 'member-withdrawn'])
  })
})

describe('닉네임 변경', () => {
  it('성공하면 두 키만 주고, 기록 맨 앞에 마이크로초 시각으로 한 줄이 붙는다', async () => {
    const result = await changeMemberNickname(MOCK_GILDONG_UID, CHANGE)
    expect(result).toStrictEqual({ nickname: '아리스', nicknameCode: '052781' })

    const detail = await fetchMemberDetail(MOCK_GILDONG_UID)
    expect(detail.nicknameChanges[0]).toMatchObject({
      actorName: 'admin-example',
      beforeNickname: '길동01012345678',
      afterNicknameCode: '052781',
      reason: '전화번호 포함',
    })
    expect(detail.nicknameChanges[0].changedAt).toMatch(/\.\d{6}Z$/)
  })

  it('검사 순서 — 본문 위반 → 같은 닉네임 → 형식 → uid 표기 → 없음·탈퇴 → 기대값', async () => {
    const path = `/v1/members/${MOCK_GILDONG_UID}/nickname-changes`
    const cases: [unknown, number, string, string][] = [
      [
        { ...CHANGE, reason: '   ' },
        400,
        'invalid-request',
        'reason is invalid',
      ],
      [
        { ...CHANGE, expectedNicknameCode: '1234' },
        400,
        'invalid-request',
        'expectedNicknameCode is invalid',
      ],
      [
        { ...CHANGE, nickname: '길동01012345678' },
        400,
        'invalid-request',
        'nickname is invalid',
      ],
      [
        { ...CHANGE, nickname: '아리스 왕자' },
        400,
        'nickname-invalid-format',
        'nickname does not match the nickname format',
      ],
      [
        { ...CHANGE, nickname: '1108' },
        400,
        'nickname-invalid-format',
        'nickname does not match the nickname format',
      ],
      [
        { ...CHANGE, expectedNickname: '메오' },
        409,
        'member-nickname-changed',
        'nickname or nickname code differs from the expected',
      ],
    ]
    for (const [payload, status, type, detail] of cases) {
      const result = await rawPost(path, payload, 'application/json')
      expect([result.status, result.json.type, result.json.detail]).toEqual([
        status,
        type,
        detail,
      ])
    }
    const malformed = await rawPost(
      '/v1/members/abc/nickname-changes',
      CHANGE,
      'application/json',
    )
    expect([malformed.status, malformed.json.type]).toEqual([
      404,
      'member-not-found',
    ])
    expect(mockMemberChangeCount()).toBe(0)
  })

  it('같은 요청 두 번째는 409 — 멱등이 아니다', async () => {
    await changeMemberNickname(MOCK_GILDONG_UID, CHANGE)
    const second = await failure(changeMemberNickname(MOCK_GILDONG_UID, CHANGE))
    expect([second.status, second.type]).toEqual([
      409,
      'member-nickname-changed',
    ])
    expect(mockMemberChangeCount()).toBe(1)
  })

  it('식별 코드가 5번 겹치면 아무것도 바꾸지 않고 500 — type 없는 Spring 기본 본문', async () => {
    // 다른 회원 다섯이 「아리스」로 발급 순서의 앞 다섯 코드를 차지하고 있다.
    const holders = [
      ['01990000-0000-7000-8000-000000000003', '052781'],
      ['01990000-0000-7000-8000-000000000004', '663920'],
      ['01990000-0000-7000-8000-000000000005', '118405'],
      ['01990000-0000-7000-8000-000000000007', '940263'],
      ['01990000-0000-7000-8000-000000000008', '307518'],
    ]
    for (const [uid, code] of holders)
      setMockMemberNickname(uid, '아리스', code)

    const error = await failure(changeMemberNickname(MOCK_GILDONG_UID, CHANGE))

    expect(error.status).toBe(500)
    expect(error.type).toBeNull()
    expect(mockMemberChangeCount()).toBe(0)
    expect(mockMemberNickname(MOCK_GILDONG_UID)).toEqual({
      nickname: '길동01012345678',
      nicknameCode: '507311',
    })
  })
})
