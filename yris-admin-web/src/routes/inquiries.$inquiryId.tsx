import { useState } from 'react'
import {
  Link,
  createFileRoute,
  notFound,
  redirect,
} from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Badge } from '@astryxdesign/core'
import {
  changeInquiryStatus,
  inquiryDetailQueryOptions,
  inquiryPageQueryOptions,
} from '@/api/inquiries'
import { adminSessionQueryOptions } from '@/api/auth'
import { AreaError } from '@/components/AreaError'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { InquiryDetail, InquiryStatus } from '@/schemas/inquiries'
import {
  ContentCard,
  ReportCard,
  SubmitterCard,
} from './-inquiries/InquiryCards'
import { StatusPanel } from './-inquiries/StatusPanel'
import { displayTitleOf } from './-inquiries/display'
import {
  INQUIRY_MESSAGES,
  describeTransitionFailure,
  isNotFound,
  isStatusConflict,
} from './-inquiries/messages'
import { INQUIRY_STATUS_BADGES } from './-inquiries/status-badge'

/**
 * 문의 상세 — 읽는 카드 셋과 처리 패널.
 *
 * 없는 문의는 **목록으로 되돌린다**. 상세 화면 자리에 「없습니다」를 띄우면 어드민이 할 수 있는
 * 다음 행동이 뒤로 가기뿐인데, 그 자리에서 할 일은 목록으로 돌아가 다른 문의를 여는 것이다.
 */
export const Route = createFileRoute('/inquiries/$inquiryId')({
  // 형식이 틀린 주소는 서버에 묻지 않는다 — 존재하지 않는 페이지다.
  beforeLoad: ({ params }) => {
    const inquiryId = Number(params.inquiryId)
    if (!Number.isInteger(inquiryId) || inquiryId <= 0) throw notFound()
  },
  loader: async ({ context, params }) => {
    try {
      await context.queryClient.ensureQueryData(
        inquiryDetailQueryOptions(Number(params.inquiryId)),
      )
    } catch (error) {
      if (isNotFound(error)) {
        // 배너는 주소가 아니라 history state 로 넘긴다 — 새로고침에 남지 않아야 한다.
        throw redirect({
          to: '/inquiries',
          search: { page: 1 },
          replace: true,
          state: { inquiryNotFound: true },
        })
      }
      // 그 밖의 실패는 화면 안에서 다시 시도한다.
    }
  },
  component: InquiryDetailPage,
})

function InquiryDetailPage() {
  const { inquiryId } = Route.useParams()
  const queryClient = useQueryClient()
  const id = Number(inquiryId)
  const detail = useQuery(inquiryDetailQueryOptions(id))
  const session = useQuery(adminSessionQueryOptions)
  const [pendingStatus, setPendingStatus] = useState<InquiryStatus | null>(null)
  const [banner, setBanner] = useState<string | null>(null)

  const submitterUid = detail.data?.submitter.uid ?? undefined
  // 쓰는 것은 전체 건수 하나다 — 행은 한 줄만 받는다.
  const history = useQuery({
    ...inquiryPageQueryOptions({ page: 1, size: 1, submitterUid }),
    enabled: submitterUid !== undefined,
  })

  const transition = useMutation({
    mutationFn: ({
      status,
      note,
    }: {
      status: InquiryStatus
      note: string | null
    }) => changeInquiryStatus(id, { status, note }),
    onSuccess: (updated) => {
      setBanner(null)
      // 응답이 상세 전체라 그대로 캐시에 앉힌다 — 다시 받을 이유가 없다.
      queryClient.setQueryData(inquiryDetailQueryOptions(id).queryKey, updated)
      // 목록의 그 행은 이제 낡았다.
      void queryClient.invalidateQueries({ queryKey: ['inquiries'] })
    },
    onError: async (error) => {
      setBanner(describeTransitionFailure(error))
      // 충돌은 「누가 먼저 무엇을 했는가」를 화면이 짐작하지 않는다 — 최신 상세를 다시 받는다.
      if (isStatusConflict(error)) {
        await queryClient.invalidateQueries({
          queryKey: inquiryDetailQueryOptions(id).queryKey,
        })
      }
    },
    onSettled: () => setPendingStatus(null),
  })

  if (detail.isError) {
    return (
      <section>
        <AreaError area="문의 상세" onRetry={() => void detail.refetch()} />
      </section>
    )
  }
  if (detail.data === undefined) {
    return (
      <p className="text-secondary py-16 text-center text-[13px]">
        {INQUIRY_MESSAGES.loading}
      </p>
    )
  }

  function handleTransition(status: InquiryStatus, note: string | null) {
    setPendingStatus(status)
    transition.mutate({ status, note })
  }

  return (
    <section className="flex flex-col gap-5">
      <DetailHeader detail={detail.data} />

      {banner !== null && (
        <p role="alert" className="text-error text-[13px]">
          {banner}
        </p>
      )}

      <div className="flex flex-col gap-4 lg:flex-row lg:items-start">
        {/* 읽는 카드는 왼쪽에 모으고 오른쪽 열은 처리 조작만 둔다(시안) — 오른쪽에 읽을 것이
            섞이면 어드민이 조작을 찾아 그 열을 훑어야 한다. */}
        <div className="flex min-w-0 flex-1 flex-col gap-4">
          <ContentCard detail={detail.data} />
          <ReportCard detail={detail.data} />
          <SubmitterCard
            detail={detail.data}
            // 건수 조회가 실패하면 링크만 남는다 — 이력으로 가는 길이 숫자 때문에 막히지 않는다.
            inquiryCount={history.data?.totalCount ?? null}
          />
        </div>
        <div className="flex w-full flex-col gap-4 lg:w-[380px]">
          <StatusPanel
            detail={detail.data}
            accountId={session.data?.accountId ?? ''}
            isPending={transition.isPending}
            pendingStatus={pendingStatus}
            onTransition={handleTransition}
          />
        </div>
      </div>
    </section>
  )
}

function DetailHeader({ detail }: { detail: InquiryDetail }) {
  const status = INQUIRY_STATUS_BADGES[detail.status]
  const stamps = [`접수 ${formatTimestamp(detail.createdAt)}`]
  stamps.push(`담당자 ${detail.assigneeAdminId ?? '없음'}`)
  if (detail.inProgressAt !== null) {
    stamps.push(`처리중 ${formatTimestamp(detail.inProgressAt)}`)
  }
  if (detail.closedAt !== null) {
    stamps.push(`종결 ${formatTimestamp(detail.closedAt)}`)
  }

  return (
    <header className="flex flex-wrap items-start justify-between gap-3">
      <div className="flex min-w-0 flex-col gap-1">
        {/* 목록으로 돌아가는 길은 링크다 — 뒤로 가기는 깊은 링크로 들어온 사람을 앱 밖으로 보낸다. */}
        <p className="text-secondary text-[12px]">
          <Link
            to="/inquiries"
            search={{ page: 1 }}
            className="hover:underline hover:underline-offset-4"
          >
            문의
          </Link>
          {` › #${detail.id}`}
        </p>
        <h1 className="text-primary text-[26px] font-bold">
          {displayTitleOf(detail)}
        </h1>
        <p className="text-secondary text-[12px]">{stamps.join(' · ')}</p>
      </div>
      <div className="flex shrink-0 items-center gap-2">
        <Badge variant="neutral" label={detail.categoryLabel} />
        <Badge variant={status.variant} label={status.label} />
      </div>
    </header>
  )
}
