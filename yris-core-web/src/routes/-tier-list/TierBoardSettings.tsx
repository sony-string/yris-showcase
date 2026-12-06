import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { tierBoardKey, updateTierBoardSettings } from '@/api/tier-list'
import type { TierBoardSnapshot } from '@/schemas/tier-list'
import { EyeIcon, LockIcon } from './TierListIcons'

interface TierBoardSettingsProps {
  snapshot: TierBoardSnapshot
  isCompact: boolean
}

/** 주인만 보는 비공개·잠금 켜고 끄기. 값은 서버 응답을 기다려 바꾼다 — 잠금은 이동을 막으니 저장 전에 눌린 모습을 보이지 않는다. */
export function TierBoardSettings({
  snapshot,
  isCompact,
}: TierBoardSettingsProps) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const mutation = useMutation({
    mutationFn: (change: { isPrivate: boolean } | { isLocked: boolean }) =>
      updateTierBoardSettings(snapshot.boardId, change),
    onSuccess: (saved) => {
      queryClient.setQueryData<TierBoardSnapshot>(
        tierBoardKey(snapshot.boardId),
        (current) => current && { ...current, ...saved },
      )
      void queryClient.invalidateQueries({ queryKey: ['tier-boards', 'list'] })
    },
  })
  const buttonClass = `border-border bg-surface text-primary aria-pressed:border-accent aria-pressed:bg-accent aria-pressed:text-on-accent flex shrink-0 items-center gap-1.5 rounded-md border font-bold ${isCompact ? 'h-9 px-2.5 text-sm' : 'h-11 px-3.5 text-base'}`
  const iconClass = isCompact ? 'size-4' : 'size-4.5'

  return (
    <div className="flex flex-wrap items-center gap-2">
      <button
        type="button"
        aria-pressed={snapshot.isPrivate}
        title={t('tierList.board.privateNote')}
        disabled={mutation.isPending}
        className={buttonClass}
        onClick={() => mutation.mutate({ isPrivate: !snapshot.isPrivate })}
      >
        <EyeIcon isCrossed={snapshot.isPrivate} className={iconClass} />
        {t('tierList.settings.private')}
      </button>
      <button
        type="button"
        aria-pressed={snapshot.isLocked}
        title={t('tierList.board.locked')}
        disabled={mutation.isPending}
        className={buttonClass}
        onClick={() => mutation.mutate({ isLocked: !snapshot.isLocked })}
      >
        <LockIcon isOpen={!snapshot.isLocked} className={iconClass} />
        {t('tierList.settings.lock')}
      </button>
      {mutation.isError && (
        <p role="alert" className="text-error w-full text-sm">
          {t('tierList.settings.failed')}
        </p>
      )}
    </div>
  )
}
