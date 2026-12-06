import { useTranslation } from 'react-i18next'
import { ClockIcon } from '@/components/ClockIcon'
import { NotifySignupForm } from '@/components/NotifySignupForm'

/**
 * 메인 '같이보기 준비중' 배너 (SPEC-FDH-26-cowatch-teaser §2 C · Figma `ComingSoonBanner` 19:47).
 *
 * 시안 정합(2026-07-28): 히어로형 — 배지 · 시계 아이콘 · 타이틀 · 설명 2줄 · **인라인 이메일
 * 폼**. 종전의 "CTA 클릭 → Dialog" 구성은 시안 개정(이메일 폼 CTA 상태 프레임 신설)을 따라
 * 걷어냈다 — SPEC §3의 "배너 = Astryx Overlay Dialog" 문면은 시안 미추종 상태라 역류 관찰
 * 대상이다(정본 우선순위: 표현은 시안 소유 — SPEC §3 '시안이 표현 소유').
 *
 * - **dismiss 컨트롤이 없다** — 고정 노출이 계약이다(US-4.3).
 * - **배너 본체는 어디로도 이동하지 않는다** — 액션은 알림 신청 제출 하나다.
 * - 메인 전용이다 — 다른 경로에서는 렌더 자체가 없다(배치 소유: `routes/index.tsx` 지정 슬롯).
 */
export function CowatchBanner() {
  const { t } = useTranslation()

  return (
    <section
      aria-label={t('cowatch.banner.regionLabel')}
      className="border-border bg-body flex flex-col items-center gap-4 rounded-xl border p-8"
    >
      {/* 시안 coming-soon-badge는 brand-coral 변수 소유다 — Astryx orange 시맨틱과 값이 달라
          styles.css의 시안 고유 브랜드 변수를 직접 참조한다(Figma 정본 · design-system.md §2). */}
      <span className="rounded-full bg-(--color-brand-coral-soft) px-3 py-1 text-xs font-medium tracking-[0.18px] text-(--color-brand-coral)">
        {t('cowatch.banner.badge')}
      </span>

      {/* 시계 원은 시안 375(Mobile) 변형에서 생략된다 — 배지 아래 바로 타이틀. */}
      <span
        aria-hidden
        className="bg-accent text-on-accent hidden size-16 items-center justify-center rounded-full sm:flex"
      >
        <ClockIcon className="size-7" />
      </span>

      <p className="text-primary text-center text-[42px] leading-[1.238] font-medium">
        {t('cowatch.banner.title')}
      </p>

      <p className="text-secondary text-center text-[17px]">
        {t('cowatch.banner.description1')}
        <br />
        {t('cowatch.banner.description2')}
      </p>

      <NotifySignupForm />
    </section>
  )
}
