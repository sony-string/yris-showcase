import { useEffect, useRef, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { useDocumentHead } from '@/hooks/use-document-head'
import { track } from '@/lib/analytics'
import { STORAGE_KEYS, writeStored } from '@/lib/storage'
import { currentLanguage } from '@/lib/i18n'
import { CowatchChapter } from './-landing/CowatchChapter'
import { CowatchMobileBonus } from './-landing/CowatchMobileBonus'
import { GuideChapter } from './-landing/GuideChapter'
import { LandingClosing } from './-landing/LandingClosing'
import { LandingHero } from './-landing/LandingHero'
import { LandingMobileClosing } from './-landing/LandingMobileClosing'
import { LandingMobileHero } from './-landing/LandingMobileHero'
import { LandingScrollHint } from './-landing/LandingScrollHint'
import {
  createGuideJumpChannel,
  GuideJumpProvider,
} from './-landing/guide-jump'
import { LANDING_ANCHORS } from './-landing/landing-anchors'
import { LandingDemoProvider } from './-landing/landing-demo'
import { useLandingMobile } from './-landing/use-landing-mobile'
import { useLandingDemoPick } from './-landing/pick-landing-demo'
import { landingPostersQueryOptions } from './-landing/use-landing-posters'

/**
 * 랜딩(`/landing`) — 처음 온 사람에게 Yris의 두 기능(01 가이드 · 02 같이보기)을 따로따로 소개한다.
 *
 * 순서(2026-10-15 재구성, `temp/landing/RESTRUCTURE.md`): 표지(두 기능 문) → 01 가이드 챕터(밝은 면) →
 * 02 같이보기 챕터(어두운 면) → 마무리(같은 크기의 두 갈래). 챕터는 표식(「01 가이드」)이 제목 줄에 붙은 첫 섹션·데모·CTA로
 * 혼자 완결된다. FAQ는 두지 않는다(R3 · 2026-10-15).
 * 같이보기 문구는 「넷플릭스」 대신 「OTT」라고 쓰고 덩어리마다 「* 넷플릭스·TVING·쿠팡플레이를 지원해요.」 각주를 단다.
 *
 * 모바일(좁은 화면·터치 전용 기기 — `useLandingMobile`)은 영상 싱크를 쓸 수 없어 다른 구성을 그린다: 가이드만
 * 앞세운 표지 → 01 가이드 챕터(PC와 같음) → 가이드 갈래 하나뿐인 마무리 → 맨 끝 같이보기 카드(로비 둘러보기). 두 구성은 같은 앵커 id를 쓰고 같은 주소(`/landing`)다.
 *
 * 가이드 데모 작품(표지 가이드 그림 · 01 가이드 챕터)은 디시 출발 갤러리로 고른다(`pick-landing-demo.ts`) —
 * 기본은 장송의 프리렌이고 같이보기 쪽은 늘 프리렌이다. `?demo=<작품>`으로 강제할 수 있다(운영 확인용).
 *
 * 셸(헤더·푸터)은 그대로 두고 본문만 창 너비를 쓴다 — 루트가 `data-page="landing"`을 보고
 * `<main>`의 최대 폭·여백을 걷는다(`__root.tsx`). 섹션마다 바탕을 창 끝까지 칠하고 본문 폭은
 * 섹션 안에서 다시 세운다(`LandingSection`). 섹션 순서와 앵커 id는 `-landing/landing-anchors.ts`다.
 */
const landingSearchSchema = z.object({
  demo: z.string().max(40).optional().catch(undefined),
})

export const Route = createFileRoute('/landing')({
  validateSearch: landingSearchSchema,
  // 마우스 올림 미리 불러오기로 포스터를 받지 않는다 — 실제로 들어온 방문만 서버 기록에 남긴다.
  preload: false,
  // 포스터 목록을 미리 요청만 한다 — 기다리지 않고(첫 화면을 막지 않는다) 실패도 삼킨다
  // (`prefetchQuery`는 거절하지 않는다). 데모는 포스터 없이도 자리표시로 돈다.
  loader: ({ context }) => {
    void context.queryClient.prefetchQuery(
      landingPostersQueryOptions(currentLanguage()),
    )
  },
  component: LandingPage,
})

function LandingPage() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.landing.title'),
    description: t('meta.landing.description'),
    isIndexable: true,
  })
  const { demo: demoParam } = Route.useSearch()
  const demo = useLandingDemoPick(demoParam)
  const isMobile = useLandingMobile()
  useTrackSectionViews(isMobile, demo.animeId)
  // 표지 가이드 그림의 회차 칸 → 경계 데모(`guide-jump.ts`).
  const [guideJump] = useState(createGuideJumpChannel)
  // 한 번 본 브라우저는 헤더 로고가 메인으로 간다(`Header`).
  useEffect(() => writeStored(STORAGE_KEYS.landingSeen, 'done'), [])

  return (
    <LandingDemoProvider value={demo}>
      <GuideJumpProvider value={guideJump}>
        {isMobile ? (
          <div data-page="landing" className="flex flex-col">
            <LandingMobileHero />
            <GuideChapter />
            <LandingMobileClosing />
            <CowatchMobileBonus />
          </div>
        ) : (
          <div data-page="landing" className="flex flex-col">
            <LandingHero />
            <GuideChapter />
            <CowatchChapter />
            <LandingClosing />
          </div>
        )}
        {/* 섹션 목록 밖에 둔다 — 화면에 고정된 힌트라 섹션 순서에 끼지 않는다. 그늘은 모바일만(SD-2). */}
        <LandingScrollHint hasShade={isMobile} />
      </GuideJumpProvider>
    </LandingDemoProvider>
  )
}

/**
 * 섹션 도달 — 섹션이 화면 가운데까지 올라오면 열람 한 번에 섹션마다 한 번 `landing_section_view`를 보낸다.
 * 섹션 루트는 앵커 id로 찾는다(`landing-anchors.ts`). 창 크기가 바뀌어 PC·모바일 구성이 갈리면 새로 그린
 * 섹션을 다시 찾되, 이미 센 섹션은 다시 세지 않는다.
 */
function useTrackSectionViews(isMobile: boolean, animeId: number): void {
  const seenRef = useRef(new Set<string>())

  useEffect(() => {
    if (typeof IntersectionObserver !== 'function') return
    const seen = seenRef.current
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const section = LANDING_ANCHORS.find(
            (anchor) => anchor === entry.target.id,
          )
          if (!entry.isIntersecting || section === undefined) continue
          if (seen.has(section)) continue
          seen.add(section)
          track('landing_section_view', { section, anime_id: animeId })
          observer.unobserve(entry.target)
        }
      },
      // 화면 아래쪽 절반을 빼고 판정한다 — 섹션 머리가 화면 가운데를 넘어야 도달이다.
      { rootMargin: '0px 0px -50% 0px' },
    )
    for (const anchor of LANDING_ANCHORS) {
      const element = document.getElementById(anchor)
      if (element !== null) observer.observe(element)
    }
    return () => observer.disconnect()
  }, [isMobile, animeId])
}
