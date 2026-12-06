import { useSyncExternalStore } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { getEpisodePicker, subscribeEpisodePicker } from '@/lib/episode-picker'
import { pickerEntry } from '@/lib/guide-entry'
import type { EpisodeRef } from '@/lib/reading-history'
import { useAuthModalStore } from '@/stores/auth-modal-store'

/**
 * 비로그인 안내 배너 (2026-07-30 Figma 정합 채택 — 시안 "게이팅 배너 · 비로그인").
 *
 * 안내일 뿐 게이팅 장치가 아니다 — 비로그인도 모든 회차를 직접 고를 수 있다(D-40 조회 축 독립 ·
 * 1화는 착지 하한일 뿐). 문구는 SPEC이 정의하지 않고 i18n 번들이 소유한다(2026-07-30 확정).
 */
export function AnonymousNoticeBanner({
  animeId,
  title,
  coverAssetUrl,
  current,
}: {
  animeId: number
  /** 모달의 작품 컨텍스트(ED-h) — 부모(가이드 셸)가 이미 든 응답에서 내려온다. */
  title: string
  coverAssetUrl: string | null
  current: EpisodeRef
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const openAuthModal = useAuthModalStore((state) => state.open)
  // 구독으로 읽는다 — 호스트 등록이 렌더 뒤(effect)라 직독은 첫 화면에서 스테일이다.
  const picker = useSyncExternalStore(subscribeEpisodePicker, getEpisodePicker)

  return (
    <aside
      aria-label={t('guide.banner.title')}
      className="border-border bg-surface flex flex-wrap items-center gap-4 rounded-md border p-4"
    >
      <div className="min-w-0 flex-1">
        <p className="text-primary font-heading">{t('guide.banner.title')}</p>
        <p className="text-secondary text-[15px]">
          {t('guide.banner.description')}
        </p>
      </div>
      <div className="flex gap-2">
        <Button
          label={t('guide.banner.login')}
          size="sm"
          onClick={() => openAuthModal({ entry: 'guide_banner' })}
        />
        {picker ? (
          <Button
            label={t('guide.banner.pickEpisode')}
            variant="secondary"
            size="sm"
            onClick={() => {
              void picker
                .open({
                  animeId,
                  title,
                  coverAssetUrl,
                  current,
                  openFrom: 'guide_banner',
                })
                .then((next) => {
                  if (!next) return
                  void navigate({
                    to: '/anime/$animeId/guide/$season/$episode',
                    params: {
                      animeId,
                      season: next.season,
                      episode: next.episode,
                    },
                    state: { guideEntry: pickerEntry(next.method) },
                  })
                })
            }}
          />
        ) : null}
      </div>
    </aside>
  )
}
