import { useEffect, useMemo } from 'react'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import {
  chatConversationQueryOptions,
  latestChatConversationQueryOptions,
} from '@/api/chat'
import { isApiError } from '@/lib/api-client'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import { useChatPanelStore } from '@/stores/chat-panel-store'

/**
 * 패널이 이어 갈 대화와 그 턴 (SPEC-FDH-12-fe-panel §2 「대화 로딩 · 대화 목록 · 새 대화」).
 *
 * 기억한 대화 id가 있으면 그것으로, 없으면 목록의 최신 1건으로 연다. 기억한 id가 404
 * `conversation-not-found`면 버리고 목록의 최신 1건으로 **한 번** 다시 연다(다시 찾은 대화가 또
 * 404면 불러오기 실패로 둔다).
 *
 * 방문자는 입력 가능 여부(`canAsk`)도 여기서 읽는다 — 대화 로딩 응답과 목록 응답 중 늦게 받은 쪽이다.
 * 새 대화(기억한 id가 null)면 대화 로딩이 없어 목록을 읽는다.
 *
 * @param isActive 조회해도 되는가 — 패널이 열려 있고 로그인 여부가 확정됐을 때만이다. 그 전에는 챗봇
 *   API를 한 번도 부르지 않는다(회원 요청이 될 것을 방문자 요청으로 보내지 않는다).
 * @param isVisitor 비로그인 요청자인가.
 * @param isBusy 턴이 진행 중인가 — 그동안은 대화를 다시 읽지 않는다. 화면은 스트림이 그리고,
 *   턴이 끝나면 무효화된 조회가 저장본을 가져온다.
 */
export function useChatConversation(
  animeId: number,
  isActive: boolean,
  isVisitor: boolean,
  isBusy: boolean,
) {
  const stored = useChatPanelStore((state) => state.conversationIds[animeId])
  const forgetConversation = useChatPanelStore(
    (state) => state.forgetConversation,
  )
  const latest = useQuery({
    ...latestChatConversationQueryOptions(animeId),
    enabled:
      isActive && (stored === undefined || (isVisitor && stored === null)),
  })
  const conversationId =
    stored !== undefined
      ? stored
      : (latest.data?.conversation?.conversationId ?? null)
  const conversation = useInfiniteQuery({
    ...chatConversationQueryOptions(conversationId ?? ''),
    enabled: isActive && conversationId !== null && !isBusy,
  })

  const isRememberedGone =
    stored != null &&
    isApiError(conversation.error) &&
    conversation.error.status === 404 &&
    conversation.error.type === ERROR_TYPES.conversationNotFound
  useEffect(() => {
    if (isRememberedGone) forgetConversation(animeId)
  }, [isRememberedGone, animeId, forgetConversation])

  const pages = conversationId === null ? undefined : conversation.data?.pages
  // 쪽은 최신 → 더 오래된 순으로 쌓이고, 쪽 안의 턴은 오래된 → 최신 순이다.
  const turns = useMemo(
    () => (pages ? [...pages].reverse().flatMap((page) => page.turns) : []),
    [pages],
  )
  const isLatestSettled = stored !== undefined || latest.isSuccess
  const isError =
    (stored === undefined && latest.isError) ||
    (conversationId !== null && conversation.isError && !isRememberedGone)
  // 번호 없음(400)은 다시 시도해도 같다 — 「다시 시도」를 두지 않는다.
  const isUnidentified = [latest.error, conversation.error].some(
    (error) =>
      isApiError(error) && error.type === ERROR_TYPES.visitorUnidentified,
  )

  const loadedUsage = pages?.[0]?.usage ?? null
  const pageCanAsk =
    loadedUsage !== null && 'canAsk' in loadedUsage ? loadedUsage.canAsk : null
  const listCanAsk = latest.data?.canAsk ?? null
  const canAsk =
    pageCanAsk !== null &&
    (listCanAsk === null || conversation.dataUpdatedAt >= latest.dataUpdatedAt)
      ? { value: pageCanAsk, at: conversation.dataUpdatedAt }
      : listCanAsk !== null
        ? { value: listCanAsk, at: latest.dataUpdatedAt }
        : null

  return {
    conversationId,
    turns,
    /** 그 대화의 답변 기준 회차 — 대화가 없거나 턴이 없으면 null. */
    answerBasis: pages?.[0]?.conversation.answerBasis ?? null,
    /** 회원 사용량 — 방문자 대화면 null이다. */
    usage:
      loadedUsage !== null && 'remainingRatio' in loadedUsage
        ? loadedUsage
        : null,
    usageUpdatedAt: conversation.dataUpdatedAt,
    /** 방문자의 입력 가능 여부와 받은 시각 — 아직 모르면 null이다. */
    canAsk,
    isUnidentified,
    /** 이어 갈 대화가 확정되고(없음 포함) 그 턴까지 읽었는가 — 그래야 질문을 보낼 수 있다. */
    isReady:
      isLatestSettled && (conversationId === null || pages !== undefined),
    isError,
    retry: () => {
      if (stored === undefined && latest.isError) void latest.refetch()
      else void conversation.refetch()
    },
    older: {
      hasMore: conversationId !== null && conversation.hasNextPage,
      isFetching: conversation.isFetchingNextPage,
      fetch: () => void conversation.fetchNextPage(),
    },
  }
}
