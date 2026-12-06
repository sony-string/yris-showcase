import { useEffect, useEffectEvent, type ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { animeListQueryOptions } from '@/api/anime'
import { cowatchSpotlightQueryOptions } from '@/api/cowatch-rooms'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import type { TierPromoTarget } from './use-tier-promo'

/** 휴대폰에서 띠가 떠 있는 시간(ms) — PC는 닫거나 누를 때까지 둔다. */
const VISIBLE_MS = 6000

type Promo =
  | { type: 'cowatch'; viewers: number; cowatchTitleId: number }
  | { type: 'guide' }

/**
 * 무엇을 권할지 — 지금 같이 보는 공개 방이 먼저, 없으면 볼 수 있는 가이드(ARCH-FDH-392 LD-16). 방은 메인 같이보기
 * 블록과 같은 로비 첫 쪽(보는 사람 많은 순) 조회의 전부에서 찾고, 그 밖의 방은 놓친다. 조회가 실패하면 빈 결과로 본다.
 */
function usePromo(animeId: number): Promo | null {
  const language = useLanguage()
  const isCowatchOn = isCowatchEnabled()
  const rooms = useQuery({
    ...cowatchSpotlightQueryOptions(),
    select: (page) => page.items,
    enabled: isCowatchOn,
  })
  const anime = useQuery(
    animeListQueryOptions(language, 'anon', '', 'tier_promo'),
  )

  const matching = (rooms.data ?? []).filter(
    (room) => room.anime.animeId === animeId,
  )
  const viewers = matching.reduce((sum, room) => sum + room.viewerCount, 0)
  const [room] = matching
  if (room !== undefined && viewers > 0) {
    return {
      type: 'cowatch',
      viewers,
      cowatchTitleId: room.anime.cowatchTitleId,
    }
  }
  // 방을 아직 모르면 기다린다 — 같이보기가 가이드보다 먼저다.
  if (isCowatchOn && rooms.isPending) return null
  const hasGuide =
    anime.data?.items.find((item) => item.animeId === animeId)
      ?.hasViewableGuide === true
  return hasGuide ? { type: 'guide' } : null
}

interface TierPromoBannerProps {
  target: TierPromoTarget
  /** 시간이 지나면 저절로 지운다(휴대폰). */
  autoHide: boolean
  /** 6초가 지나거나(휴대폰) 띠를 눌렀다. */
  onHide: () => void
  /** 닫기 — 이 티어표에서는 더 띄우지 않는다. */
  onDismiss: () => void
}

/** 작품 홍보 띠 — 포스터 · 권하는 한 줄 · 닫기(SPEC-FDH-392-board-web §2 「작품 홍보 띠」). 자리는 부르는 쪽이 정한다. */
export function TierPromoBanner({
  target,
  autoHide,
  onHide,
  onDismiss,
}: TierPromoBannerProps) {
  const { t } = useTranslation()
  const promo = usePromo(target.animeId)
  const promoType = promo?.type ?? null
  const hide = useEffectEvent(onHide)

  useEffect(() => {
    if (promoType === null) return
    track('tier_promo_show', {
      promo_type: promoType,
      trigger: target.trigger,
      anime_id: target.animeId,
    })
    if (!autoHide) return
    const timer = setTimeout(hide, VISIBLE_MS)
    return () => clearTimeout(timer)
  }, [promoType, target, autoHide])

  if (promo === null) return null

  function handleClick() {
    if (promo === null) return
    track('tier_promo_click', {
      promo_type: promo.type,
      trigger: target.trigger,
      anime_id: target.animeId,
    })
    onHide()
  }

  const body: ReactNode = (
    <>
      {target.posterUrl === null ? (
        <span className="bg-cover-under-text h-10 w-7 shrink-0 rounded" />
      ) : (
        <img
          src={target.posterUrl}
          alt=""
          className="h-10 w-7 shrink-0 rounded object-cover"
        />
      )}
      <span className="text-primary line-clamp-2 min-w-0 flex-1 text-sm leading-snug font-bold break-keep">
        {promo.type === 'cowatch'
          ? t('tierList.promo.cowatch', {
              title: target.title,
              count: promo.viewers,
            })
          : t('tierList.promo.guide', { title: target.title })}
      </span>
      <Icon icon="chevronRight" size="sm" color="secondary" />
    </>
  )
  const linkClass = 'flex min-w-0 flex-1 items-center gap-2.5 py-1 pl-1'
  return (
    <div className="border-border bg-surface shadow-chat-nudge motion-safe:animate-landing-rise flex items-center gap-1 rounded-xl border p-1.5">
      {promo.type === 'cowatch' ? (
        <Link
          to="/cowatch"
          search={{ cowatchTitleId: promo.cowatchTitleId }}
          onClick={handleClick}
          className={linkClass}
        >
          {body}
        </Link>
      ) : (
        <Link
          to="/anime/$animeId/guide"
          params={{ animeId: String(target.animeId) }}
          onClick={handleClick}
          className={linkClass}
        >
          {body}
        </Link>
      )}
      <IconButton
        label={t('tierList.promo.close')}
        variant="ghost"
        size="sm"
        icon={<Icon icon="close" />}
        onClick={onDismiss}
      />
    </div>
  )
}
