import { useState, type ReactNode, type Ref } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import type { TierBoardSnapshot } from '@/schemas/tier-list'
import { LikeButton } from './LikeButton'
import { ShareButton } from './ShareButton'
import { ActivityLine, ViewerCount } from './TierBoardMeta'
import { TierBoardSettings } from './TierBoardSettings'
import { EyeIcon, LockIcon, PencilIcon } from './TierListIcons'
import { TierTitleEditor } from './TierTitleEditor'
import type { TierBoardLive } from './use-tier-board-live'

interface TierBoardHeaderProps {
  snapshot: TierBoardSnapshot
  live: TierBoardLive
  activityLineRef: Ref<HTMLParagraphElement>
}

function MineBadge() {
  const { t } = useTranslation()
  return (
    <span className="bg-brand-coral-soft text-brand-coral shrink-0 rounded-full px-2.5 py-0.5 text-sm font-bold">
      {t('tierList.board.mine')}
    </span>
  )
}

function StateBadge({ icon, label }: { icon: ReactNode; label: string }) {
  return (
    <span className="border-border text-secondary flex shrink-0 items-center gap-1 rounded-full border px-2 py-0.5 text-xs">
      {icon}
      {label}
    </span>
  )
}

function EditTitleButton({ onClick }: { onClick: () => void }) {
  const { t } = useTranslation()
  return (
    <IconButton
      label={t('tierList.title.edit')}
      variant="ghost"
      icon={<PencilIcon className="size-4.5" />}
      onClick={onClick}
    />
  )
}

/** PC 머리(시안 Main) — 목록으로 · 제목 · 내 티어표 배지와 연필 · 보는 사람 수 · 좋아요 · 공유 · 마지막 이동 줄. */
export function TierBoardDesktopHeader({
  snapshot,
  live,
  activityLineRef,
}: TierBoardHeaderProps) {
  const { t } = useTranslation()
  const [isEditing, setIsEditing] = useState(false)

  return (
    <>
      <Link
        to="/event/tierlists"
        className="text-secondary hover:text-primary flex items-center gap-1 self-start text-base"
      >
        <Icon icon="chevronLeft" size="sm" />
        {t('tierList.name')}
      </Link>
      <section className="bg-surface flex flex-wrap items-center gap-4 rounded-lg px-6 py-5">
        <div className="flex min-w-0 flex-1 basis-80 flex-col gap-2">
          {isEditing ? (
            <TierTitleEditor
              boardId={snapshot.boardId}
              title={snapshot.title}
              onClose={() => setIsEditing(false)}
            />
          ) : (
            <div className="flex flex-wrap items-center gap-2.5">
              <h1 className="font-heading text-primary text-2xl font-bold wrap-anywhere">
                {snapshot.title}
              </h1>
              {snapshot.isMine && <MineBadge />}
              {snapshot.isMine && (
                <EditTitleButton onClick={() => setIsEditing(true)} />
              )}
            </div>
          )}
          <div className="text-secondary flex flex-wrap items-center gap-4 text-base">
            <ViewerCount count={live.viewerCount} status={live.status} />
            {snapshot.isLocked ? (
              <span className="flex items-center gap-1.5">
                <LockIcon isOpen={false} className="size-4" />
                {t('tierList.board.locked')}
              </span>
            ) : (
              <span>{t('tierList.board.anyoneCanMove')}</span>
            )}
            {snapshot.isPrivate && (
              <span className="flex items-center gap-1.5">
                <EyeIcon isCrossed className="size-4" />
                {t('tierList.board.privateNote')}
              </span>
            )}
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          {snapshot.isMine && (
            <TierBoardSettings snapshot={snapshot} isCompact={false} />
          )}
          <LikeButton snapshot={snapshot} isCompact={false} />
          <ShareButton boardId={snapshot.boardId} />
        </div>
      </section>
      <ActivityLine
        lastMove={live.lastMove}
        items={snapshot.items}
        isPhone={false}
        lineRef={activityLineRef}
      />
    </>
  )
}

interface TierBoardPhoneHeaderProps extends TierBoardHeaderProps {
  /** 「댓글 N」 버튼 — 댓글 시트를 연다(SPEC-FDH-392-social-web). */
  commentsButton: ReactNode
  /** 머리줄 바로 아래(흐름 안)에 끼우는 설문 공지 띠(#237) — 아래는 미선정 칸, 위는 놓기 알림이라 남는 자리다. */
  notice?: ReactNode
}

/** 휴대폰 머리(시안 BoardMobile) — 위쪽 줄(뒤로·제목·공유)과 정보 판(보는 사람 수·마지막 이동·좋아요·댓글). */
export function TierBoardPhoneHeader({
  snapshot,
  live,
  activityLineRef,
  commentsButton,
  notice,
}: TierBoardPhoneHeaderProps) {
  const { t } = useTranslation()
  const [isEditing, setIsEditing] = useState(false)

  return (
    <>
      <header className="bg-surface border-border sticky top-0 z-10 flex h-14 items-center gap-1 border-b px-1">
        <Link
          to="/event/tierlists"
          aria-label={t('tierList.board.backToList')}
          className="text-primary flex size-11 shrink-0 items-center justify-center"
        >
          <Icon icon="chevronLeft" />
        </Link>
        <h1 className="text-primary min-w-0 flex-1 truncate text-base font-bold">
          {snapshot.title}
        </h1>
        {snapshot.isMine && (
          <EditTitleButton onClick={() => setIsEditing(true)} />
        )}
        <ShareButton boardId={snapshot.boardId} isIconOnly />
      </header>
      {isEditing && (
        <div className="bg-surface border-border border-b px-4 py-2">
          <TierTitleEditor
            boardId={snapshot.boardId}
            title={snapshot.title}
            onClose={() => setIsEditing(false)}
          />
        </div>
      )}
      {notice}
      <div className="bg-surface border-border flex flex-col gap-1.5 border-b px-4 py-2.5">
        <div className="flex flex-wrap items-center gap-2 text-sm">
          {snapshot.isMine && <MineBadge />}
          <ViewerCount count={live.viewerCount} status={live.status} />
          {!snapshot.isMine && (
            <>
              {snapshot.isLocked && (
                <StateBadge
                  icon={<LockIcon isOpen={false} className="size-3" />}
                  label={t('tierList.board.lockedBadge')}
                />
              )}
              {snapshot.isPrivate && (
                <StateBadge
                  icon={<EyeIcon isCrossed className="size-3" />}
                  label={t('tierList.board.privateBadge')}
                />
              )}
            </>
          )}
        </div>
        <ActivityLine
          lastMove={live.lastMove}
          items={snapshot.items}
          isPhone
          lineRef={activityLineRef}
        />
        <div className="flex flex-wrap gap-2">
          <LikeButton snapshot={snapshot} isCompact />
          {commentsButton}
          {snapshot.isMine && (
            <div className="ml-auto">
              <TierBoardSettings snapshot={snapshot} isCompact />
            </div>
          )}
        </div>
      </div>
    </>
  )
}
