import { beforeEach, describe, expect, it } from 'vitest'
import { changeMemberNickname } from '@/api/members'
import {
  confirmNicknameReview,
  fetchNicknameReviews,
} from '@/api/nickname-reviews'
import { ApiError } from '@/lib/fetch-client'
import {
  MOCK_ARIS_UID,
  MOCK_GILDONG_UID,
  resetMemberMocks,
  withdrawMockMember,
} from '@/mocks/member-handlers'
import {
  MOCK_SHADOW_UID,
  mockNicknameReviewVia,
  rejudgeMockNickname,
  resetNicknameReviewMocks,
} from '@/mocks/nickname-review-handlers'
import { createMockSession, setMockSession } from '@/mocks/session-state'
import type { NicknameReviewQuery } from '@/schemas/nickname-reviews'

/**
 * 닉네임 검토 목이 계약을 지나는가.
 *
 * `api/nickname-reviews.ts`가 응답을 strict 스키마로 `parse`하므로, 이 파일이 빨개지는 것은 목이 계약보다
 * 좁거나 넓다는 뜻이다. 목 위에서 도는 화면 테스트 전부가 이 그물에 기댄다.
 */

beforeEach(() => {
  resetMemberMocks()
  resetNicknameReviewMocks()
  setMockSession(createMockSession('admin-example'))
})

const BASE = 'http://localhost:3000'

function query(
  overrides: Partial<NicknameReviewQuery> = {},
): NicknameReviewQuery {
  return { status: 'UNREVIEWED', page: 1, size: 20, ...overrides }
}

async function rawGet(search: string) {
  const response = await fetch(`${BASE}/v1/nickname-reviews${search}`)
  return { status: response.status, json: await response.json() }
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

/** 실서버 `Instant` 직렬화 꼴 — 마이크로초 6자리. */
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}Z$/

