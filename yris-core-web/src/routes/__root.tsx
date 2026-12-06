import type { ReactNode } from 'react'
import type { QueryClient } from '@tanstack/react-query'
import type { ErrorComponentProps } from '@tanstack/react-router'
import {
  Link,
  Outlet,
  createRootRouteWithContext,
  retainSearchParams,
  useRouterState,
} from '@tanstack/react-router'
import { TanStackRouterDevtools } from '@tanstack/react-router-devtools'
import { ReactQueryDevtools } from '@tanstack/react-query-devtools'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { InternationalizationProvider } from '@astryxdesign/core/i18n'
import { AccountArea } from '@/components/AccountArea'
import { AuthGate } from '@/components/AuthGate'
import { ChannelTalkLauncher } from '@/components/ChannelTalkLauncher'
import { EpisodePickerHost } from '@/components/EpisodePickerHost'
import { Footer } from '@/components/Footer'
import { Header } from '@/components/Header'
import { NoticeSnackbarHost } from '@/components/notice-snackbar/NoticeSnackbarHost'
import { SignupFunnelGate } from '@/components/SignupFunnelGate'
import { SyncGate } from '@/components/SyncGate'
import { useBootRefresh } from '@/hooks/use-boot-refresh'
import { useImageSaveGuard } from '@/hooks/use-image-save-guard'
import { useLanguage } from '@/hooks/use-language'
import { pendingLoginReturn, useLoginReturn } from '@/hooks/use-login-return'
import { resolveMode } from '@/hooks/use-auth-modal'
import { rootSearchSchema } from '@/schemas/root-search'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useSignupFunnelStore } from '@/stores/signup-funnel-store'
import '@/lib/i18n'
import { useDocumentHead } from '@/hooks/use-document-head'
import { isEventPagePath } from '@/routes/-event/events'

interface RouterContext {
  queryClient: QueryClient
}

export const Route = createRootRouteWithContext<RouterContext>()({
  // 인증 search param의 **소유 라우트는 루트다**(SPEC-FDH-28-auth-fe §3.1) — 403 재동의 게이트가
  // 어느 라우트에서든 터질 수 있고, 그때 "현재 라우트에 param만 얹는" 이동이 성립해야 한다.
  validateSearch: rootSearchSchema,
  // 검색 진입 언어(`?lang=`)는 화면 안 링크·이동이 이어 붙인다 — 한국어 주소가 sitemap 밖에서도
  // 링크를 받아야 구글이 따라와 색인한다. 언어를 직접 바꾸면 `LanguageSwitcher`가 `lang`을 지운다.
  search: { middlewares: [retainSearchParams(['lang'])] },
  // 여기서 부팅 refresh를 **기다리지 않는다**: 기다리면 셸(헤더·네비·푸터)까지 왕복만큼 늦게
  // 뜬다. 보류 대상은 본문뿐이라는 것이 상류 계약이다(ARCH §2가 LCP 하드 목표를 해제하며
  // 수용한 범위도 본문이다). 세션을 **확정된 상태로 읽어야 하는** 라우트(`/profile` 가드)만
  // 자기 `beforeLoad`에서 같은 promise를 기다린다.
  component: RootLayout,
  notFoundComponent: NotFound,
  errorComponent: RootErrorBoundary,
})

/**
 * 셸 골격 — 헤더 / `<main>` / 푸터(SPEC-FDH-26-shell §3).
 *
 * `errorComponent`가 이 골격을 **다시** 두르는 이유: 라우터는 하위 라우트가 던진 예외를
 * 자기 에러바운더리가 없으면 상위(여기 root)에서 잡고, 그때 root의 `component` 전체가
 * 에러 화면으로 교체된다. 골격을 에러 화면 쪽에서도 두르지 않으면 네비가 함께 사라져
 * "돌아갈 경로가 남는다"(US-2.2·US-2.3·NFR-4)가 깨진다. 404는 반대로 `<Outlet>` 자리에
 * 렌더되므로 두르지 않는다.
 *
 * 이벤트 페이지(`EVENT_PAGE_PATHS` — 학생회·쿠루미·시청 유형과 그 아래 경로)는 작품 분위기의 별개 화면이라 헤더·푸터를 그리지
 * 않고 본문 영역의 폭·여백을 모두 걷는다 — 구석 로고·출처 줄은 페이지가 직접 그린다. `/event` 아래라도 그 목록에 없는
 * 화면(이벤트 목록 `/event`·티어표 `/event/tierlists`)은 헤더·푸터가 그대로다. 가르는 기준은 주소가 아니라 **맞은 라우트의 경로**다 —
 * `/event/없는-이름`처럼 맞는 라우트가 없으면 404 화면이 평소처럼 셸 안에 떠서 돌아갈 길(헤더 네비)이 남는다.
 */
