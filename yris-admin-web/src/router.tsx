import { createRouter } from '@tanstack/react-router'
import { routeTree } from './routeTree.gen'
import { queryClient } from './lib/query-client'
import type { PolicySlug } from './schemas/policies'

export const router = createRouter({
  routeTree,
  // 라우트 로더에서 prefetch 할 수 있도록 QueryClient를 컨텍스트로 주입한다.
  context: { queryClient },
  defaultPreload: 'intent',
  scrollRestoration: true,
})

// 라우터 인스턴스 타입을 전역에 등록해 `Link`, `useParams` 등이 타입 안전해진다.
declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
  interface HistoryState {
    /**
     * 없는 문의로 들어와 목록으로 되돌아왔다는 표시 — 목록이 그 사실을 한 번 알린다.
     *
     * 주소에 싣지 않는 이유는 새로고침에 남지 않아야 해서다. 이미 목록에 서 있는 사람에게
     * 「찾을 수 없습니다」가 계속 붙어 있으면 그 문장이 지금 화면을 설명하는 말로 읽힌다.
     */
    inquiryNotFound?: boolean
    /** 서버가 조건을 거절해 필터를 통째로 풀었다는 표시 — 같은 이유로 주소에 싣지 않는다. */
    inquiryFilterReset?: boolean
    /** 없는(지워진) 같이보기 작품으로 들어와 목록으로 되돌아왔다는 표시(SPEC-FDH-230-web §3.1). */
    cowatchTitleNotFound?: boolean
    /** 같이보기 작품을 지우고 목록으로 왔다는 표시 — 지운 작품 이름을 싣는다(「{이름}을(를) 지웠다」). */
    cowatchTitleDeleted?: string
    /**
     * 같이보기 작품을 막 추가해 작품 화면으로 왔다는 표시 — 작품 화면이 읽고 지운 뒤 TMDB 배경 첫
     * 장으로 기본 포스터 두 장을 한 번 만든다(SPEC-FDH-230-web §3.5, SD-34). 주소에 싣지 않아
     * 새로고침·단계 이동·목록에서 들어온 작품 화면은 다시 만들지 않는다.
     */
    cowatchAutoPoster?: boolean
    /**
     * 가이드 작품을 막 등록해 설정 편집 화면으로 왔다는 표시 — 편집 화면이 읽고 지운 뒤 TMDB 포스터
     * 첫 장으로 기본 커버를 한 번 만든다(SPEC-FDH-135-form 기본 커버, SD-4). 같은 이유로 주소에
     * 싣지 않는다.
     */
    animeAutoCover?: boolean
    /**
     * 작품 등록은 됐는데 제목 저장이 실패해 편집 화면으로 왔다는 표시 — 못 저장한 제목을 싣는다.
     * 편집 화면이 이 값으로 칸을 채워 저장이 켜진 채 열고 실패 안내를 한 번 보인다(SPEC-FDH-135-form §2).
     */
    animeUnsavedTitles?: { ko: string; en: string }
    /** 없는 정책 버전으로 들어와 목록으로 되돌아왔다는 표시(SPEC-FDH-289-admin-fe §3.1). */
    policyVersionNotFound?: boolean
    /** 정책 버전을 시행하고 목록으로 왔다는 표시 — 목록이 시행 완료 배너를 한 번 보인다(§3.1). */
    policyPublished?: { slug: PolicySlug; version: number }
  }
}
