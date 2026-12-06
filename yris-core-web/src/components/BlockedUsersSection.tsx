import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Text } from '@astryxdesign/core/Text'
import { Token } from '@astryxdesign/core/Token'
import {
  blockUser,
  blockedUsersQueryOptions,
  unblockUser,
} from '@/api/blocked-users'
import { isApiError } from '@/lib/api-client'
import type { BlockedUser } from '@/schemas/blocked-users'
import { ERROR_TYPES } from '@/schemas/problem-detail'

/**
 * 차단 목록 구역 — 목록 · 해제 · 다시 차단 · 더 보기(SPEC-FDH-243-block-list §2 · 시안
 * `FDH286/BlockRow`).
 *
 * 프로필 조회와 **별개인 요청**으로 목록을 받는다 — 실패해도 이 카드만 실패하고 다른 구역은 그대로다.
 *
 * 해제한 행은 지우지 않고 그 자리에 「해제됨」으로 남긴다(SD-7). 그 상태는 서버에 없고 이 화면의
 * 메모리에만 있어서, 해제 · 다시 차단 뒤에 목록을 다시 받거나 쿼리 캐시를 고치지 않는다 — 다시
 * 받으면 그 행이 목록에서 빠져 다시 차단할 자리가 사라진다. 화면은 서버 목록에 행 상태를 겹쳐 그린다.
 *
 * 행의 모습은 **응답을 받은 뒤에만** 바꾼다. 실패했을 때 행이 요청 전 모습 그대로여야 한다.
 */

/** 처음 보이는 행 수와 「N명 더 보기」 한 번에 늘어나는 수. */
const INITIAL_VISIBLE_COUNT = 5
const MORE_STEP = 20

/** 계정 관리 구역(`AccountActions`)과 같은 카드 틀 · 행 구분선이다. */
const CARD_CLASS =
  'bg-surface border-border divide-border flex flex-col divide-y rounded-2xl border'

type RowError = 'unblockFailed' | 'blockFailed' | 'full'

interface RowState {
  isReleased: boolean
  isPending: boolean
  error?: RowError
}

const BLOCKED_ROW: RowState = { isReleased: false, isPending: false }

export function BlockedUsersSection() {
  const { t } = useTranslation()
  const { data, error, isPending, refetch } = useQuery(blockedUsersQueryOptions)
  const [rowStates, setRowStates] = useState<Record<string, RowState>>({})
  const [visibleCount, setVisibleCount] = useState(INITIAL_VISIBLE_COUNT)

  function patchRow(userId: string, patch: Partial<RowState>) {
    setRowStates((current) => ({
      ...current,
      [userId]: { ...(current[userId] ?? BLOCKED_ROW), ...patch },
    }))
  }

  async function handleRowAction(userId: string) {
    const { isReleased } = rowStates[userId] ?? BLOCKED_ROW
    // 실패 문구가 있던 행이면 문구를 지우고 다시 보낸다.
    patchRow(userId, { isPending: true, error: undefined })
    try {
      await (isReleased ? blockUser(userId) : unblockUser(userId))
      patchRow(userId, { isReleased: !isReleased, isPending: false })
    } catch (failure) {
      patchRow(userId, {
        isPending: false,
        error: isReleased ? reblockError(failure) : 'unblockFailed',
      })
    }
  }

  if (isPending) {
    return (
      <div className={`${CARD_CLASS} px-5 py-6`}>
        <Text size="sm" color="secondary">
          {t('common.loading')}
        </Text>
      </div>
    )
  }

  // 응답 모양이 스키마와 다른 것도 조회 실패와 같은 표시다(§8). 다른 구역과 같은 카드 안에 가운데로
  // 둔다(시안 「조회 실패」) — `role="alert"`는 실패가 그려진 시점에 보조기술이 읽게 한다.
  if (error || !data) {
    return (
      <div
        role="alert"
        className="bg-surface border-border flex flex-col items-center gap-4 rounded-2xl border px-5 py-8"
      >
        <p className="text-primary text-center text-sm">
          {t('common.error.temporary')}
        </p>
        <Button
          variant="secondary"
          type="button"
          label={t('common.retry')}
          onClick={() => void refetch()}
        />
      </div>
    )
  }

  if (data.items.length === 0) {
    return (
      <div className={`${CARD_CLASS} px-5 py-6`}>
        <p className="text-secondary text-center text-sm">
          {t('profile.blocked.empty')}
        </p>
      </div>
    )
  }

  // 「해제됨」 행도 한 행으로 센다 — 행은 서버 목록에서 빠지지 않는다.
  const moreCount = Math.min(data.items.length - visibleCount, MORE_STEP)

  return (
    <div className={CARD_CLASS}>
      <ul className="divide-border flex flex-col divide-y">
        {data.items.slice(0, visibleCount).map((user) => (
          <BlockedUserRow
            key={user.userId}
            user={user}
            state={rowStates[user.userId] ?? BLOCKED_ROW}
            onAction={() => void handleRowAction(user.userId)}
          />
        ))}
      </ul>
      {moreCount > 0 && (
        <button
          type="button"
          className="text-primary px-5 py-3 text-xs font-bold"
          onClick={() => setVisibleCount((count) => count + MORE_STEP)}
        >
          {t('profile.blocked.more', { count: moreCount })}
        </button>
      )}
      <p className="text-secondary px-5 py-3 text-xs">
        {t('profile.blocked.notice')}
      </p>
    </div>
  )
}