function ShellFrame({ children }: { children: ReactNode }) {
  const { t } = useTranslation()
  const language = useLanguage()
  const isEventPage = useRouterState({
    select: (state) =>
      state.matches.some((match) => isEventPagePath(match.fullPath)),
  })
  useImageSaveGuard()
  // Astryx 내장 문자열 가운데 이 앱의 번역 파일로 덮는 것 — 값은 Astryx가 읽는 ICU 서식 그대로다.
  const astryxOverrides = {
    [language]: {
      '@astryx.carousel.scrollLeft': t('carousel.scrollLeft'),
      '@astryx.carousel.scrollRight': t('carousel.scrollRight'),
      '@astryx.carousel.slideLabel': t('carousel.slideLabel'),
    },
  }

  return (
    /**
     * Astryx 컴포넌트가 자기 문자열·**날짜 서식**을 고를 때 쓰는 로캘이다.
     *
     * 없으면 컴포넌트가 무조건 en 카탈로그로 떨어져, 한국어 화면의 생년월일이
     * `April 16, 2001`로 나온다(실측 2026-07-27). 로캘만 주면 서식은 즉시 따라온다.
     *
     * ⚠ **문자열은 아직 영어로 남는다** — Astryx는 `en`·`pseudo` 카탈로그만 배포하고 `ko`가
     * 없다. `Open calendar`·`Select a date`·`Required` 같은 내장 라벨이 한국어 화면에 섞이며,
     * 해소하려면 `overrides`로 ko 카탈로그를 채워야 한다(§9 문구 표의 범위 밖 — 후속).
     * 지금 채운 것은 메인 큐레이션이 쓰는 `Carousel`의 보조 기술용 라벨뿐이다.
     */
    <InternationalizationProvider locale={language} overrides={astryxOverrides}>
      {/* 시안은 흰 페이지(surface) 위에 배너·푸터만 회색 박스다 — 루트가 bg-body면
          회색 페이지 위 흰 카드로 반전된다(93d0db2). 배너·푸터는 각자 bg-body 소유라 불변. */}
      {/* 바탕을 뒤집어 달라고 **페이지가 신청한다**(`data-page`). 페이지가 제 안에서 칠하면 칠해지는
          높이가 그 내용 높이뿐인데 이 셸의 본문 영역은 창을 채우도록 늘어나므로, 내용이 짧은 화면은
          아래가 원래 바탕으로 비친다. 늘어나는 쪽이 칠해야 그 틈이 생기지 않는다. */}
      {/* `overflow-x-clip` — 본문 영역의 최대 폭을 넘어 좌우로 번지는 배경이 창 너비에서 끊기게
          한다. `hidden`이 아니라 `clip`인 것은 스크롤 컨테이너를 만들지 않기 위해서다. */}
      {/* `group/shell` — 상담 버튼이 가이드 챗봇 부품의 표시를 보고 자리를 옮기는 기준이다(`ChannelTalkLauncher`). */}
      <div className="group/shell bg-surface has-[[data-page=support]]:bg-body has-[[data-page=profile]]:bg-body has-[[data-page=cowatch]]:bg-body has-[[data-page=tier-list]]:bg-body has-[[data-page=tier-board]]:bg-body text-primary flex min-h-screen flex-col overflow-x-clip">
        {/* 계정 슬롯의 **내용**을 셸에 주입한다 — 셸은 자리와 치수만 알고 내부를 알지 않는다. */}
        {!isEventPage && <Header accountSlot={<AccountArea />} />}

        {/* 가이드는 본문 폭을 페이지가 정한다(`data-page=guide`) — 왼쪽 목차 자리까지 창 너비를 쓰고,
            좌우는 내용이 화면 끝에 닿지 않을 만큼만 띄운다. */}
        {/* 랜딩(`data-page=landing`)은 폭·여백을 모두 걷는다 — 섹션 바탕이 창 끝까지 칠해지고, 본문 폭은
            섹션이 안에서 다시 세운다. */}
        {/* 지금 많이 보는 가이드(`data-trending-rail`)가 있는 페이지는 넓은 화면(xl)에서 본문 폭을 셸이 다시 잡는다
            (SPEC-FDH-401 §7). 세 페이지 모두 같은 규칙이라 순위가 같은 자리에 선다.
            - 본문은 창 가운데 최대 폭 1440(왼쪽 끝이 헤더와 같은 자리)이되, 오른쪽 여백 `--trending-pr`이 순위 자리
              (순위 폭 + 창 끝 여백 + 사이 간격 = 356px)보다 좁아지면 그만큼 왼쪽으로 비켜선다.
            - 순위는 창 오른쪽 끝에서 띄워 서되 본문과 48px보다 멀어지지 않는다(`TrendingRanking`이 같은 값으로 잰다).
            여백의 `100%`는 셸 폭이다. 내용이 짧아도 순위가 푸터로 넘치지 않게 순위 1~10위 높이만큼은 선다. */}
        {/* 이벤트 페이지는 본문 영역이 창을 그대로 채운다 — 바탕도 페이지가 그 높이만큼 칠한다. */}
        <main
          className={
            isEventPage
              ? 'flex w-full flex-1 flex-col'
              : 'mx-auto w-full max-w-360 flex-1 px-4 py-8 has-[[data-page=guide]]:max-w-none has-[[data-page=landing]]:max-w-none has-[[data-page=landing]]:px-0 has-[[data-page=landing]]:py-0 lg:px-12 lg:has-[[data-page=guide]]:px-6 lg:has-[[data-page=landing]]:px-0 xl:has-[[data-trending-rail]]:relative xl:has-[[data-trending-rail]]:min-h-172 xl:has-[[data-trending-rail]]:max-w-none xl:has-[[data-trending-rail]]:pr-(--trending-pr) xl:has-[[data-trending-rail]]:pl-[max(3rem,calc((100%-90rem)/2+3rem))] xl:has-[[data-trending-rail]]:[--trending-pr:max(22.25rem,calc((100%-90rem)/2+3rem))]'
          }
        >
          {children}
        </main>

        {!isEventPage && <Footer />}

        {/* 상담 채팅(채널톡) — 셸에 두어 오류·404 화면에서도 문의할 길이 남는다. 부팅 전에는 그리지 않는다. */}
        <ChannelTalkLauncher />

        {/* 설문 공지 카드(#237) — 일반 화면은 왼쪽 아래(폰은 상담 버튼 위)에 뜬다. 자리를 따로 정하는 화면은
            `useNoticeSnackbarMode`·`NoticeSnackbarBand`로 다룬다. 오류·404 화면에서도 같은 자리다. */}
        <NoticeSnackbarHost />

        {import.meta.env.DEV && (
          <>
            <TanStackRouterDevtools />
            <ReactQueryDevtools initialIsOpen={false} />
          </>
        )}
      </div>
    </InternationalizationProvider>
  )
}

