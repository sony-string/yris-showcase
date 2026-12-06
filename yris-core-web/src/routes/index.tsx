import { Suspense } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import {
  QueryErrorResetBoundary,
  useSuspenseQuery,
} from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { cowatchSpotlightQueryOptions } from '@/api/cowatch-rooms'
import { mainBannersQueryOptions } from '@/api/main-banners'
import { mainPageQueryOptions } from '@/api/main-page'
import { CurationArea } from '@/components/CurationArea'
import { MainTop } from './-MainBanner/MainTop'
import { RecentGuideCarousel } from './-RecentGuideCarousel'
import { ErrorBoundary } from '@/components/ErrorBoundary'
import { InlineFailure } from '@/components/InlineFailure'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { deviceKind } from '@/lib/device-kind'
import { currentLanguage } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'
import { useDocumentHead } from '@/hooks/use-document-head'
import { websiteStructuredData } from '@/lib/site-identity'

/**
 * 메인(`/`) — 이 파일의 골격·loader 합성·세로 배치가 FDH-99 소유다(ARCH §11).
 * 이어보기(FDH-101)·같이보기 배너(FDH-102)는 아래 트리에 **삽입만** 한다.
 *
 * **loader 합성 규칙**: 부트스트랩 하나만 hard-await 하고 섹션 items는 프리페치하지 않는다 —
 * 섹션 메타가 도착해야 `slug`가 정해져 URL이 성립하기 때문이다. 워터폴은 `부트스트랩 → items`
 * 1단뿐이고 items끼리는 병렬이다. 같이보기 블록은 로그인과 무관한 응답이라 auth 확정 전에
 * 기다리지 않고 발사한다.
 */

export const Route = createFileRoute('/')({
  component: HomePage,
  // 마우스 올림 미리 불러오기로 메인을 받지 않는다 — 실제로 들어온 방문만 서버 기록에 남긴다.
  preload: false,
  loader: async ({ context }) => {
    // 같이보기 블록은 로그인 여부와 무관한 공개 목록이라 auth 확정을 기다리지 않는다. 기다리지도
    // 않는다 — 블록이 늦으면 도착한 뒤 그 자리에 끼어든다. 미리 요청은 오류를 삼킨다.
    if (isCowatchEnabled()) {
      void context.queryClient.prefetchQuery(cowatchSpotlightQueryOptions())
    }
    // 맨 위 공지 배너도 같다 — 로그인과 무관한 공개 응답이라 auth 확정을 기다리지 않는다(SPEC-FDH-391 NFR-5).
    void context.queryClient.prefetchQuery(
      mainBannersQueryOptions(deviceKind()),
    )

    // auth가 확정되기 전에는 발사하지 않는다. 부트스트랩이 이어보기를 함께 싣기 때문에,
    // 미확정에 쏘면 로그인 사용자에게 빈 이어보기가 내려오고 확정 후 재요청 왕복 + 섹션 삽입
    // 시프트가 난다. 확정 뒤에는 아래 `useSuspenseQuery`가 대신 발사한다.
    if (!useAuthStore.getState().isSessionResolved) {
      return
    }

    try {
      await context.queryClient.ensureQueryData(
        mainPageQueryOptions(currentLanguage()),
      )
    } catch {
      // loader가 throw하지 않을 책임이 이 슬라이스에 있다 — 여기서 새어 나가면 라우트
      // errorComponent가 잡아 셸까지 에러 화면으로 교체된다. 실패는 아래 본문 경계가 잡는다.
    }
  },
})

function HomePage() {
  useDocumentHead({
    isIndexable: true,
    structuredData: websiteStructuredData(window.location.origin),
  })
  const { t } = useTranslation()
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)

  // 페이지 제목(h1)은 화면에 보이지 않게 둔다 — 시안에 제목 줄이 없고, 화면 낭독기와 검색엔진이
  // 이 화면이 무엇인지 읽을 자리만 필요하다. 본문을 보류하는 동안에도 먼저 렌더된다.
  // auth 미확정 구간: 셸(헤더·네비·푸터)은 이미 떠 있고 본문만 보류한다.
  // 대가로 LCP가 auth 부팅 refresh 왕복만큼 지연되며, ARCH §2가 LCP 하드 목표를 해제해 수용했다.
  return (
    <>
      <h1 className="sr-only">{t('meta.siteTitle')}</h1>
      {isSessionResolved ? <MainBody /> : null}
    </>
  )
}

