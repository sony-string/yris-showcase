import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { setTierBoardLike, tierBoardKey } from '@/api/tier-list'
import type { TierBoardSnapshot } from '@/schemas/tier-list'
import { HeartIcon } from './TierListIcons'

interface LikeButtonProps {
  snapshot: TierBoardSnapshot
  /** 휴대폰 배치는 작은 알약(시안 BoardMobile), PC는 44px 버튼(Main). */
  isCompact: boolean
}

/**
 * 좋아요 — 누르면 바로 바꾸고 `PUT`·`DELETE` 뒤 응답 값으로 맞춘다. 실패하면 누르기 전 값으로 되돌린다(알림 없음).
 * 요청이 나가 있는 동안의 누름은 무시한다(SPEC-FDH-392-social-web §2 「좋아요」).
 */
export function LikeButton({ snapshot, isCompact }: LikeButtonProps) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const key = tierBoardKey(snapshot.boardId)
  const mutation = useMutation({
    mutationFn: (liked: boolean) => setTierBoardLike(snapshot.boardId, liked),
    onMutate: (liked) => {
      const before = { liked: snapshot.liked, likeCount: snapshot.likeCount }
      queryClient.setQueryData<TierBoardSnapshot>(
        key,
        (current) =>
          current && {
            ...current,
            liked,
            likeCount: Math.max(0, current.likeCount + (liked ? 1 : -1)),
          },
      )
      return before
    },
    onError: (_error, _liked, before) => {
      if (before === undefined) return
      queryClient.setQueryData<TierBoardSnapshot>(
        key,
        (current) => current && { ...current, ...before },
      )
    },
    onSuccess: (result) =>
      queryClient.setQueryData<TierBoardSnapshot>(
        key,
        (current) => current && { ...current, ...result },
      ),
  })

  function handleLikeClick() {
    if (mutation.isPending) return
    mutation.mutate(!snapshot.liked)
  }

  const tone = snapshot.liked
    ? 'border-brand-coral bg-brand-coral-soft text-brand-coral'
    : 'border-border-strong bg-surface text-primary'
  const shape = isCompact
    ? 'h-9 gap-1.5 rounded-full px-3 text-sm'
    : 'h-11 gap-2 rounded-md px-4 text-base'
  return (
    <button
      type="button"
      aria-pressed={snapshot.liked}
      aria-label={t('tierList.like.label', { count: snapshot.likeCount })}
      onClick={handleLikeClick}
      className={`flex items-center border font-bold ${shape} ${tone}`}
    >
      <HeartIcon
        isFilled={snapshot.liked}
        className={isCompact ? 'size-4' : 'size-4.5'}
      />
      {snapshot.likeCount}
    </button>
  )
}