function RootLayout() {
  const { auth } = Route.useSearch()
  // `auth` param을 달고 착지한 경로에서는 부팅 refresh를 돌지 않는다 — 아직 RT가 없거나
  // 게이트에 막힌 상태라 의미 없는 401·403만 만든다(ARCH §9 ①).
  useBootRefresh(auth === undefined)
  // 로그인이 확정되고 인증 모달이 닫히면 돌아간다 — 조건은 훅이 들고 있다.
  useLoginReturn(auth)
  /**
   * 전역 모달 순서 조정자 (SPEC-FDH-128-fe §2 · ARCH-FDH-128 §6 D-8 · §9 ②).
   *
   * 가입 퍼널이 열려 있는 동안에는 동기화 모달을 **그리지 않는다**. 조건을 `SyncGate` 쪽
   * 트리거에 넣지 않은 것이 결정이다 — 그러면 FDH-121의 훅이 이 스토리의 상태를 알아야 하고,
   * 소유가 섞인다. 순서는 두 모달을 모두 보는 이 자리에서 판정한다.
   */
  const isFunnelOpen = useSignupFunnelStore((state) => state.stage !== null)
  // 퍼널은 동의 모달이 내려간 **다음 프레임**에 뜬다. Astryx `Dialog`의 스크롤 잠금은 열릴 때의
  // body 스타일을 저장했다가 닫힐 때 되돌리므로, 두 다이얼로그가 겹치면 나중에 닫히는 퍼널이
  // 「잠긴 상태」를 복원해 퍼널을 닫은 뒤에도 본문이 `position: fixed`로 남는다.
  const isManuallyOpened = useAuthModalStore((state) => state.isManuallyOpened)
  const isAuthModalOpen = resolveMode(auth, isManuallyOpened) !== null
  // 같이보기 안(방 모달·채팅 화면·만들기 창)에서는 퍼널을 미룬다 — 가입하고 돌아온 자동 참여·만들기 창과 겹치지
  // 않게, 같이보기를 떠나면 뜬다. 돌아갈 기록이 남은 첫 그림(곧 그 자리로 옮겨 간다)에서도 미룬다.
  const pathname = useRouterState({
    select: (state) => state.location.pathname,
  })
  const isFunnelHeld =
    pathname.startsWith('/cowatch') || pendingLoginReturn() !== null

  return (
    <ShellFrame>
      <Outlet />
      {/* 모달 마운트 지점 — 라우트가 바뀌어도 언마운트되지 않아야 403 게이트 등록이 유지된다. */}
      <AuthGate />
      {/* 가입 퍼널(FDH-128) — 동의 모달이 닫히는 자리에서 그대로 이어진다(SD-8). */}
      {!isAuthModalOpen && !isFunnelHeld && <SignupFunnelGate />}
      {/* 읽음 이력 동기화 모달(FDH-106) — 트리거가 "로그인 상태 + 로컬 존재"라 라우트 무관이다. */}
      {!isFunnelOpen && <SyncGate />}
      {/* 회차 선택 모달의 포트 등록(FDH-100) — 여기 있어야 어느 라우트에서든 트리거가 산다. */}
      <EpisodePickerHost />
    </ShellFrame>
  )
}

