import { useEffect, useState } from 'react'
import {
  createFileRoute,
  useRouter,
  useRouterState,
} from '@tanstack/react-router'
import type { HistoryState } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { policyListQueryOptions } from '@/api/policies'
import { AreaError } from '@/components/AreaError'
import type { PolicyListItem } from '@/schemas/policies'
import { PolicyCard } from './-policies/PolicyCard'
import {
  POLICY_MESSAGES,
  publishedBannerDetail,
  publishedBannerTitle,
} from './-policies/messages'
import type { PolicyWriteFailure } from './-policies/messages'
import { Banner } from './-policies/ui'
import {
  useCreatePolicyVersion,
  useIsPolicyWriting,
} from './-policies/use-policy-writes'

/**
 * 약관·처리방침 목록 (SPEC-FDH-289-admin-fe §2 목록 · 시안 289.1A·3B).
 *
 * 서버가 준 순서대로 정책 카드 두 장을 세로로 둔다. 화면이 더하는 판정은 없다 — 상태·순서·기록은
 * 전부 서버 몫이다.
 */
export const Route = createFileRoute('/policies/')({
  /**
   * 목록을 미리 받아 둔다. 실패를 여기서 삼키는 것은 화면 안 재시도를 위해서다 — 로더가 거절하면
   * 라우터 오류 화면이 머리까지 덮는다(SPEC §3.1).
   */
  loader: async ({ context }) => {
    await context.queryClient
      .ensureQueryData(policyListQueryOptions)
      .catch(() => undefined)
  },
  component: PoliciesPage,
})

/** 되돌아온 직후 한 번만 뜨는 안내의 표식 — 새로고침에는 남지 않게 지운다. */
const STAMPS = ['policyVersionNotFound', 'policyPublished']

function noticesOf(state: HistoryState) {
  return {
    notFound: state.policyVersionNotFound === true,
    published: state.policyPublished,
  }
}

function PoliciesPage() {
  const router = useRouter()
  const list = useQuery(policyListQueryOptions)
  const location = useRouterState({ select: (state) => state.location })
  const hasStamp =
    location.state.policyVersionNotFound === true ||
    location.state.policyPublished !== undefined
  /**
   * 안내는 표식이 붙은 항목에 들어올 때 **한 번 정해 둔다**. 표식은 바로 아래에서 지우는데, 라우터의
   * 브라우저 히스토리는 `history.replaceState`까지 감싸 그 변화를 라우터 상태로 되읽는다 — 안내를 라우터
   * 상태에서 그대로 읽으면 표식을 지우는 순간 안내도 사라진다(실측, `@tanstack/history`).
   *
   * 마운트 때만 읽지 않고 항목 키가 바뀔 때마다 본다 — 목록에서 연 버전이 404면 목록 화면이 내려가지
   * 않은 채 표식 붙은 목록 항목으로 되돌아온다(로더 리다이렉트 동안 앞 화면이 그대로 서 있다).
   */
  const [notices, setNotices] = useState(() => noticesOf(location.state))
  const [noticeKey, setNoticeKey] = useState(location.state.__TSR_key)
  if (location.state.__TSR_key !== noticeKey) {
    setNoticeKey(location.state.__TSR_key)
    if (hasStamp) setNotices(noticesOf(location.state))
  }
  const [failure, setFailure] = useState<PolicyWriteFailure | null>(null)

  /**
   * 표식을 지운다 — 브라우저는 새로고침에도 history state 를 되살리므로, 지우지 않으면 F5 마다 같은
   * 안내가 다시 뜬다. 지금 보고 있는 안내는 위에서 정해 둔 값이라 그대로 서 있다(SPEC §3.1).
   */
  useEffect(() => {
    if (!hasStamp) return
    const { href, state } = router.history.location
    router.history.replace(
      href,
      Object.fromEntries(
        Object.entries(state).filter(([key]) => !STAMPS.includes(key)),
      ),
    )
  }, [hasStamp, router])

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-col gap-1.5">
        <h1 className="text-primary text-[26px] font-bold">
          {POLICY_MESSAGES.listTitle}
        </h1>
        <p className="text-secondary text-[13px]">
          {POLICY_MESSAGES.listSubtitle}
        </p>
      </header>

      {notices.published !== undefined && (
        <Banner
          tone="success"
          live="status"
          title={publishedBannerTitle(
            notices.published.slug,
            notices.published.version,
          )}
          detail={publishedBannerDetail(notices.published.version)}
        />
      )}
      {notices.notFound && (
        <Banner
          tone="error"
          live="status"
          title={POLICY_MESSAGES.versionNotFound}
        />
      )}
      {failure === 'draft-exists' && (
        <Banner
          tone="info"
          live="status"
          title={POLICY_MESSAGES.raceDraftExists}
        />
      )}
      {failure !== null && failure !== 'draft-exists' && (
        <Banner tone="error" live="alert" title={POLICY_MESSAGES.temporary} />
      )}

      {list.isError ? (
        <div className="border-border bg-surface rounded-[14px] border">
          <AreaError
            area="약관·처리방침 목록"
            message={POLICY_MESSAGES.temporary}
            onRetry={() => void list.refetch()}
          />
        </div>
      ) : list.data === undefined ? (
        <p className="text-secondary py-16 text-center text-[13px]">
          {POLICY_MESSAGES.loading}
        </p>
      ) : (
        list.data.policies.map((policy) => (
          <CreatablePolicyCard
            key={policy.slug}
            policy={policy}
            highlightVersion={
              notices.published?.slug === policy.slug
                ? notices.published.version
                : undefined
            }
            onFailure={setFailure}
          />
        ))
      )}
    </section>
  )
}

/** 카드마다 자기 정책의 「새 버전」 쓰기를 든다 — 쓰기 잠금이 정책 단위다. */
function CreatablePolicyCard({
  policy,
  highlightVersion,
  onFailure,
}: {
  policy: PolicyListItem
  highlightVersion?: number
  onFailure: (failure: PolicyWriteFailure | null) => void
}) {
  const create = useCreatePolicyVersion(policy.slug, onFailure)
  const isWriting = useIsPolicyWriting(policy.slug)
  return (
    <PolicyCard
      policy={policy}
      highlightVersion={highlightVersion}
      isWriting={isWriting}
      onCreate={() => create.mutate()}
    />
  )
}