/** 가득 참(409)만 따로 알리고, 그 밖의 실패는 차단 실패다. */
function reblockError(failure: unknown): RowError {
  return isApiError(failure) && failure.type === ERROR_TYPES.blockListFull
    ? 'full'
    : 'blockFailed'
}

interface BlockedUserRowProps {
  user: BlockedUser
  state: RowState
  onAction: () => void
}

/** 닉네임 · 식별 코드 + 오른쪽 버튼 한 줄, 실패하면 그 아래 한 줄. */
function BlockedUserRow({ user, state, onAction }: BlockedUserRowProps) {
  const { t } = useTranslation()
  const { isReleased, isPending, error } = state
  // 닉네임을 가져올 수 없는 사용자도 행으로 남고, 해제는 UID로 하므로 버튼은 그대로다.
  const name = user.nickname ?? t('profile.blocked.unknownUser')
  const idleLabel = isReleased ? 'reblock' : 'unblock'
  const pendingLabel = isReleased ? 'reblocking' : 'unblocking'

  return (
    <li className="flex flex-col px-5 py-4">
      <div className="flex items-center gap-4">
        <div
          data-clarity-mask="true"
          className="flex min-w-0 flex-1 items-center gap-1.5"
        >
          <span
            className={`truncate text-sm ${user.nickname === null ? '' : 'font-bold'} ${
              user.nickname === null || isReleased
                ? 'text-secondary'
                : 'text-primary'
            }`}
          >
            {name}
          </span>
          {user.nickname !== null && user.nicknameCode !== null && (
            <span className="text-secondary text-xs">#{user.nicknameCode}</span>
          )}
          {isReleased && (
            <Token
              color="gray"
              size="sm"
              label={t('profile.blocked.released')}
            />
          )}
        </div>
        <Button
          variant="secondary"
          size="sm"
          type="button"
          // 버튼이 행마다 있어 접근 가능 이름에 대상을 넣는다 — 보이는 글자는 `children`이다.
          label={t(`profile.blocked.${idleLabel}Of`, { name })}
          isLoading={isPending}
          onClick={onAction}
        >
          {t(`profile.blocked.${isPending ? pendingLabel : idleLabel}`)}
        </Button>
      </div>
      {/* 늘 그려 둔다 — 문구가 들어오는 순간 보조기술이 읽으려면 영역이 먼저 있어야 한다. */}
      <p
        aria-live="polite"
        className={`text-error text-xs ${error ? 'mt-1.5' : ''}`}
      >
        {error && t(`profile.blocked.${error}`)}
      </p>
    </li>
  )
}
