import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { BODY_FONT, FOCUS_RING, LINK_PRESS } from './kurumi-theme'

/** 『FX 전사 쿠루미』의 Yris 작품 번호 — 운영 API에서 1~3화 가이드가 게시된 것을 확인했다. */
const KURUMI_ANIME_ID = 24

/**
 * 결과 화면 맨 아래 Yris 안내 카드 — 『FX 전사 쿠루미』 1화 가이드로 간다. 두 게임(FX 시뮬레이터·성향 테스트)
 * 결과가 같은 카드를 쓴다. 흰 스티커 카드에 Yris 로고 · 두 줄 문구 · 화살표 동그라미, 카드 전체가 링크다.
 */
export function KurumiGuideCta() {
  const { t } = useTranslation()

  return (
    <Link
      to="/anime/$animeId/guide/$season/$episode"
      params={{ animeId: KURUMI_ANIME_ID, season: 1, episode: 1 }}
      className={`flex items-center gap-3 rounded-2xl border-2 border-(--ku-ink) bg-(--ku-surface) px-3.5 py-3 text-(--ku-ink) shadow-(--ku-shadow-3) ${BODY_FONT} ${FOCUS_RING} ${LINK_PRESS}`}
    >
      <img
        src="/images/yris-logo.png"
        alt=""
        className="size-8 shrink-0 object-contain"
      />
      <span className="flex min-w-0 flex-1 flex-col gap-0.5 break-keep">
        <span className="text-sm leading-[1.35] font-extrabold">
          {t('event.kurumi.guideCta.title')}
        </span>
        <span className="text-xs leading-[1.4] font-medium text-(--ku-ink-soft)">
          {t('event.kurumi.guideCta.description')}
        </span>
      </span>
      <span
        aria-hidden="true"
        className="flex size-7 shrink-0 items-center justify-center rounded-full border-2 border-(--ku-ink) bg-(--ku-highlight) text-sm leading-none"
      >
        →
      </span>
    </Link>
  )
}

/** 결과 아래 작은 고지 — 두 게임 결과가 같이 쓴다. */
export function KurumiDisclaimer() {
  const { t } = useTranslation()

  return (
    <p
      className={`m-0 text-center text-[11px] leading-[1.4] font-bold text-(--ku-ink-soft) ${BODY_FONT}`}
    >
      {t('event.kurumi.disclaimer')}
    </p>
  )
}
