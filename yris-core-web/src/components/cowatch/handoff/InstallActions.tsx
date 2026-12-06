import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { Button } from '@astryxdesign/core/Button'
import type { InstallView } from '@/hooks/use-install-flow'
import { storeUrl } from '@/lib/cowatch-extension-update'
import type { HandoffTarget } from '@/lib/cowatch-handoff-target'
import { browserNavigation } from '@/lib/navigation'
import { SECONDARY_SURFACE } from '../modal-styles'
import { HANDOFF_BUTTON, PRIMARY_LINK, SECONDARY_LINK } from './handoff-styles'
import { ChatIcon } from './HandoffIcons'

interface InstallActionsProps {
  view: InstallView
  targetKind: HandoffTarget['kind']
  /** 만들던 방의 입력값이 남아 있는가 — 없으면 「방 만들기로」. */
  hasDraft: boolean
  isChecking: boolean
  isJoinPending: boolean
  onRecheck: () => void
  onUpdate: () => void
  onJoin: () => void
}

const SECONDARY_BUTTON = `${HANDOFF_BUTTON} ${SECONDARY_SURFACE}`

/** 설치 안내 화면 상태별 버튼 줄(SPEC §3.3). */
export function InstallActions({
  view,
  targetKind,
  hasDraft,
  isChecking,
  isJoinPending,
  onRecheck,
  onUpdate,
  onJoin,
}: InstallActionsProps) {
  const { t } = useTranslation()

  switch (view) {
    case 'install':
      return (
        <>
          <StoreLink />
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.install.missing.recheck')}
            isLoading={isChecking}
            className={SECONDARY_BUTTON}
            onClick={onRecheck}
          />
        </>
      )
    case 'update':
      return (
        <>
          <Button
            type="button"
            variant="primary"
            label={t('cowatch.install.update.now')}
            className={HANDOFF_BUTTON}
            onClick={onUpdate}
          />
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.install.recheck')}
            isLoading={isChecking}
            className={SECONDARY_BUTTON}
            onClick={onRecheck}
          />
        </>
      )
    case 'updating':
      return (
        <Button
          type="button"
          variant="primary"
          label={t('cowatch.install.updating.button')}
          isDisabled
          className={HANDOFF_BUTTON}
        />
      )
    case 'update-failed':
      return (
        <>
          <StoreLink />
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.install.recheck')}
            isLoading={isChecking}
            className={SECONDARY_BUTTON}
            onClick={onRecheck}
          />
        </>
      )
    case 'reload':
      return (
        <Button
          type="button"
          variant="primary"
          label={t('cowatch.install.reload.button')}
          className={HANDOFF_BUTTON}
          onClick={() => browserNavigation.reload()}
        />
      )
    case 'confirmed':
      return (
        <ConfirmedActions
          targetKind={targetKind}
          hasDraft={hasDraft}
          isJoinPending={isJoinPending}
          onJoin={onJoin}
        />
      )
  }
}

/** 크롬 웹 스토어 확장 상세를 새 탭으로 연다 — 확장 ID가 비었으면 그리지 않는다. */
function StoreLink() {
  const { t } = useTranslation()
  const href = storeUrl()

  if (href === null) return null
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className={PRIMARY_LINK}
      onClick={() => track('extension_store_click', { click_from: 'install' })}
    >
      {t('cowatch.install.store')}
    </a>
  )
}

/** 설치 확인(W11) — 방이면 입장, 만들던 방이면 만들기로, 대상이 없으면 목록으로. */
function ConfirmedActions({
  targetKind,
  hasDraft,
  isJoinPending,
  onJoin,
}: Pick<
  InstallActionsProps,
  'targetKind' | 'hasDraft' | 'isJoinPending' | 'onJoin'
>) {
  const { t } = useTranslation()

  if (targetKind === 'none') {
    return (
      <Link to="/cowatch" className={PRIMARY_LINK}>
        {t('cowatch.handoffTarget.toList')}
      </Link>
    )
  }
  return (
    <>
      {targetKind === 'room' ? (
        <Button
          type="button"
          variant="primary"
          label={t('cowatch.install.confirmed.join')}
          isDisabled={isJoinPending}
          className={HANDOFF_BUTTON}
          onClick={onJoin}
        />
      ) : (
        <Link
          to="/cowatch"
          search={{ create: 1 }}
          className={PRIMARY_LINK}
          onClick={() => track('cowatch_create_open', { open_from: 'install' })}
        >
          {t(
            hasDraft
              ? 'cowatch.install.confirmed.resumeCreate'
              : 'cowatch.install.confirmed.startCreate',
          )}
        </Link>
      )}
      <Link to="/cowatch" className={SECONDARY_LINK}>
        {t('cowatch.handoffTarget.list')}
      </Link>
    </>
  )
}

/**
 * 설치 안내(W10)의 「채팅방만 이용하기」 — 확장을 설치하지 않고 그 방에 채팅으로만 참여한다(영상은 맞춰지지
 * 않는다). 방 대상일 때만 설치 버튼 줄 바로 아래(다시 확인 결과 줄 다음)에 둔다: 「또는」 구분선 → 12px →
 * 테두리가 또렷한 보조 버튼(말풍선) → 6px → 설명. 누르면 그 방에 들어간 뒤 웹 채팅 화면으로 간다.
 */
export function ChatOnlyAction({
  isPending,
  onChatOnly,
}: {
  isPending: boolean
  onChatOnly: () => void
}) {
  const { t } = useTranslation()

  return (
    <div className="flex w-full flex-col items-center">
      <div className="flex w-84 max-w-full items-center gap-3">
        <span aria-hidden className="bg-border-strong/60 h-px flex-1" />
        <span className="text-secondary text-[13px]">
          {t('cowatch.install.chatOnly.or')}
        </span>
        <span aria-hidden className="bg-border-strong/60 h-px flex-1" />
      </div>
      <Button
        type="button"
        variant="secondary"
        label={t('cowatch.install.chatOnly.button')}
        icon={<ChatIcon className="size-5" />}
        isDisabled={isPending}
        isLoading={isPending}
        className={`${HANDOFF_BUTTON} border-border-strong bg-surface mt-3 border`}
        onClick={onChatOnly}
      />
      <p className="text-secondary mt-1.5 text-[13px]">
        {t('cowatch.install.chatOnly.description')}
      </p>
    </div>
  )
}
