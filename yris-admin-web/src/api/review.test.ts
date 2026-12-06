import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { server } from '@/mocks/server'
import { ApiError } from '@/lib/fetch-client'
import {
  enqueueCommand,
  fetchReviewViews,
  fetchViewDetail,
  fetchViewVersions,
  promoteViews,
} from './review'

beforeEach(() => {
  resetReviewMocks()
})

describe('fetchReviewViews', () => {
  it('경계를 생략하면 서버가 최대 경계의 행을 준다', async () => {
    const page = await fetchReviewViews('12', {
      lang: 'ko',
      unreviewedOnly: false,
    })

    expect(page.maxBoundary).toBe(12)
    expect(page.items.length).toBeGreaterThan(0)
  })

  it('서버 오류면 공용 래퍼의 ApiError로 throw 한다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/views',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    // 오류 종류를 못 박는 것은 이 조회가 공용 래퍼를 지난다는 증거다 — 직접 `fetch`로
    // 돌아가면 `credentials: 'include'`와 401 세션 종료가 함께 빠진다.
    await expect(
      fetchReviewViews('12', { lang: 'ko', unreviewedOnly: false }),
    ).rejects.toMatchObject({ name: 'ApiError', status: 500 })
  })
})

describe('fetchViewDetail', () => {
  it('판정 재료를 한 호출로 받는다 — 카드 지목도 동봉이다', async () => {
    const detail = await fetchViewDetail('12:12:ko:episode-summary')

    expect(detail.status).toBe('validated')
    // 요약 카드 3장 — 계약은 배열 항목에만 지목 행을 내므로 리드 문장 행은 없다.
    expect(detail.cardTargets).toHaveLength(3)
  })
})

describe('fetchViewVersions', () => {
  it('판 목록은 본문 없이 판 메타만 준다', async () => {
    const versions = await fetchViewVersions('12:12:ko:episode-summary')

    expect(versions.items.map((item) => item.version)).toStrictEqual([6, 5, 4])
    expect(versions.items[0]).not.toHaveProperty('payload')
  })
})

describe('promoteViews', () => {
  it('전이 조건을 어기면 409를 슬러그와 함께 던진다', async () => {
    // 격리된 뷰는 승인 대상이 아니다.
    await expect(
      promoteViews(['12:12:ko:ability-table'], 'approved'),
    ).rejects.toBeInstanceOf(ApiError)

    await promoteViews(['12:12:ko:ability-table'], 'approved').catch(
      (error: ApiError) => {
        expect(error.status).toBe(409)
        expect(error.type).toBe('transition-conflict')
      },
    )
  })
})

describe('enqueueCommand', () => {
  it('값 교정은 뷰 자리와 고칠 값만 싣는다', async () => {
    const response = await enqueueCommand({
      commandType: 'delta_correct',
      targetKey: { viewKey: '12:12:ko:episode-summary' },
      reason: '좌표 서술 오류',
      correction: {
        viewPath: 'summaryBase.1',
        correctedFields: { title: '되찾은 좌표' },
      },
    })

    expect(response.commandId).toBe('cmd-new-1')
  })
})
