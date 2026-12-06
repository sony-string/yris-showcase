import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { CommandEnqueueRequest } from '@/api/review'
import {
  confirmQuarantineHold,
  enqueueCommand,
  promoteViews,
} from '@/api/review'
import {
  REVIEW_MESSAGES,
  describeCancelApprovalFailure,
  describeHoldQuarantineFailure,
  describePromoteFailure,
} from './messages'

interface ViewActionsOptions {
  animeId: string
  viewKey: string
  onNotice: (message: string | null) => void
  /** 승인 취소가 끝나면 적재 폼이 재생성을 고른 채 이어 열린다(2호출 한 흐름). */
  onApprovalCanceled: () => void
  onEnqueued: () => void
  /** 적재 실패 — 값 교정 창이 열려 있으면 창 안에 알린다. 생략하면 작업대 알림 줄이다. */
  onEnqueueFailed?: (error: unknown) => void
  onBatchSettled: () => void
}

/**
 * 판정 조작과 **재조회 지도**.
 *
 * 이 화면에는 폴링이 없다 — 조작마다 무엇을 다시 읽는지가 최신화의 계약이고, 그 표가 이
 * 파일이다(아키텍처 문서의 재조회 지도 표와 같은 내용).
 *
 * - 승격(승인·일괄·검역 해제·승인 취소): 목록 + 뷰 계열 전부. 계약 함수가 요청 밖 뷰까지
 *   바꾸기 때문이다 — 번역 승인은 원어 형제를 동반 승인하고, 검역 해제는 같은 delta의 뷰를
 *   동반 해제한다. 뷰 계열을 통째로 낡음으로 표시해도 다시 나가는 요청은 지금 떠 있는 조회뿐이다.
 * - 검역 유지 확인: 상세만 — 어느 판의 상태도 바꾸지 않는다.
 * - 대표 판 지정: 목록 + 그 뷰. 목록 행의 상태는 대표 판의 상태라 탭 배지·일괄 건수가 따라 바뀐다.
 * - 명령 적재·취소: 그 뷰 명령 목록(개요 탭 카드 포함) + 목록 + 그 뷰 + 그 작품의 사실 목록. 미소화
 *   명령은 승인 가드와 일괄 자격의 재료이고, 원천 사실 명령은 사실 목록의 대기 표시다.
 */
export function useViewActions({
  animeId,
  viewKey,
  onNotice,
  onApprovalCanceled,
  onEnqueued,
  onEnqueueFailed,
  onBatchSettled,
}: ViewActionsOptions) {
  const queryClient = useQueryClient()

  function invalidateList() {
    return queryClient.invalidateQueries({ queryKey: ['views', animeId] })
  }
  /** 이 뷰의 상세·판 이력·열어 본 판 본문 — 같은 앞자리를 쓰므로 한 번에 낡음으로 표시한다. */
  function invalidateView() {
    return queryClient.invalidateQueries({ queryKey: ['view', viewKey] })
  }
  /** 뷰 계열 전부 — 요청 밖 뷰(원어 형제·같은 delta)가 함께 바뀌는 승격 뒤에 쓴다. */
  function invalidateAllViews() {
    return queryClient.invalidateQueries({ queryKey: ['view'] })
  }
  function invalidateCommands() {
    // 작품 앞자리까지만 — 이 뷰 명령 목록과 개요 탭의 작품 전체 명령 카드가 함께 낡는다.
    return queryClient.invalidateQueries({
      queryKey: ['anime', Number(animeId), 'pending-commands'],
    })
  }

  function refetchAfterPromote() {
    void invalidateList()
    void invalidateAllViews()
  }

  const approve = useMutation({
    mutationFn: () => promoteViews([viewKey], 'approved'),
    onSuccess: () => onNotice(null),
    onError: (error) => onNotice(describePromoteFailure(error, false)),
    // 성공이든 409든 재조회한다 — 낡은 화면으로 남지 않는 것이 최신화 계약이다.
    onSettled: refetchAfterPromote,
  })

  const batchApprove = useMutation({
    mutationFn: (viewKeys: string[]) => promoteViews(viewKeys, 'approved'),
    onSuccess: () => onNotice(null),
    onError: (error) => onNotice(describePromoteFailure(error, true)),
    onSettled: () => {
      refetchAfterPromote()
      onBatchSettled()
    },
  })

  const releaseQuarantine = useMutation({
    mutationFn: () => promoteViews([viewKey], 'validated', '검역 해제'),
    onSuccess: () => onNotice(null),
    onError: (error) => onNotice(describePromoteFailure(error, false)),
    onSettled: refetchAfterPromote,
  })

  const holdQuarantine = useMutation({
    mutationFn: () => confirmQuarantineHold(viewKey),
    onSuccess: () => onNotice(null),
    onError: (error) => onNotice(describeHoldQuarantineFailure(error)),
    onSettled: () => {
      void queryClient.invalidateQueries({
        queryKey: ['view', viewKey],
        exact: true,
      })
    },
  })

  const cancelApproval = useMutation({
    mutationFn: () => promoteViews([viewKey], 'draft', '승인 취소'),
    onSuccess: () => {
      onNotice(null)
      onApprovalCanceled()
    },
    onError: (error) => onNotice(describeCancelApprovalFailure(error)),
    onSettled: refetchAfterPromote,
  })

  function refetchAfterCommandChange() {
    void invalidateCommands()
    void invalidateList()
    void invalidateView()
    void queryClient.invalidateQueries({
      queryKey: ['anime', Number(animeId), 'facts'],
    })
  }

  const enqueue = useMutation({
    mutationFn: (request: CommandEnqueueRequest) => enqueueCommand(request),
    onSuccess: () => {
      onNotice(REVIEW_MESSAGES.commandEnqueued)
      onEnqueued()
    },
    onError: (error) =>
      onEnqueueFailed
        ? onEnqueueFailed(error)
        : onNotice(REVIEW_MESSAGES.commandEnqueueFailed),
    onSettled: refetchAfterCommandChange,
  })

  function refetchAfterActiveVersion() {
    void invalidateList()
    void invalidateView()
  }

  return {
    approve,
    batchApprove,
    releaseQuarantine,
    holdQuarantine,
    cancelApproval,
    enqueue,
    refetchAfterCommandChange,
    refetchAfterActiveVersion,
  }
}
