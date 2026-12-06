import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'
import { ArrowRightIcon } from '@/components/ArrowRightIcon'
import { track } from '@/lib/analytics'
import type { RecentGuide } from '@/schemas/main-page'

/**
 * 이어보기 **전용** 세로형 카드 (SPEC-FDH-26-recent-viewed-guides §3.1 · Figma
 * `ContinueCardVertical` 177:34 정합 — 폭 384 · 상단 액센트 스트립 4 · 커버 200h · CTA h44).
 *
 * **슬라이스 지역이다 — `components/` 공용 승격 없음.** 큐레이션 캐러셀 폐지(ARCH 6차 패스)로
 * 두 번째 사용처가 소멸했다 — `CurationCard`(가로형·추천 이유)와 교집합이 커버·제목·CTA뿐이라
 * 묶을 표면이 없다. 파일명 `-` 접두는 TanStack Router의 라우트 제외 규약이다(라우트 파일 인접 배치).
 *
 * **진행 배지가 없다** — 시안 컴포넌트에는 '시즌N·M화까지' 배지가 남아 있으나 스펙 7차 패스
 * (2026-07-22 ⑪ · US-3.4)가 진행 위치 미표시를 확정했다 — 시안이 스펙 개정을 미추종한 지점이라
 * 역류 관찰 대상이고, 코드는 스펙을 따른다.
 *
 * **CTA가 유일한 인터랙티브 요소다** — 카드 본체는 비인터랙티브(시안 인터랙션 규칙 명문 ·
 * 중첩 인터랙티브 금지 — DS §7). 이동이라 Button이 아니라 `<Link>`다(클릭=Button·이동=Link).
 */

interface RecentGuideCardProps {
  guide: RecentGuide
  /** 줄에서 몇 번째 카드인가 — 1부터. 방문 분석만 쓴다. */
  position: number
}

export function RecentGuideCard({ guide, position }: RecentGuideCardProps) {
  const { t } = useTranslation()

  return (
    <li className="border-border bg-surface flex w-full shrink-0 flex-col overflow-hidden rounded-xl border sm:w-96">
      {/* 상단 액센트 스트립(시안 card-accent 4px) — 시안 전용 변수 --brand-accent/blue(#7fb2ff)
          소유라 Astryx accent가 아니다(Figma 정본 · design-system.md §2). 변수 정의는 styles.css.
          카드 폭: 시안 384는 sm+ 규격이고 375 변형은 컨테이너 풀폭(343 = 뷰포트-패딩·peek 없음)이라
          모바일은 w-full이다(캐러셀 ul 폭 추종). */}
      <div aria-hidden className="h-1 w-full bg-(--color-brand-accent-blue)" />

      {/* 커버 슬롯 상자(상단 200h) — 커버가 없거나 불러오지 못해도 상자가 크기를 쥐고, 그 두 경우의
          자리표시는 AnimeCover가 그린다(CurationCard와 같은 구조).
          URL은 서버 조립 절대값 그대로 — FE는 asset base를 붙이지 않는다(D-42). */}
      <AnimeCover
        url={guide.coverAssetUrl}
        animeTitle={guide.title}
        className="h-50 w-full shrink-0"
      />

      <div className="flex flex-1 flex-col gap-2 p-4">
        {/* wrap-anywhere — line-clamp는 블록 축 넘침만 말줄임한다. 절단점 없는 장문 단어(URL·
            영문 합성어 제목)는 인라인 축으로 넘쳐 말줄임 없이 하드컷되므로 단어 내 절단을 연다. */}
        <h3 className="text-primary line-clamp-2 text-[17px] leading-[1.412] font-medium wrap-anywhere">
          {guide.title}
        </h3>

        {/* CTA — h44 · 폭 100% · radius 12 · trailing arrow-right(시안 card-link 규격). 착지는
            그 작품 가이드(회차 미지정 — 착지 회차는 FDH-7 소관)다. mt-auto: 제목이 1줄인 카드도
            CTA가 바닥에 붙어 같은 줄 카드들과 y가 맞는다.
            STUB(FDH-7): 가이드 URL 스킴이 미정이라 to가 메인이다 · 회수조건: FDH-7이 가이드
            라우트 스킴을 확정하면 to를 그 작품 가이드 경로로 교체한다. */}
        <Link
          to="/"
          onClick={() =>
            track('home_card_click', {
              card_type: 'recent_guide',
              anime_id: guide.animeId,
              position,
            })
          }
          aria-label={t('recentGuides.card.ctaLabel', { title: guide.title })}
          className="border-border bg-surface text-primary mt-auto flex h-11 w-full items-center justify-center gap-1 rounded-xl border text-[17px] leading-[1.412] font-medium"
        >
          {t('recentGuides.card.cta')}
          <ArrowRightIcon aria-hidden className="size-4" />
        </Link>
      </div>
    </li>
  )
}
