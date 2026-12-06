import type { ChangeEvent } from 'react'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { GlobeIcon } from '@/components/GlobeIcon'
import { track } from '@/lib/analytics'
import {
  FALLBACK_LANGUAGE,
  SUPPORTED_LANGUAGES,
  currentLanguage,
  normalizeLanguage,
  setLanguage,
} from '@/lib/i18n'

/**
 * 표시 언어 전환 컨트롤 (SPEC-FDH-26-shell §3 · FR-11). Figma `LangSwitcher`(node `222:34`) 정합 —
 * 글로브 + 현재 언어 코드 + 셰브론의 필 형태이고, 모바일에서는 코드 라벨이 빠진다.
 *
 * 2개짜리 토글이 아니라 **확장형 select**다(결정 2026-07-25) — 전역 `conventions.md` §8.5가
 * 지원 언어 확장을 전제하고 시안도 드롭다운이다. Astryx `Selector`는 네이티브 `<select>`가
 * 아니라 커스텀 리스트박스여서 폼 값 계약이 성립하지 않으므로 여기만 네이티브 `<select>`를 쓴다
 * (`design-system.md` §4 Astryx 1순위의 명시적 예외).
 *
 * 시안 모양은 눈에 보이는 조각들이 그리고, 실제 컨트롤인 `<select>`는 필 전체를 덮는 투명
 * 레이어로 얹는다 — 네이티브 드롭다운·키보드 조작·폼 값을 그대로 두고 겉모습만 갈아끼우는 방법이다.
 */

export function LanguageSwitcher() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const hasEntryLanguage = useRouterState({
    select: (state) =>
      new URLSearchParams(state.location.searchStr).has('lang'),
  })
  const language = currentLanguage()

  function handleLanguageChange(event: ChangeEvent<HTMLSelectElement>) {
    const next = normalizeLanguage(event.target.value) ?? FALLBACK_LANGUAGE
    if (next !== language) {
      track('language_change', { language_from: language, language_to: next })
    }
    void setLanguage(next)
    // 검색으로 들어온 언어(`?lang=`)는 직접 고른 언어에 자리를 내준다 — 주소에 남겨 두면 그 주소를
    // 공유하거나 새로고침했을 때 고르지 않은 언어로 돌아간다. 키를 빼지 않고 `undefined`로 두는 것은
    // 루트의 `retainSearchParams`가 빠진 키를 지금 주소에서 다시 채우기 때문이다.
    if (hasEntryLanguage) {
      void navigate({
        to: '.',
        search: (previous: Record<string, unknown>) => ({
          ...previous,
          lang: undefined,
        }),
        replace: true,
      })
    }
  }

  return (
    <span className="hover:bg-overlay-hover relative flex h-11 shrink-0 items-center gap-1 rounded-lg px-3">
      <Icon icon={GlobeIcon} size="sm" color="primary" />
      <span className="text-primary hidden text-base font-medium uppercase md:inline">
        {language}
      </span>
      <Icon icon="chevronDown" size="xsm" color="primary" />
      <select
        aria-label={t('nav.language')}
        value={language}
        onChange={handleLanguageChange}
        className="absolute inset-0 size-full cursor-pointer opacity-0"
      >
        {SUPPORTED_LANGUAGES.map((supported) => (
          <option key={supported} value={supported}>
            {supported.toUpperCase()}
          </option>
        ))}
      </select>
    </span>
  )
}