function NotFound() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.notFound.title'), isIndexable: false })

  return (
    <section className="flex flex-col items-start gap-4">
      <h1 className="font-heading text-2xl font-bold">
        {t('error.notFound.title')}
      </h1>
      <div className="flex flex-wrap gap-4 text-sm">
        <Link to="/" className="text-accent underline underline-offset-4">
          {t('error.notFound.toMain')}
        </Link>
        {/* FDH-27 목록 등장으로 앵커에서 /anime 경로로 승격(ARCH-FDH-26 §3 FR-5 승격 조건). */}
        <Link to="/anime" className="text-accent underline underline-offset-4">
          {t('error.notFound.toGuide')}
        </Link>
      </div>
    </section>
  )
}

function RootErrorBoundary({ reset }: ErrorComponentProps) {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.error.title'), isIndexable: false })

  return (
    <ShellFrame>
      <section className="flex flex-col items-start gap-4">
        <h1 className="font-heading text-2xl font-bold">
          {t('error.boundary.title')}
        </h1>
        <div className="flex flex-wrap items-center gap-4 text-sm">
          <Button
            label={t('error.boundary.retry')}
            variant="primary"
            onClick={reset}
          />
          <Link to="/" className="text-accent underline underline-offset-4">
            {t('error.boundary.toHome')}
          </Link>
        </div>
      </section>
    </ShellFrame>
  )
}