describe('목록', () => {
  it('미확인 10건을 최고 점수 내림차순 → 판정 시각 내림차순으로 주고, 열네 키가 strict 스키마를 지난다', async () => {
    const page = await fetchNicknameReviews(query())

    expect(page).toMatchObject({ page: 1, size: 20, totalCount: 10 })
    expect(Object.keys(page.items[0])).toEqual([
      'uid',
      'nickname',
      'nicknameCode',
      'judgedNickname',
      'inappropriate',
      'political',
      'impersonation',
      'maxScore',
      'thresholds',
      'judgedAt',
      'status',
      'reviewedAt',
      'reviewedBy',
      'reviewedVia',
    ])
    const scores = page.items.map((row) => row.maxScore)
    expect([...scores].sort((a, b) => b - a)).toEqual(scores)
    for (const row of page.items) {
      expect(row.status).toBe('UNREVIEWED')
      expect(row.maxScore).toBe(
        Math.max(row.inappropriate, row.political, row.impersonation),
      )
      expect(row.judgedAt).toMatch(INSTANT)
      expect(row).toMatchObject({
        reviewedAt: null,
        reviewedBy: null,
        reviewedVia: null,
      })
    }
    // 판정 당시 기준값은 질문마다 실린다 — 길동01012345678만 사칭 0.20이고 나머지는 셋 다 0.70이다.
    for (const row of page.items) {
      expect(Object.keys(row.thresholds)).toEqual([
        'inappropriate',
        'political',
        'impersonation',
      ])
      expect(row.thresholds).toEqual(
        row.uid === MOCK_GILDONG_UID
          ? { inappropriate: 0.7, political: 0.7, impersonation: 0.2 }
          : { inappropriate: 0.7, political: 0.7, impersonation: 0.7 },
      )
    }
    // 최고 점수가 같으면 판정이 최근인 쪽이 앞이다.
    const tied = page.items.filter((row) => row.maxScore === 0.31)
    expect(tied.map((row) => row.nickname)).toEqual(['초코우유', '감자튀김'])
    expect(Date.parse(tied[0].judgedAt)).toBeGreaterThan(
      Date.parse(tied[1].judgedAt),
    )
  })

  it('확인됨은 확인 기록을, 전체는 둘을 합쳐 준다 · 쪽 나누기와 마지막 쪽 뒤 200', async () => {
    const reviewed = await fetchNicknameReviews(query({ status: 'REVIEWED' }))
    expect(reviewed.items.map((row) => row.nickname)).toEqual([
      '아리스',
      'Lumi',
      'pixelcat',
    ])
    for (const row of reviewed.items) {
      expect(row.status).toBe('REVIEWED')
      expect(row.reviewedAt).toMatch(INSTANT)
      expect(row.reviewedBy).not.toBeNull()
      expect(row.reviewedVia).not.toBeNull()
    }

    const all = await fetchNicknameReviews(query({ status: 'ALL', size: 5 }))
    expect(all).toMatchObject({ page: 1, size: 5, totalCount: 13 })
    expect(all.items).toHaveLength(5)

    const beyond = await fetchNicknameReviews(query({ page: 9 }))
    expect(beyond).toMatchObject({ items: [], totalCount: 10 })
  })

  it('판정 뒤 어드민이 바꾼 회원은 지금 닉네임 · 판정 닉네임이 갈리고 「닉네임 변경」으로 확인됨이다', async () => {
    const reviewed = await fetchNicknameReviews(query({ status: 'REVIEWED' }))
    const aris = reviewed.items.find((row) => row.uid === MOCK_ARIS_UID)

    expect(aris).toMatchObject({
      nickname: '아리스',
      nicknameCode: '184233',
      judgedNickname: '아리스01098765432',
      reviewedBy: 'admin-example',
      reviewedVia: 'NICKNAME_CHANGE',
    })
  })

  it('회원 상세에서 어드민이 닉네임을 바꾸면 그 판정은 다시 매기지 않고 확인됨(닉네임 변경)이 된다', async () => {
    await changeMemberNickname(MOCK_GILDONG_UID, {
      nickname: '홍길동',
      reason: '전화번호 포함',
      expectedNickname: '길동01012345678',
      expectedNicknameCode: '507311',
    })

    const unreviewed = await fetchNicknameReviews(query())
    expect(unreviewed.items.map((row) => row.uid)).not.toContain(
      MOCK_GILDONG_UID,
    )
    const reviewed = await fetchNicknameReviews(query({ status: 'REVIEWED' }))
    expect(
      reviewed.items.find((row) => row.uid === MOCK_GILDONG_UID),
    ).toMatchObject({
      nickname: '홍길동',
      nicknameCode: '052781',
      judgedNickname: '길동01012345678',
      inappropriate: 0.4127,
      reviewedBy: 'admin-example',
      reviewedVia: 'NICKNAME_CHANGE',
    })
  })

  it('탈퇴한 회원의 판정은 목록에서 빠진다', async () => {
    withdrawMockMember(MOCK_SHADOW_UID)
    const page = await fetchNicknameReviews(query({ status: 'ALL' }))
    expect(page.totalCount).toBe(12)
    expect(page.items.map((row) => row.uid)).not.toContain(MOCK_SHADOW_UID)
  })

  it.each([
    ['?status=DONE&page=1&size=20', 'status is invalid'],
    // 대문자만 받는다.
    ['?status=unreviewed&page=1&size=20', 'status is invalid'],
    ['?status=ALL&page=0&size=20', 'page is invalid'],
    ['?status=ALL&page=a&size=20', 'page is invalid'],
    ['?status=ALL&page=1&size=101', 'size is invalid'],
  ])(
    '질의 위반 %s → 400 invalid-query, detail 「%s」',
    async (search, detail) => {
      const result = await rawGet(search)
      expect(result.status).toBe(400)
      expect(result.json).toMatchObject({ type: 'invalid-query', detail })
    },
  )

  it('질의를 비우면 미확인 · 1쪽 · 20건씩이다', async () => {
    const result = await rawGet('')
    expect(result.status).toBe(200)
    expect(result.json).toMatchObject({ page: 1, size: 20, totalCount: 10 })
  })
})

