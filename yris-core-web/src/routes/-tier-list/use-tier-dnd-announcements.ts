import type { UniqueIdentifier } from '@dnd-kit/core'
import { josa } from 'es-hangul'
import { useTranslation } from 'react-i18next'
import { locate, type Lanes } from './tier-board-state'
import { laneOfDropId } from './TierLanes'

/**
 * 드래그 화면 낭독 문구 — @dnd-kit 기본 문구(영어·ID 읽기)를 작품 이름과 줄 이름으로 바꾼다. 조사는 es-hangul.
 */
export function useTierDndAnnouncements(lanes: Lanes) {
  const { t } = useTranslation()

  function titleOf(id: UniqueIdentifier): string {
    const at = locate(lanes, Number(id))
    return at === null ? '' : (lanes[at.lane][at.index]?.item.title ?? '')
  }

  function laneOf(id: UniqueIdentifier | undefined): string | null {
    if (id === undefined) return null
    return laneOfDropId(id) ?? locate(lanes, Number(id))?.lane ?? null
  }

  function withTitle(id: UniqueIdentifier) {
    const title = titleOf(id)
    return { title, eul: title === '' ? '' : josa.pick(title, '을/를') }
  }

  /** 놓았다고 알리는 문구 — 드래그와 휴대폰 줄 고르기가 같은 말을 쓴다. */
  function endMessage(id: UniqueIdentifier, lane: string | null): string {
    if (lane === null) return t('tierList.dnd.cancel')
    return lane === 'U'
      ? t('tierList.dnd.endUnranked', withTitle(id))
      : t('tierList.dnd.endTier', { ...withTitle(id), tier: lane })
  }

  return {
    label: t('tierList.board.tiers'),
    endMessage,
    accessibility: {
      screenReaderInstructions: { draggable: t('tierList.dnd.instructions') },
      announcements: {
        onDragStart: ({ active }: { active: { id: UniqueIdentifier } }) =>
          t('tierList.dnd.start', withTitle(active.id)),
        onDragOver: ({ over }: { over: { id: UniqueIdentifier } | null }) => {
          const lane = laneOf(over?.id)
          if (lane === null) return undefined
          return lane === 'U'
            ? t('tierList.dnd.overUnranked')
            : t('tierList.dnd.overTier', { tier: lane })
        },
        onDragEnd: ({
          active,
          over,
        }: {
          active: { id: UniqueIdentifier }
          over: { id: UniqueIdentifier } | null
        }) => endMessage(active.id, laneOf(over?.id)),
        onDragCancel: () => t('tierList.dnd.cancel'),
      },
    },
  }
}
