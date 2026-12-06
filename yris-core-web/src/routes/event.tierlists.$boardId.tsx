import { useState } from 'react'
import { createFileRoute, Link, useRouter } from '@tanstack/react-router'
import { useSuspenseQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { Button } from '@astryxdesign/core/Button'
import { tierBoardQueryOptions } from '@/api/tier-list'
import { NoticeSnackbarBand } from '@/components/notice-snackbar/NoticeSnackbarBand'
import { useDocumentHead } from '@/hooks/use-document-head'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { isApiError } from '@/lib/api-client'
import { ensureBootSession } from '@/lib/boot-session'
import { currentLanguage } from '@/lib/i18n'
import {
  ensureTierIdentity,
  useTierDisplayName,
} from './-tier-list/tier-identity'
import { TierBoardDnd } from './-tier-list/TierBoardDnd'
import { TierChatPanel } from './-tier-list/TierChatPanel'
import type { TierPanel } from './-tier-list/TierLanes'
import {
  TierBoardDesktopHeader,
  TierBoardPhoneHeader,
} from './-tier-list/TierBoardHeader'
import {
  TierCommentsButton,
  TierCommentsSection,
  TierCommentsSheet,
} from './-tier-list/TierComments'
import { useTierBoardLive } from './-tier-list/use-tier-board-live'
import { useOnScreen } from './-tier-list/use-on-screen'
import { useTierChat } from './-tier-list/use-tier-chat'
import { useTierCommentFeed } from './-tier-list/use-tier-comment-feed'

/**
 * 주소 쿼리 — `q`는 미선정 칸 검색어, `share_lang`은 공유 주소에 붙은 미리보기 언어다(서버가 읽는다). 검색어를
 * 주소에 적을 때 `share_lang`이 지워지지 않게 둘 다 받는다.
 */
const tierBoardSearchSchema = z.object({
  q: z.string().optional(),
  share_lang: z.string().optional(),
})

/**
 * `/event/tierlists/$boardId` — 티어표 하나(SPEC-FDH-392-board-web · SPEC-FDH-392-social-web).
 *
 * 부팅 세션을 기다린 뒤 로더가 방문자 번호·비회원 기본 이름을 먼저 준비한다 — 스냅샷의 `isMine`은 계정과 방문자 번호로,
 * `liked`는 방문자 번호로 갈리고, 스냅샷은 다시 받지 않아 토큰 없이 받은 값이 그대로 남는다.
 */
export const Route = createFileRoute('/event/tierlists/$boardId')({
  validateSearch: tierBoardSearchSchema,
  beforeLoad: async ({ search }) => {
    await ensureBootSession(search.auth === undefined)
  },
  loader: async ({ context, params }) => {
    await ensureTierIdentity(context.queryClient, currentLanguage())
    await context.queryClient.ensureQueryData(
      tierBoardQueryOptions(params.boardId),
    )
  },
  errorComponent: TierBoardRouteError,
  component: TierBoardRoute,
})

function TierBoardRoute() {
  const { boardId } = Route.useParams()
  // 다른 티어표로 곧장 옮기면 라우트 컴포넌트가 남는다 — 티어표마다 새로 그려 앞 티어표의 실시간 상태가 따라오지 않게 한다.
  return <TierBoardScreen key={boardId} boardId={boardId} />
}

function TierBoardScreen({ boardId }: { boardId: string }) {
  const { t } = useTranslation()
  const { data: snapshot } = useSuspenseQuery(tierBoardQueryOptions(boardId))
  useDocumentHead({
    title: t('meta.tierBoard.title', { title: snapshot.title }),
    isIndexable: false,
  })
  const isPhone = usePhoneLayout()
  const { displayName, isResolved } = useTierDisplayName()
  const feed = useTierCommentFeed(boardId)
  const chat = useTierChat()
  const live = useTierBoardLive({
    snapshot,
    displayName,
    isReady: isResolved,
    onComment: feed.handleCommentEvent,
    onChat: chat.receive,
    onChatRejected: chat.reject,
  })
  const [isCommentsOpen, setIsCommentsOpen] = useState(false)
  const [isDragging, setIsDragging] = useState(false)
  // 휴대폰 머리(h-14)는 화면 위에 붙어 있어 그 뒤로 들어간 줄은 안 보인다.
  const [activityLineRef, isActivityLineOnScreen] = useOnScreen(
    isPhone ? '-56px 0px 0px 0px' : '0px',
  )
  const comments = { boardId, commentCount: snapshot.commentCount, feed }

  const panel: TierPanel = {
    tab: chat.tab,
    onTabChange: chat.setTab,
    unread: chat.unread,
    renderChat: (onFocusChange) => (
      <TierChatPanel
        boardId={boardId}
        chat={chat}
        displayName={displayName}
        isConnected={live.status === 'connected'}
        isPhone={isPhone}
        onSend={live.sendChat}
        onFocusChange={onFocusChange}
      />
    ),
  }

  if (isPhone) {
    // 사이트 머리·바닥은 셸이 `data-page`로 숨긴다. 아래 여백은 바닥에 붙은 미선정 칸 자리다.
    return (
      <div
        data-page="tier-board"
        className="-mx-4 -my-8 flex flex-col pb-96 lg:-mx-12"
      >
        <TierBoardPhoneHeader
          snapshot={snapshot}
          live={live}
          activityLineRef={activityLineRef}
          commentsButton={
            <TierCommentsButton
              {...comments}
              onOpen={() => setIsCommentsOpen(true)}
            />
          }
          // 설문 공지(#237) — 휴대폰은 머리줄 아래 띠다. 끄는 동안은 가리되 자리는 남긴다(줄이 손가락 밑에서 밀리지 않게).
          notice={
            <div
              className={isDragging ? 'invisible' : undefined}
              inert={isDragging}
            >
              <NoticeSnackbarBand />
            </div>
          }
        />
        <div className="px-3 pt-3">
          <TierBoardDnd
            live={live}
            items={snapshot.items}
            size="phone"
            isActivityLineOnScreen={isActivityLineOnScreen}
            isLocked={snapshot.isLocked}
            panel={panel}
            onDraggingChange={setIsDragging}
          />
        </div>
        {isCommentsOpen && (
          <TierCommentsSheet
            {...comments}
            onClose={() => setIsCommentsOpen(false)}
          />
        )}
      </div>
    )
  }
  return (
    <div data-page="tier-board" className="flex w-full flex-col gap-4">
      <TierBoardDesktopHeader
        snapshot={snapshot}
        live={live}
        activityLineRef={activityLineRef}
      />
      <TierBoardDnd
        live={live}
        items={snapshot.items}
        size="desktop"
        isActivityLineOnScreen={isActivityLineOnScreen}
        isLocked={snapshot.isLocked}
        panel={panel}
      />
      <TierCommentsSection {...comments} />
    </div>
  )
}

/** 없는 티어표는 목록으로 보내고, 그 밖의 실패는 다시 시도다. */
function TierBoardRouteError({ error }: { error: unknown }) {
  const { t } = useTranslation()
  const router = useRouter()
  const isNotFound = isApiError(error) && error.status === 404
  useDocumentHead({
    title: t(isNotFound ? 'tierList.notFound.title' : 'meta.error.title'),
    isIndexable: false,
  })

  return (
    <section
      data-page="tier-list"
      className="mx-auto flex max-w-md flex-col items-center gap-4 py-16 text-center"
    >
      <h1 className="text-primary text-xl font-bold">
        {t(
          isNotFound ? 'tierList.notFound.title' : 'tierList.board.loadFailed',
        )}
      </h1>
      {isNotFound ? (
        <Link
          to="/event/tierlists"
          className="border-border-strong text-primary hover:bg-overlay-hover rounded-md border px-4 py-2 text-base"
        >
          {t('tierList.notFound.toList')}
        </Link>
      ) : (
        <Button
          label={t('tierList.retry')}
          onClick={() => void router.invalidate()}
        />
      )}
    </section>
  )
}