describe('문제없음 확인', () => {
  it('확인하면 그 행이 세션 계정 · 지금 시각 · CONFIRM으로 확인됨이 되어 돌아온다', async () => {
    const row = await confirmNicknameReview(MOCK_SHADOW_UID, {
      judgedNickname: 'Phantom',
    })

    expect(row).toMatchObject({
      uid: MOCK_SHADOW_UID,
      nickname: 'Phantom',
      judgedNickname: 'Phantom',
      status: 'REVIEWED',
      reviewedBy: 'admin-example',
      reviewedVia: 'CONFIRM',
    })
    expect(row.reviewedAt).toMatch(INSTANT)
    expect(mockNicknameReviewVia(MOCK_SHADOW_UID)).toBe('CONFIRM')
    const unreviewed = await fetchNicknameReviews(query())
    expect(unreviewed.totalCount).toBe(9)
  })

  it('이미 확인됨이면 같은 행을 그대로 준다(멱등) — 처음 확인 기록이 남는다', async () => {
    const first = await confirmNicknameReview(MOCK_SHADOW_UID, {
      judgedNickname: 'Phantom',
    })
    setMockSession(createMockSession('admin-example2'))
    const again = await confirmNicknameReview(MOCK_SHADOW_UID, {
      judgedNickname: 'Phantom',
    })
    expect(again).toEqual(first)

    // 어드민 변경으로 확인된 행도 같다.
    const aris = await confirmNicknameReview(MOCK_ARIS_UID, {
      judgedNickname: '아리스01098765432',
    })
    expect(aris).toMatchObject({
      status: 'REVIEWED',
      reviewedVia: 'NICKNAME_CHANGE',
    })
  })

  it('회원이 바꿔 다시 판정됐으면 예전 판정 닉네임으로는 409 nickname-review-stale이다', async () => {
    rejudgeMockNickname(MOCK_SHADOW_UID, 'PhantomKing', [0.02, 0.01, 0.61])

    const error = await failure(
      confirmNicknameReview(MOCK_SHADOW_UID, { judgedNickname: 'Phantom' }),
    )
    expect(error.status).toBe(409)
    expect(error.type).toBe('nickname-review-stale')
    expect(mockNicknameReviewVia(MOCK_SHADOW_UID)).toBeNull()

    const fresh = await confirmNicknameReview(MOCK_SHADOW_UID, {
      judgedNickname: 'PhantomKing',
    })
    expect(fresh).toMatchObject({ nickname: 'PhantomKing', status: 'REVIEWED' })
  })

  it('없는 회원 · 탈퇴한 회원은 404 nickname-review-not-found다', async () => {
    const unknown = await failure(
      confirmNicknameReview('01990000-0000-7000-8000-999999999999', {
        judgedNickname: 'x',
      }),
    )
    expect(unknown.status).toBe(404)
    expect(unknown.type).toBe('nickname-review-not-found')

    withdrawMockMember(MOCK_SHADOW_UID)
    const withdrawn = await failure(
      confirmNicknameReview(MOCK_SHADOW_UID, { judgedNickname: 'Phantom' }),
    )
    expect(withdrawn.type).toBe('nickname-review-not-found')
  })

  it('본문 위반은 400 invalid-request · JSON이 아니면 415', async () => {
    const path = `/v1/nickname-reviews/${MOCK_SHADOW_UID}/confirm`
    const empty = await rawPost(
      path,
      { judgedNickname: ' ' },
      'application/json',
    )
    expect(empty.status).toBe(400)
    expect(empty.json).toMatchObject({
      type: 'invalid-request',
      detail: 'judgedNickname is invalid',
    })
    const text = await rawPost(path, 'judgedNickname=Phantom', 'text/plain')
    expect(text.status).toBe(415)
    expect(text.json).toMatchObject({ type: 'invalid-request' })
  })
})
