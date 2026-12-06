import {
  useIsMutating,
  useMutation,
  useQueryClient,
} from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import {
  createPolicyVersion,
  deletePolicyVersion,
  policyListQueryOptions,
  policyVersionQueryOptions,
  publishPolicyVersion,
  savePolicyVersion,
} from '@/api/policies'
import type { PolicyBodiesInput, PolicySlug } from '@/schemas/policies'
import { classifyWriteFailure } from './messages'
import type { PolicyWriteFailure } from './messages'

/**
 * 정책 쓰기 훅 (SPEC-FDH-289-admin-fe §3.2).
 *
 * - 쓰기는 전부 `['policy-write', slug]` 한 키다 — 진행 중이면 그 정책의 쓰기 버튼을 모두 잠근다
 *   (`useIsMutating`, 선례 `-cowatch-titles/use-title-writes.ts`).
 * - 성공하면 버전 응답은 `setQueryData`로 앉히고 목록은 무효화한다. 낙관적 표시는 없다(ARCH §3).
 * - 실패는 슬러그로만 가른다. 이미 시행·사라짐이면 편집 값을 버리고 버전·목록을 다시 받는다(§2).
 */

export function policyWriteKey(slug: PolicySlug) {
  return ['policy-write', slug] as const
}

export function useIsPolicyWriting(slug: PolicySlug): boolean {
  return useIsMutating({ mutationKey: policyWriteKey(slug) }) > 0
}

/**
 * 「새 버전」 — 목록 카드와 시행본 화면의 잠금 배너가 함께 쓴다.
 *
 * 성공하면 응답 번호의 버전 화면으로 간다. 응답을 버전 캐시에 먼저 앉혀 그 화면이 같은 버전을 다시
 * 받지 않게 한다. 409 `policy-draft-exists`면 목록을 다시 받아 버튼이 「이어서 쓰기」로 바뀐다.
 */
export function useCreatePolicyVersion(
  slug: PolicySlug,
  onFailure: (failure: PolicyWriteFailure | null) => void,
) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  return useMutation({
    mutationKey: policyWriteKey(slug),
    mutationFn: () => createPolicyVersion(slug),
    onMutate: () => onFailure(null),
    onSuccess: async (created) => {
      queryClient.setQueryData(
        policyVersionQueryOptions(slug, created.version).queryKey,
        created,
      )
      void queryClient.invalidateQueries({
        queryKey: policyListQueryOptions.queryKey,
      })
      await navigate({
        to: '/policies/$slug/$version',
        params: { slug, version: String(created.version) },
      })
    },
    onError: async (error) => {
      const failure = classifyWriteFailure(error)
      onFailure(failure)
      if (failure === 'draft-exists') {
        await queryClient.invalidateQueries({
          queryKey: policyListQueryOptions.queryKey,
        })
      }
    },
  })
}

interface VersionWriteCallbacks {
  /** 쓰기 실패 종류 — 시작할 때 null로 지운다. */
  onFailure: (failure: PolicyWriteFailure | null) => void
  /** 편집 값을 지금 버전 응답으로 되돌린다 — 저장 성공·이미 시행·사라짐 뒤. */
  onResync: () => void
}

/** 작성 중 화면의 저장·시행·삭제. */
export function usePolicyVersionWrites(
  slug: PolicySlug,
  version: number,
  callbacks: VersionWriteCallbacks,
) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const versionKey = policyVersionQueryOptions(slug, version).queryKey
  const listKey = policyListQueryOptions.queryKey

  async function handleError(error: unknown) {
    const failure = classifyWriteFailure(error)
    callbacks.onFailure(failure)
    if (failure === 'already-published' || failure === 'gone') {
      // 누가 먼저 무엇을 했는지 화면이 짐작하지 않는다 — 편집 값을 버리고 최신 상태를 다시 받는다.
      callbacks.onResync()
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: versionKey }),
        queryClient.invalidateQueries({ queryKey: listKey }),
      ])
    } else if (failure === 'body-missing') {
      // 안내는 빈 본문 배너가 한다 — 다시 받은 버전의 빈 본문으로 그 배너가 선다.
      await queryClient.invalidateQueries({ queryKey: versionKey })
    }
  }

  const save = useMutation({
    mutationKey: policyWriteKey(slug),
    mutationFn: (bodies: PolicyBodiesInput) =>
      savePolicyVersion(slug, version, bodies),
    onMutate: () => callbacks.onFailure(null),
    onSuccess: (saved) => {
      // 응답이 새 기준값이다 — 편집 값도 그 값으로 맞춰 dirty가 풀린다.
      queryClient.setQueryData(versionKey, saved)
      callbacks.onResync()
      void queryClient.invalidateQueries({ queryKey: listKey })
    },
    onError: handleError,
  })

  const publish = useMutation({
    mutationKey: policyWriteKey(slug),
    mutationFn: () => publishPolicyVersion(slug, version),
    onMutate: () => callbacks.onFailure(null),
    onSuccess: async (published) => {
      queryClient.setQueryData(versionKey, published)
      void queryClient.invalidateQueries({ queryKey: listKey })
      // 시행 뒤 이동은 떠나기 확인을 묻지 않는다(§3.3). 배너 표식은 주소가 아니라 history state다 —
      // 새로고침에 남지 않아야 한다.
      await navigate({
        to: '/policies',
        state: { policyPublished: { slug, version } },
        ignoreBlocker: true,
      })
    },
    onError: handleError,
  })

  const remove = useMutation({
    mutationKey: policyWriteKey(slug),
    mutationFn: () => deletePolicyVersion(slug, version),
    onMutate: () => callbacks.onFailure(null),
    onSuccess: async () => {
      void queryClient.invalidateQueries({ queryKey: listKey })
      // 저장 안 한 변경이 있어도 묻지 않는다 — 작성본이 이미 없다(§2 삭제).
      await navigate({ to: '/policies', ignoreBlocker: true })
      // 버전 캐시는 옮긴 뒤에 지운다. 먼저 지우면 아직 붙어 있는 화면의 조회가 다시 나가 404를 받는다.
      queryClient.removeQueries({ queryKey: versionKey })
    },
    onError: handleError,
  })

  return { save, publish, remove }
}
