import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { createTestQueryClient } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import { fetchMainPage, mainPageQueryOptions } from '@/api/main-page'

/**
 * 부트스트랩 계약의 FE 소비부 — fetch 함수와 queryOptions.
 *
 * 목킹은 네트워크 레벨(MSW)에서만 한다 — "실제 코드 경로(fetch → Zod parse → Query 캐시)가
 * 전부 실행되므로 통합 테스트가 계약 검증을 겸한다"는 것이 이 규칙의 이유다. `fetch`·`queryFn`을
 * `vi.mock` 하면 그 경로가 통째로 사라진다.
 */

describe('fetchMainPage', () => {
  // 서버가 언어를 해소하는 유일한 입력이 `?lang=`이고, 그 값이 캐시 키에도 실린다
  // ("언어가 queryKey에 담겨 캐시 분리·refetch가 자동 성립"). 헤더로 보내면 둘이 어긋나므로
  // 요청 URL을 직접 붙잡아 확인한다.
  it('요청 언어를 lang 쿼리로 실어 보낸다', async () => {
    let requestedUrl = ''
    server.use(
      http.get('*/v1/main', ({ request }) => {
        requestedUrl = request.url
        return HttpResponse.json({
          guideSections: [],
          recentlyViewedGuides: [],
        })
      }),
    )

    await fetchMainPage('en')

    expect(new URL(requestedUrl).searchParams.get('lang')).toBe('en')
    expect(new URL(requestedUrl).pathname).toBe('/v1/main')
  })

  // 5xx를 삼키고 빈 응답을 돌려주면 메인이 "게시 섹션 0"과 구분되지 않는다 —
  // 전자는 오류 화면, 후자는 정상 빈 화면이라 화면 결과가 정반대다.
  it('서버 오류면 throw 한다', async () => {
    server.use(
      http.get('*/v1/main', () => new HttpResponse(null, { status: 500 })),
    )

    await expect(fetchMainPage('ko')).rejects.toThrow()
  })

  // 네트워크 경계에서 `schema.parse()`를 실제로 통과하는지 본다 — "백엔드가 스펙과 다르게 주면
  // 조용히 깨지는 대신 즉시 throw"가 이 경계의 존재 이유다. 파싱을 건너뛰면 계약 위반이 화면
  // 깊숙한 곳에서 undefined로 터진다.
  it('required 필드가 빠진 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/main', () =>
        HttpResponse.json({
          guideSections: [
            { title: '제목만 있는 섹션', displayOrder: 0, itemCount: 1 },
          ],
          recentlyViewedGuides: [],
        }),
      ),
    )

    await expect(fetchMainPage('ko')).rejects.toThrow()
  })

  // 공용 핸들러의 기본 응답(비로그인)이 계약대로 빈 배열인지 — 이 목을 FDH-101이 그대로
  // 소비하므로 여기서 형태가 어긋나면 그쪽 슬라이스가 잘못된 전제 위에 선다.
  it('비로그인 응답의 빈 이어보기를 그대로 돌려준다', async () => {
    const parsed = await fetchMainPage('ko')

    expect(parsed.recentlyViewedGuides).toStrictEqual([])
  })

  // 부트스트랩은 optional 인증이다 — 토큰을 안 실으면 로그인 사용자에게도 이어보기가 항상
  // 비어 온다. 그러면 auth 확정을 기다리는 게이트 자체가 무의미해진다.
  // 토큰 주입은 FDH-105 `api-client`가 흡수할 몫이라 여기선 최소로만 한다.
  it('로그인 상태면 Authorization 헤더를 실어 이어보기를 받는다', async () => {
    useAuthStore.getState().setAccessToken('test-access-token')
    let authorization: string | null = null
    server.use(
      http.get('*/v1/main', ({ request }) => {
        authorization = request.headers.get('Authorization')
        return HttpResponse.json({
          guideSections: [],
          recentlyViewedGuides: [],
        })
      }),
    )

    await fetchMainPage('ko')

    expect(authorization).toBe('Bearer test-access-token')
  })

  // 위 케이스의 반대편 — 토큰이 없는데 `Bearer null` 같은 헤더를 붙이면 서버가 401을 낼 수 있다.
  // optional 인증의 "없으면 아예 안 보낸다"를 고정한다.
  it('비로그인 상태면 Authorization 헤더를 싣지 않는다', async () => {
    useAuthStore.getState().clear()
    let hasAuthorization = true
    server.use(
      http.get('*/v1/main', ({ request }) => {
        hasAuthorization = request.headers.has('Authorization')
        return HttpResponse.json({
          guideSections: [],
          recentlyViewedGuides: [],
        })
      }),
    )

    await fetchMainPage('ko')

    expect(hasAuthorization).toBe(false)
  })
})

describe('mainPageQueryOptions', () => {
  // "엔드포인트는 `/v1/main`이지만 캐시 키는 FE 파일명과 정합해 `main-page`로 둔다(URL·캐시 키는
  // 다른 레이어라 무해)."
  // `lang`이 첫 가변 세그먼트인 것이 아래 무효화 케이스의 전제다.
  it('언어를 첫 가변 세그먼트로 둔 queryKey를 쓴다', () => {
    expect(mainPageQueryOptions('ko').queryKey).toStrictEqual([
      'main-page',
      'ko',
    ])
  })

  // "TanStack Query의 prefix 매칭은 위치 기반이라, `lang`을 꼬리로 밀면 언어 스코프만
  // 무효화·제거하는 연산이 불가능해진다." 그러면 `?lang=` 쿼리를 택한 근거("언어가 queryKey에
  // 잡혀 전환이 실수 여지 없이 성립")가 깨지고, 언어를 바꿔도 이전 언어 본문이 화면에 남는다.
  it('언어 스코프 무효화가 prefix 매칭으로 성립한다', async () => {
    const queryClient = createTestQueryClient()
    await queryClient.ensureQueryData(mainPageQueryOptions('ko'))
    await queryClient.ensureQueryData(mainPageQueryOptions('en'))

    queryClient.removeQueries({ queryKey: ['main-page', 'ko'] })

    expect(queryClient.getQueryData(['main-page', 'ko'])).toBeUndefined()
    expect(queryClient.getQueryData(['main-page', 'en'])).toBeDefined()
  })

  // 위 케이스만으로는 **prefix 매칭인지 정확 일치인지 구별되지 않는다** — 키가 2단이라
  // `['main-page', 'ko']`가 곧 전체 키다. 접두 하나만 준 제거가 두 언어를 함께 지우는지까지
  // 봐야 "위치 기반 prefix"라는 이름값을 한다. 캐시 전체를 비우는 연산의 근거이기도 하다.
  it('키 접두만 준 제거가 모든 언어를 함께 지운다', async () => {
    const queryClient = createTestQueryClient()
    await queryClient.ensureQueryData(mainPageQueryOptions('ko'))
    await queryClient.ensureQueryData(mainPageQueryOptions('en'))

    queryClient.removeQueries({ queryKey: ['main-page'] })

    expect(queryClient.getQueryData(['main-page', 'ko'])).toBeUndefined()
    expect(queryClient.getQueryData(['main-page', 'en'])).toBeUndefined()
  })
})
