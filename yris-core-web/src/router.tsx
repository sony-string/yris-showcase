import { createRouter } from '@tanstack/react-router'
import { routeTree } from './routeTree.gen'
import { queryClient } from './lib/query-client'
import { RoutePendingIndicator } from './components/RoutePendingIndicator'
import type { CowatchJoinSource } from './lib/analytics'
import type { GuideEntry } from './lib/guide-entry'
import type { HeroRankSaved } from './routes/-event/hero-rank/hero-rank-records'

export const router = createRouter({
  routeTree,
  // 라우트 로더에서 prefetch 할 수 있도록 QueryClient를 컨텍스트로 주입한다.
  context: { queryClient },
  defaultPreload: 'intent',
  scrollRestoration: true,
  // 라우트 전환·로더 프리페치 대기의 로딩 UI는 라우터 레벨 한 곳에서만 띄운다.
  defaultPendingComponent: RoutePendingIndicator,
})

// 라우터 인스턴스 타입을 전역에 등록해 `Link`, `useParams` 등이 타입 안전해진다.
declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
  // 헤더 검색 진입점이 /anime 착지에 초점 요청을 싣는 채널(SPEC-FDH-27-list #42).
  interface HistoryState {
    focusSearch?: boolean
    /**
     * 가이드에 들어온 방법 — 그 이동이 일으킨 가이드 요청이 헤더로 싣고, 가이드·오류 화면이 그려지면
     * 지운다. 주소에 싣지 않는 이유는 공유·새로고침 때 따라가면 안 되는 값이어서다.
     */
    guideEntry?: GuideEntry
    /**
     * 로그인 복귀가 가이드 착지에 실어 보내는 신고 맥락 — 도착한 화면이 이 값을 한 번 읽어
     * 신고 모달을 연다. 주소에 싣지 않는 이유는 인용문이 URL 에 남을 값이 아니어서다.
     */
    reportPrefill?: { blockType: string | null; quote: string | null }
    /** 로비에서 연 같이보기 모달이다 — 닫기가 뒤로 가기로 로비(조건 그대로)에 돌아간다. */
    cowatchFromLobby?: true
    /**
     * 방 모달로 넘어오기 전 참여를 부른 화면 — 나이 질문·비밀번호를 거쳐 모달에서 참여해도 방문 분석의 참여 경로가
     * 처음 누른 곳(메인·설치 안내 등)으로 남는다.
     */
    cowatchJoinFrom?: CowatchJoinSource
    /** 작품 목록의 「작품 추가 요청」으로 연 고객센터다 — 방문 분석이 폼까지 온 길을 가른다. */
    inquiryFromAnimeList?: true
    /**
     * 모달 밖(로비 카드·확장 복귀 화면)에서 끝난 참여 결과 — 방 주소 모달이 마운트 때 한 번 읽고
     * 지운다. 새로고침·뒤로·앞으로 온 방 주소는 이 값 없이 처음 화면으로 연다.
     */
    cowatchJoin?: {
      roomId: string
      outcome: 'done' | 'expired' | 'rejected'
      ottUrl: string | null
      errorType?: string
    }
    /**
     * 히어로 등급 판정의 내 결과(시험 기록·회원증에 적은 이름) — 가이드·같이보기에 갔다가 뒤로 오거나 새로고침해도
     * 결과 화면을 되살린다. 주소에 싣지 않는 이유는 주소를 고쳐 결과를 꾸며 내거나 남의 결과로 퍼뜨리지 못하게다.
     */
    heroRankResult?: HeroRankSaved
  }
}
