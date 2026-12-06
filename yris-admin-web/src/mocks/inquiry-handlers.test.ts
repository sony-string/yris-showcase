import { beforeEach, describe, expect, it } from 'vitest'
import {
  changeInquiryStatus,
  fetchInquiryCategories,
  fetchInquiryDetail,
  fetchInquiryPage,
  INQUIRY_PAGE_SIZE,
} from '@/api/inquiries'
import { ApiError } from '@/lib/fetch-client'
import { resetInquiryMocks } from '@/mocks/inquiry-handlers'

/**
 * 목 응답이 계약 스키마를 지나는가 — 네 핸들러 모두.
 *
 * `fetch*`가 `schema.parse`를 거치므로 이 파일이 빨개지는 것은 목이 실서버 계약보다 좁거나
 * 넓다는 뜻이다. 목 위에서 도는 화면 테스트 전부가 이 그물에 기대고 있다.
 *
 * 필터·쪽 나누기·전이표까지 함께 보는 것은 **목이 그 규칙을 실제로 흉내 내야** 화면 테스트가
 * 헛돌지 않기 때문이다 — 무엇을 물어도 같은 목록을 주는 목 위에서는 필터가 검증되지 않는다.
 */

beforeEach(() => {
  resetInquiryMocks()
})

describe('목록', () => {
  it('첫 쪽은 쪽 크기만큼 담고 전체 건수를 함께 준다', async () => {
    const page = await fetchInquiryPage({ page: 1 })

    expect(page.items).toHaveLength(INQUIRY_PAGE_SIZE)
    expect(page.page).toBe(1)
    expect(page.size).toBe(INQUIRY_PAGE_SIZE)
    expect(page.totalCount).toBeGreaterThan(INQUIRY_PAGE_SIZE)
  })

  it('범위 밖 쪽도 200이고 빈 목록이다 — 화면이 전체 건수로 쪽을 다시 그린다', async () => {
    const page = await fetchInquiryPage({ page: 99 })

    expect(page.items).toHaveLength(0)
    expect(page.totalCount).toBeGreaterThan(0)
  })

  it('카테고리·상태 필터가 실제로 걸린다', async () => {
    const reports = await fetchInquiryPage({
      page: 1,
      category: 'guide-error-report',
    })
    expect(reports.items.map((row) => row.category)).toEqual([
      'guide-error-report',
      'guide-error-report',
    ])

    const inProgress = await fetchInquiryPage({
      page: 1,
      status: 'in-progress',
    })
    expect(inProgress.items.every((row) => row.status === 'in-progress')).toBe(
      true,
    )
  })

  // 어휘 밖 값을 빈 결과로 흘리면 오타가 「문의 없음」으로 보인다 — 서버와 같이 400이다.
  it('어휘 밖 필터는 400 invalid-query 다', async () => {
    await expect(
      fetchInquiryPage({ page: 1, category: 'made-up' }),
    ).rejects.toSatisfy(
      (error: unknown) =>
        error instanceof ApiError && error.type === 'invalid-query',
    )
  })

  it('제출자 필터는 그 회원의 문의만 남긴다', async () => {
    const page = await fetchInquiryPage({
      page: 1,
      submitterUid: '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
    })

    expect(page.totalCount).toBe(3)
    expect(
      page.items.every(
        (row) => row.submitter.uid === '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
      ),
    ).toBe(true)
  })
})

describe('상세', () => {
  it('목록 필드에 본문과 처리 기록을 더한 형태다', async () => {
    const detail = await fetchInquiryDetail(1042)

    expect(detail.id).toBe(1042)
    expect(detail.content).not.toBeNull()
    expect(detail.report?.animeId).toBe(501)
  })

  it('없는 문의는 404 inquiry-not-found 다', async () => {
    await expect(fetchInquiryDetail(999999)).rejects.toSatisfy(
      (error: unknown) =>
        error instanceof ApiError && error.type === 'inquiry-not-found',
    )
  })
})

describe('상태 전환', () => {
  it('접수를 처리중으로 바꾸면 담당자가 기록된다', async () => {
    const detail = await changeInquiryStatus(1042, {
      status: 'in-progress',
      note: null,
    })

    expect(detail.status).toBe('in-progress')
    expect(detail.assigneeAdminId).toBe('admin-example')
    expect(detail.inProgressAt).not.toBeNull()
  })

  it('담당자 본인은 종결하고 메모가 남는다', async () => {
    await changeInquiryStatus(1042, { status: 'in-progress', note: null })

    const detail = await changeInquiryStatus(1042, {
      status: 'completed',
      note: '메일로 회신함',
    })

    expect(detail.status).toBe('completed')
    expect(detail.closingNote).toBe('메일로 회신함')
    expect(detail.closedAt).not.toBeNull()
  })

  // 남이 잡고 있는 문의는 종결할 수 없다 — 화면은 409를 받아 최신 상태를 다시 받는다.
  it('담당자가 아니면 409 inquiry-status-conflict 다', async () => {
    await expect(
      changeInquiryStatus(1040, { status: 'completed', note: null }),
    ).rejects.toSatisfy(
      (error: unknown) =>
        error instanceof ApiError && error.type === 'inquiry-status-conflict',
    )
  })

  it('종결된 문의는 더 바뀌지 않는다', async () => {
    await expect(
      changeInquiryStatus(1038, { status: 'in-progress', note: null }),
    ).rejects.toSatisfy(
      (error: unknown) =>
        error instanceof ApiError && error.type === 'inquiry-status-conflict',
    )
  })
})

describe('카테고리', () => {
  it('숨긴 카테고리도 실리고 그 사실을 값으로 알려 준다', async () => {
    const { items } = await fetchInquiryCategories()

    expect(items.length).toBeGreaterThan(0)
    expect(items.some((row) => row.hidden)).toBe(true)
  })
})