/**
 * 메인 본문 경계.
 *
 * 부트스트랩이 실패하면 섹션 메타가 없어 어떤 items도 부를 수 없으므로 본문은 all-or-nothing이다.
 * 그래도 경계는 셸 **안쪽**이라 헤더·푸터는 살아남는다.
 */
function MainBody() {
  const { t } = useTranslation()

  return (
    <QueryErrorResetBoundary>
      {({ reset }) => (
        <ErrorBoundary
          onReset={reset}
          fallback={(retry) => (
            <InlineFailure
              message={t('main.error.message')}
              retryLabel={t('main.error.retry')}
              onRetry={retry}
            />
          )}
        >
          {/* 컴포넌트별 스피너를 두지 않는다 — 로딩 표현은 라우터 레벨 pending 소관이다. */}
          <Suspense fallback={null}>
            <MainSections />
          </Suspense>
        </ErrorBoundary>
      )}
    </QueryErrorResetBoundary>
  )
}

/** 세로 배치의 정본 — 배너 → 이어보기 → 큐레이션 순서를 이 트리가 소유한다. */
function MainSections() {
  // i18next 변경 **구독**이 목적이다. `currentLanguage()`는 순수 함수라 그 자체로는 재렌더를
  // 유발하지 않아, 이 구독이 없으면 언어를 바꿔도 이전 언어의 queryKey가 그대로 남는다.
  useTranslation()
  const lang = currentLanguage()
  const { data } = useSuspenseQuery(mainPageQueryOptions(lang))

  return (
    <div className="flex flex-col gap-12">
      {/* 맨 위 — 지정 슬롯(헤더 아래·큐레이션 위). 같이보기 섹션 스위치가 켜져 있으면 같이보기 블록
          (공개 스위치가 꺼진 배포는 준비중 배너), 꺼져 있으면 공지 배너 캐러셀이다(SPEC-FDH-391 §6). */}
      <MainTop />
      {/* 이어보기 — FDH-101 삽입분. 별도 프리페치가 아니라 위 부트스트랩 캐시의
          `recentlyViewedGuides`를 읽는다(loader 관여분 0). */}
      <RecentGuidesSection />
      {/* 회차 선택 모달은 페이지가 쥐지 않는다 — 카드가 `lib/episode-picker` 포트로 열고
          호스트는 루트의 `EpisodePickerHost`다(FDH-100 ED-i · FDH-111 진입 배선). */}
      <CurationArea sections={data.guideSections} lang={lang} />
    </div>
  )
}

/**
 * 이어보기 섹션 (FDH-101 · SPEC-FDH-26-recent-viewed-guides §3).
 *
 * **별도 쿼리가 없다** — 부트스트랩 캐시(`['main-page', lang]` — FDH-99 소유)의 한 필드를 읽는다.
 * 위 `MainSections`가 같은 옵션을 이미 구독하므로 이 `useSuspenseQuery`는 캐시 히트다(재요청 0).
 *
 * **auth 분기가 없다** — 부트스트랩이 optional 인증으로 auth 확정 뒤 발사되고, 비로그인·무이력은
 * 서버가 빈 배열로 내린다(401 없음). 그래서 분기는 배열의 빈/찬 여부 하나다: 비면 안내 없이
 * 숨긴다(US-3.2·3.3 — "숨김"은 빈 상태 안내가 아니라 `null`이다).
 *
 * **FE 절단 `slice(0, 6)`** — 표시 상한은 화면 계약(top-6·US-3.1)이고 서버는 이력을 그대로
 * 내린다. 재정렬은 없다 — 응답 배열 순서(최근순)가 곧 렌더 순서다.
 */
function RecentGuidesSection() {
  const { t } = useTranslation()
  const lang = currentLanguage()
  const { data } = useSuspenseQuery(mainPageQueryOptions(lang))

  const guides = data.recentlyViewedGuides

  if (guides.length === 0) {
    return null
  }

  return (
    <section
      aria-labelledby="recent-guides-heading"
      className="flex flex-col gap-4"
    >
      {/* 오버라인 + 타이틀(Figma Section/이어보기 head-copy) — 큐레이션 SectionShell과 같은 스타일. */}
      <div className="flex flex-col gap-1">
        <p className="text-secondary text-xs leading-[1.667] tracking-[0.18px]">
          {t('recentGuides.overline')}
        </p>
        <h2
          id="recent-guides-heading"
          className="text-primary text-[29px] leading-[1.241] font-medium"
        >
          {t('recentGuides.title')}
        </h2>
      </div>
      <RecentGuideCarousel guides={guides.slice(0, 6)} />
    </section>
  )
}
