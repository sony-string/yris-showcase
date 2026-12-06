import { useRef, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import {
  animeLikeQueryOptions,
  saveAnimeLike,
  type AnimeLikeScope,
} from '@/api/anime-like'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 가이드 히어로의 좋아요 (SPEC-FDH-401 §9) — 하트만 있는 원 버튼이고 숫자는 없다. 로그인 여부로 회원·비회원
 * 경로를 고르고, 갈래가 바뀌면(로그인) 처음부터 다시 읽는다.
 */
export function GuideLikeButton({ animeId }: { animeId: number }) {
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const scope: AnimeLikeScope = isMember ? 'member' : 'visitor'

  return (
    <LikeToggle
      key={`${animeId}-${scope}`}
      animeId={animeId}
      scope={scope}
      disabled={!isSessionResolved}
    />
  )
}

/**
 * 누르면 곧바로 바뀌고(낙관적) 요청을 보낸다. 실패하면(429 포함) 서버가 아는 상태로 되돌린다(FR-9).
 *
 * 연달아 누르면 잠그지 않는다 — 오가는 요청이 있으면 끝난 뒤 마지막으로 누른 상태와 다를 때만 한 번 더 보내,
 * 서버에는 마지막 상태만 남는다. 누른 뒤에는 누른 상태가 이긴다 — 상태 조회가 늦게 와도 덮지 않는다. 조회가
 * 실패하면 안 누른 모양이고 누를 수 있다.
 */
function LikeToggle({
  animeId,
  scope,
  disabled,
}: {
  animeId: number
  scope: AnimeLikeScope
  disabled: boolean
}) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const options = animeLikeQueryOptions(animeId, scope)
  const query = useQuery({ ...options, enabled: !disabled })
  const [desired, setDesired] = useState<boolean | null>(null)
  const desiredRef = useRef<boolean | null>(null)
  const isSendingRef = useRef(false)

  const isLiked = desired ?? query.data ?? false

  function changeDesired(next: boolean | null) {
    desiredRef.current = next
    setDesired(next)
  }

  async function send(liked: boolean) {
    isSendingRef.current = true
    try {
      await saveAnimeLike(animeId, scope, liked)
    } catch {
      isSendingRef.current = false
      changeDesired(null)
      return
    }
    isSendingRef.current = false
    queryClient.setQueryData(options.queryKey, liked)
    const latest = desiredRef.current
    if (latest !== null && latest !== liked) void send(latest)
  }

  function handleClick() {
    const next = !isLiked
    changeDesired(next)
    if (!isSendingRef.current) void send(next)
  }

  return (
    <button
      type="button"
      aria-pressed={isLiked}
      aria-label={t('guide.like')}
      disabled={disabled}
      onClick={handleClick}
      className={`flex size-8.5 shrink-0 items-center justify-center rounded-full border ${
        isLiked
          ? 'bg-on-cover-under-text text-action-like border-transparent'
          : 'text-on-dark border-white/35 bg-white/10'
      }`}
    >
      <svg
        aria-hidden
        viewBox="0 0 24 24"
        fill={isLiked ? 'currentColor' : 'none'}
        stroke="currentColor"
        strokeWidth="2"
        className="size-4"
      >
        <path d="M12 20s-7-4.4-9-9a5 5 0 019-3 5 5 0 019 3c-2 4.6-9 9-9 9z" />
      </svg>
    </button>
  )
}
