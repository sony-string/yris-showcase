import type { ReactNode } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  resolveTierChatReports,
  resolveTierReports,
  tierChatReportsQueryOptions,
  tierPendingChatReportCountQueryOptions,
  tierPendingReportCountQueryOptions,
  tierReportsQueryOptions,
} from '@/api/tier-list'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { TierReportStatus } from '@/schemas/tier-list'
import { Banner } from './-cowatch-titles/ui'
import { DELETE_REPORTED_CONFIRM, TIER_MESSAGES } from './-tier-list/messages'
import { ChatReportCard, ReportCard } from './-tier-list/ReportCard'
import { TierListHeader } from './-tier-list/TierListHeader'
import { LoadMoreButton, SegmentedFilter } from './-tier-list/ui'
import { useRowCommands } from './-tier-list/use-row-commands'

type ReportKind = 'COMMENT' | 'CHAT'

/** 처리 끝·채팅만 주소에 남긴다 — 비어 있으면 처리 대기·댓글이다. */
const reportsSearchSchema = z.object({
  status: z.literal('RESOLVED').optional().catch(undefined),
  kind: z.literal('CHAT').optional().catch(undefined),
})

/**
 * 티어리스트 설정 › 신고(시안 AdminReports, SPEC-FDH-392-admin-web §2 신고 탭).
 *
 * 댓글·채팅 메시지 하나에 카드 하나다. 처리하면 그 댓글·메시지의 처리 대기 신고가 모두 처리 끝으로 넘어가 카드가
 * 처리 대기에서 빠진다. 「문제 없음」은 확인 없이, 「댓글 삭제」는 위험 확인 창을 거쳐 보낸다. 채팅은 지울 원본이
 * 없어 「위반 확인」도 결과만 적으므로 확인 없이 보낸다.
 */
export const Route = createFileRoute('/contents/tier-list/reports')({
  validateSearch: reportsSearchSchema,
  component: TierReportsPage,
})

function TierReportsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const kind: ReportKind = search.kind ?? 'COMMENT'
  const status: TierReportStatus = search.status ?? 'PENDING'
  const commentPending = useQuery(tierPendingReportCountQueryOptions())
  const chatPending = useQuery(tierPendingChatReportCountQueryOptions())
  const pending = kind === 'CHAT' ? chatPending : commentPending

  return (
    <section className="flex flex-col gap-5">
      <TierListHeader
        description={
          kind === 'CHAT'
            ? TIER_MESSAGES.chatReportsDescription
            : TIER_MESSAGES.reportsDescription
        }
      />

      <div className="flex flex-wrap gap-2">
        <SegmentedFilter<ReportKind>
          label="신고 구분"
          value={kind}
          onChange={(next) =>
            void navigate({
              search: { ...search, kind: next === 'CHAT' ? next : undefined },
            })
          }
          options={[
            {
              value: 'COMMENT',
              label: `댓글 신고 ${commentPending.data || ''}`.trim(),
            },
            {
              value: 'CHAT',
              label: `채팅 신고 ${chatPending.data || ''}`.trim(),
            },
          ]}
        />
        <SegmentedFilter<TierReportStatus>
          label="처리 상태"
          value={status}
          onChange={(next) =>
            void navigate({
              search: {
                ...search,
                status: next === 'RESOLVED' ? next : undefined,
              },
            })
          }
          options={[
            {
              value: 'PENDING',
              label: `처리 대기 ${pending.data ?? ''}`.trim(),
            },
            { value: 'RESOLVED', label: '처리 끝' },
          ]}
        />
      </div>

      {kind === 'CHAT' ? (
        <ChatReports status={status} />
      ) : (
        <CommentReports status={status} />
      )}
    </section>
  )
}

function CommentReports({ status }: { status: TierReportStatus }) {
  const confirm = useConfirm()
  const list = useInfiniteQuery(tierReportsQueryOptions(status))
  const commands = useRowCommands()

  const groups = [
    ...new Map(
      (list.data?.pages ?? [])
        .flatMap((page) => page.groups)
        .map((group) => [group.commentId, group]),
    ).values(),
  ]

  async function resolve(
    commentId: number,
    action: 'DISMISS' | 'DELETE_COMMENT',
  ) {
    if (
      action === 'DELETE_COMMENT' &&
      !(await confirm(DELETE_REPORTED_CONFIRM))
    ) {
      return
    }
    await commands.run(commentId, () => resolveTierReports(commentId, action))
  }

  return (
    <ReportList
      list={list}
      status={status}
      isEmpty={groups.length === 0}
      notice={commands.notice}
    >
      {groups.map((group) => (
        <ReportCard
          key={group.commentId}
          group={group}
          isBusy={commands.busyIds.has(group.commentId)}
          onResolve={
            status === 'PENDING'
              ? (action) => void resolve(group.commentId, action)
              : undefined
          }
        />
      ))}
    </ReportList>
  )
}

function ChatReports({ status }: { status: TierReportStatus }) {
  const list = useInfiniteQuery(tierChatReportsQueryOptions(status))
  const commands = useRowCommands<string>()

  const groups = [
    ...new Map(
      (list.data?.pages ?? [])
        .flatMap((page) => page.groups)
        .map((group) => [group.messageId, group]),
    ).values(),
  ]

  return (
    <ReportList
      list={list}
      status={status}
      isEmpty={groups.length === 0}
      notice={commands.notice}
    >
      {groups.map((group) => (
        <ChatReportCard
          key={group.messageId}
          group={group}
          isBusy={commands.busyIds.has(group.messageId)}
          onResolve={
            status === 'PENDING'
              ? (action) =>
                  void commands.run(group.messageId, () =>
                    resolveTierChatReports(group.messageId, action),
                  )
              : undefined
          }
        />
      ))}
    </ReportList>
  )
}

/** 신고 카드 목록의 틀 — 실패 배너·불러오는 중·오류·빈 목록·「더 보기」는 댓글·채팅이 같다. */
function ReportList({
  list,
  status,
  isEmpty,
  notice,
  children,
}: {
  list: {
    data: unknown
    isError: boolean
    refetch: () => unknown
    hasNextPage: boolean
    isFetchingNextPage: boolean
    fetchNextPage: () => unknown
  }
  status: TierReportStatus
  isEmpty: boolean
  notice: string | null
  children: ReactNode
}) {
  return (
    <>
      {notice !== null && <Banner tone="error" title={notice} role="alert" />}

      {list.data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px]">
            <AreaError area="신고 목록" onRetry={() => void list.refetch()} />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {TIER_MESSAGES.loading}
          </p>
        )
      ) : isEmpty ? (
        <p
          role="status"
          className="bg-surface text-secondary rounded-[12px] px-6 py-12 text-center text-[13px]"
        >
          {status === 'PENDING'
            ? TIER_MESSAGES.pendingEmpty
            : TIER_MESSAGES.resolvedEmpty}
        </p>
      ) : (
        <div className="flex flex-col gap-2.5">
          {children}
          {list.hasNextPage && (
            <LoadMoreButton
              isFetching={list.isFetchingNextPage}
              onClick={() => void list.fetchNextPage()}
            />
          )}
        </div>
      )}
    </>
  )
}
