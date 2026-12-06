import { useTranslation } from 'react-i18next'
import { Skeleton } from '@astryxdesign/core/Skeleton'

interface LobbyCardSkeletonsProps {
  /** 카드 8개(첫 페이지 대기) 또는 목록 열 수만큼 한 줄(느린 다음 페이지). */
  variant: 'page' | 'row'
}

/** 한 줄일 때 폭별로 보일 칸 — 목록 열 수(1·2·4열)에 맞춘다. */
const ROW_CELL_CLASSES = [
  'flex',
  'hidden md:flex',
  'hidden lg:flex',
  'hidden lg:flex',
]

/** 방 카드 자리표시 — 첫 페이지 대기와 느린 다음 페이지가 함께 쓴다. */
export function LobbyCardSkeletons({ variant }: LobbyCardSkeletonsProps) {
  const { t } = useTranslation()
  const cellClasses =
    variant === 'row' ? ROW_CELL_CLASSES : Array<string>(8).fill('flex')

  return (
    <div
      role="status"
      aria-label={t('cowatch.lobby.loading')}
      className={`grid grid-cols-1 gap-5 md:grid-cols-2 lg:grid-cols-4 ${
        variant === 'row' ? 'opacity-70' : ''
      }`}
    >
      {cellClasses.map((display, index) => (
        <div
          key={index}
          aria-hidden
          className={`border-border bg-surface flex-col overflow-hidden rounded-lg border ${display}`}
        >
          <div className="aspect-video w-full">
            <Skeleton radius="none" index={index} />
          </div>
          <div className="flex flex-col gap-2.5 px-4 pt-3.5 pb-4">
            <Skeleton width="70%" height={16} index={index} />
            <Skeleton width="50%" height={12} index={index} />
            <Skeleton width="40%" height={12} index={index} />
            <Skeleton height={36} index={index} />
          </div>
        </div>
      ))}
    </div>
  )
}
