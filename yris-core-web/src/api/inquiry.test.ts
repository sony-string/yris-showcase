import { afterEach, describe, expect, it } from 'vitest'
import { server } from '@/mocks/server'
import { inquiryCategories } from '@/mocks/handlers'
import { useAuthStore } from '@/stores/auth-store'
import {
  fetchInquiryCategories,
  fetchInquiryForm,
  inquiryCategoriesQueryOptions,
  inquiryFormQueryOptions,
  submitInquiry,
} from '@/api/inquiry'
import { isApiError } from '@/lib/api-client'
import { ERROR_TYPES } from '@/schemas/problem-detail'

/**
 * 문의 계약의 소비부 — 경로 조립·인증 부착·목 응답의 스키마 정합.
 *
 * 이 파일이 지키는 것은 회원·비회원이 **다른 엔드포인트**라는 사실이다. 목록·폼·접수 세 쌍이
 * 각각 갈리므로, 한 쌍만 맞고 나머지가 틀린 상태는 화면 테스트에서 "그냥 안 되는" 모습으로만
 * 드러난다. 여기서 경로와 헤더를 직접 본다.
 *
 * 목 응답이 스키마를 통과하는지도 함께 본다 — fetch 함수가 parse를 거치므로 목이 실물보다
 * 좁거나 넓으면 이 파일이 먼저 빨개진다. 목 위에서 도는 화면 테스트가 헛돌지 않게 하는 그물이다.
 */

/** 나간 요청을 그대로 본다 — 응답은 기본 목이 주고, 관찰만 얹는다. */
function captureRequests() {
  const requests: Request[] = []
  server.events.on('request:start', ({ request }) => requests.push(request))
  return requests
}

afterEach(() => {
  // 관찰자는 핸들러와 달리 `resetHandlers()`가 걷지 않는다 — 남으면 다음 테스트의 요청까지 샌다.
  server.events.removeAllListeners()
})

describe('fetchInquiryCategories', () => {
  it('회원 경로는 인증 목록 엔드포인트를 부르고 토큰을 싣는다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    const requests = captureRequests()

    const result = await fetchInquiryCategories('ko', 'member')

    expect(new URL(requests[0].url).pathname).toBe('/v1/inquiry-categories')
    expect(requests[0].headers.get('Authorization')).toBe(
      'Bearer test-access-token',
    )
    expect(result.categories).toHaveLength(inquiryCategories.length)
  })

  it('비회원 경로는 비회원 엔드포인트를 무인증으로 부른다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    const requests = captureRequests()

    await fetchInquiryCategories('en', 'visitor')

    const url = new URL(requests[0].url)
    expect(url.pathname).toBe('/v1/visitors/inquiry-categories')
    expect(url.searchParams.get('lang')).toBe('en')
    expect(requests[0].headers.get('Authorization')).toBeNull()
  })

  // 두 경로가 같은 목록을 본다 — 창구가 전부 열려 있어 가릴 것이 없다.
  it('비회원 목록도 회원 목록과 같은 창구를 같은 순서로 싣는다', async () => {
    const { categories } = await fetchInquiryCategories('ko', 'visitor')

    expect(categories.map((category) => category.slug)).toEqual(
      inquiryCategories.map((category) => category.slug),
    )
  })
})

describe('fetchInquiryForm', () => {
  it('폼 정의는 카테고리 경로 아래 form 세그먼트다', async () => {
    const requests = captureRequests()

    const form = await fetchInquiryForm('ko', 'visitor', 'partnership')

    expect(new URL(requests[0].url).pathname).toBe(
      '/v1/visitors/inquiry-categories/partnership/form',
    )
    expect(form.slug).toBe('partnership')
  })

  // 비회원 폼에만 회신 이메일이 붙고, 그 필수 여부는 카테고리가 정한다.
  it('비회원 폼은 회신 이메일 필드를 카테고리 설정대로 덧붙인다', async () => {
    const partnership = await fetchInquiryForm('ko', 'visitor', 'partnership')
    const other = await fetchInquiryForm('ko', 'visitor', 'other')
    useAuthStore.getState().setAccessToken('test-access-token')
    const member = await fetchInquiryForm('ko', 'member', 'other')

    expect(
      partnership.fields.find((field) => field.name === 'replyEmail')?.required,
    ).toBe(true)
    expect(
      other.fields.find((field) => field.name === 'replyEmail')?.required,
    ).toBe(false)
    expect(member.fields.map((field) => field.name)).not.toContain('replyEmail')
  })

  // 창구가 전부 열려 있어 404 는 「없는 창구」 하나뿐이다.
  it('없는 창구의 폼은 404다', async () => {
    await expect(
      fetchInquiryForm('ko', 'visitor', 'made-up-slug'),
    ).rejects.toSatisfy(
      (error: unknown) =>
        isApiError(error) && error.type === ERROR_TYPES.inquiryCategoryNotFound,
    )
  })
})

describe('submitInquiry', () => {
  it('회원 접수는 인증 경로로 나가고 본문 없는 성공을 돌려준다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    const requests = captureRequests()

    // 접수 번호를 받지 않는다 — 받아도 쓸 곳이 없고, 본문이 없어야 접수된 응답과 접수되지 않은
    // 응답이 같아진다.
    await expect(
      submitInquiry('member', 'bug-report', {
        content: '버튼이 눌리지 않아요',
        extra: '',
      }),
    ).resolves.toBeUndefined()

    expect(new URL(requests[0].url).pathname).toBe('/v1/inquiries/bug-report')
  })

  it('비회원 접수는 비회원 경로로 나간다', async () => {
    const requests = captureRequests()

    await submitInquiry('visitor', 'other', {
      content: '안녕하세요',
      extra: '',
    })

    expect(new URL(requests[0].url).pathname).toBe(
      '/v1/visitors/inquiries/other',
    )
  })

  // 서버는 함정에 걸린 요청에도 접수된 것과 같은 응답을 돌려준다 — 거절을 알려 주면 그 응답이 곧
  // 「어느 칸이 함정인가」를 가리킨다. 목이 400 을 내면 그 계약이 목 위에서 뒤집힌다.
  it('허니팟에 값이 있어도 목은 서버처럼 접수 응답을 돌려준다', async () => {
    await expect(
      submitInquiry('visitor', 'other', { content: '봇', extra: '봇이 채움' }),
    ).resolves.toBeUndefined()
  })

  // 칸이 아예 없는 것은 함정이 아니라 폼 정의와 다른 본문이다.
  it('허니팟 칸 자체가 없으면 목도 서버와 같은 400이다', async () => {
    await expect(
      submitInquiry('visitor', 'other', { content: '본문' }),
    ).rejects.toSatisfy(
      (error: unknown) =>
        isApiError(error) && error.type === ERROR_TYPES.invalidRequest,
    )
  })
})

describe('조회 키', () => {
  // `lang`이 첫 가변 세그먼트라 언어 전환이 prefix 하나로 무효화된다. `scope`는 그 뒤다 —
  // 로그인 전후의 응답이 섞이지 않는다.
  it('언어가 첫 세그먼트, 인증 스코프가 그다음이다', () => {
    expect(inquiryCategoriesQueryOptions('ko', 'member').queryKey).toEqual([
      'inquiry-categories',
      'ko',
      'member',
    ])
    expect(
      inquiryFormQueryOptions('en', 'visitor', 'partnership').queryKey,
    ).toEqual(['inquiry-form', 'en', 'visitor', 'partnership'])
  })
})
