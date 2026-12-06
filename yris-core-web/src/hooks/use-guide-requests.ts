import { useCallback, useRef, useState } from 'react'
import {
  useMutation,
  useMutationState,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import {
  guideRequestsQueryKey,
  guideRequestsQueryOptions,
  saveGuideRequest,
  type GuideRequestAction,
} from '@/api/guide-requests'
import { track } from '@/lib/analytics'
import { readVisitorId, useVisitorId } from '@/lib/visitor-id'
import type { AuthScope } from '@/api/anime'
import type { SnackbarMessage } from '@/components/Snackbar'

const TOGGLE_MUTATION_KEY = ['guide-requests', 'toggle'] as const

interface ToggleVariables {
  animeId: number
  title: string
  action: GuideRequestAction
  authScope: AuthScope
  /** 누른 때의 방문자 번호 — 낙관적 갱신을 건 캐시 키다. 첫 요청이면 null이다. */
  visitorId: string | null
}

/**
 * 작품 목록의 「가이드 요청」 상태와 넣기·취소.
 *
 * 누르면 버튼이 곧바로 바뀌고(낙관적 갱신) 실패하면 그 작품 하나만 되돌린 뒤 스낵바로 알린다.
 * 성공 알림은 없다 — 버튼 모양이 결과다. 오가는 동안에는 그 작품 버튼만 잠근다.
 *
 * 비회원 방문자 번호는 core-api가 정한다 — 번호가 없는 채로 누르면 응답 헤더로 번호를 받고, 그 번호의
 * 캐시에 낙관적 갱신을 옮겨 심는다. 번호가 없으면 요청 상태를 서버에 묻지 않는다.
 */
export function useGuideRequests(authScope: AuthScope) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const visitorId = useVisitorId()
  const query = useQuery(guideRequestsQueryOptions(authScope, visitorId))
  const pendingAnimeIds = useMutationState({
    filters: { mutationKey: TOGGLE_MUTATION_KEY, status: 'pending' },
    select: (mutation) =>
      (mutation.state.variables as ToggleVariables | undefined)?.animeId,
  })
  const [snackbar, setSnackbar] = useState<SnackbarMessage | null>(null)
  // 알림마다 새 번호 — 같은 작품이 연달아 실패해도 새 알림으로 시간이 처음부터 간다.
  const snackbarSerialRef = useRef(0)

  /** 그 작품 하나만 바꾼다 — 다른 작품의 낙관적 갱신을 덮지 않게 목록 전체를 되돌리지 않는다. */
  function patch(variables: ToggleVariables, isRequested: boolean) {
    queryClient.setQueryData<number[]>(
      guideRequestsQueryKey(variables.authScope, variables.visitorId),
      (current = []) => {
        const rest = current.filter((id) => id !== variables.animeId)
        return isRequested ? [...rest, variables.animeId] : rest
      },
    )
  }

  const mutation = useMutation({
    mutationKey: TOGGLE_MUTATION_KEY,
    mutationFn: async (variables: ToggleVariables) => {
      await saveGuideRequest(variables)
      // 번호 없이 보낸 첫 요청 — 응답 헤더로 받은 번호의 키에 지금 상태를 옮긴다. 안 옮기면 새 키의
      // 첫 조회가 끝날 때까지 버튼이 잠긴다.
      const assigned = readVisitorId()
      if (
        variables.authScope === 'anon' &&
        variables.visitorId === null &&
        assigned !== null
      ) {
        queryClient.setQueryData<number[]>(
          guideRequestsQueryKey('anon', assigned),
          (current) =>
            current ??
            queryClient.getQueryData<number[]>(
              guideRequestsQueryKey('anon', null),
            ),
        )
      }
    },
    onMutate: async (variables) => {
      await queryClient.cancelQueries({
        queryKey: guideRequestsQueryKey(
          variables.authScope,
          variables.visitorId,
        ),
      })
      patch(variables, variables.action === 'request')
    },
    // 성공에서만 센다 — 실패는 낙관적 갱신을 되돌린다.
    onSuccess: (_data, variables) =>
      track('guide_request', {
        anime_id: variables.animeId,
        request_action: variables.action,
      }),
    onError: (_error, variables) => {
      patch(variables, variables.action !== 'request')
      snackbarSerialRef.current += 1
      setSnackbar({
        id: snackbarSerialRef.current,
        text: t(
          variables.action === 'request'
            ? 'anime.guideRequest.saveFailed'
            : 'anime.guideRequest.cancelFailed',
          { title: variables.title },
        ),
        actionLabel: t('anime.guideRequest.retry'),
        onAction: () =>
          submit(variables.animeId, variables.title, variables.action),
      })
    },
    onSettled: (_data, _error, variables) => {
      // 다른 작품이 아직 오가는 중이면 다시 읽지 않는다 — 읽은 값이 그 작품의 낙관적 갱신을 덮는다.
      if (queryClient.isMutating({ mutationKey: TOGGLE_MUTATION_KEY }) > 1) {
        return
      }
      void queryClient.invalidateQueries({
        queryKey: guideRequestsQueryKey(
          variables.authScope,
          variables.authScope === 'anon' ? readVisitorId() : null,
        ),
      })
    },
  })

  function submit(animeId: number, title: string, action: GuideRequestAction) {
    mutation.mutate({
      animeId,
      title,
      action,
      authScope,
      visitorId: authScope === 'anon' ? readVisitorId() : null,
    })
  }

  const dismissSnackbar = useCallback(() => setSnackbar(null), [])

  return {
    requestedIds: new Set(query.data ?? []),
    /** 요청 상태를 처음 읽는 동안 — 실제와 다른 모양의 버튼을 누르지 않게 잠근다. */
    isLoading: query.isLoading,
    pendingIds: new Set(pendingAnimeIds),
    submit,
    snackbar,
    dismissSnackbar,
  }
}

/** 화면이 나눠 쓰는 가이드 요청 상태 — 카드는 이 값을 받아 버튼을 그린다. */
export type GuideRequests = ReturnType<typeof useGuideRequests>
