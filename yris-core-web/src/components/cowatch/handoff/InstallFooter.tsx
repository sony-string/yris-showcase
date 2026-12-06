import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import type { InstallNotice, InstallView } from '@/hooks/use-install-flow'
import type { HandoffTarget } from '@/lib/cowatch-handoff-target'

interface InstallFooterProps {
  view: InstallView
  targetKind: HandoffTarget['kind']
  notice: InstallNotice
  /** 결과 줄과 화면별 안내 사이에 끼우는 묶음 — 설치 필요(방 대상)의 「채팅방만 이용하기」. */
  chatOnly?: ReactNode
  /**
   * 회원인가 — 아니면(비회원·신원 확정 전) 로그인을 말하는 안내를 뺀다: 업데이트 안내의 「로그인은 그대로예요」,
   * 업데이트 실패의 「다시 로그인할 필요는 없어요」 알약, 새로고침 필요의 로그인 문장.
   */
  isMember: boolean
}

const NOTICE_KEYS = {
  'not-found': 'cowatch.install.notFound',
  'still-outdated': 'cowatch.install.stillOutdated',
} as const

/**
 * 설치 안내 버튼 아래 줄 — 「다시 확인」 결과 한 줄(`role="status"`)과 화면별 안내. 버튼 줄과 첫 줄 사이는
 * 16px이다(틀의 칸 간격 24px에서 8px을 당긴다).
 *
 * 「채팅방만 이용하기」 묶음이 오면 결과 줄 다음에 두고, 화면별 안내는 그 아래 20px로 내린다.
 *
 * 결과 줄은 비어 있어도 문서에 둔다 — 읽기 프로그램이 처음부터 있는 상태 영역의 변화만 읽는다. 비었을 때는
 * 화면에서만 숨겨 높이를 차지하지 않는다(결과가 생기면 그 아래 줄이 밀린다).
 */
export function InstallFooter({
  view,
  targetKind,
  notice,
  chatOnly,
  isMember,
}: InstallFooterProps) {
  const { t } = useTranslation()
  const footnote = footnoteKey(view, targetKind, isMember)

  if (view === 'confirmed') return null
  return (
    <div className="-mt-2 flex flex-col items-center gap-3">
      {view === 'update-failed' && isMember && (
        <p className="border-border bg-surface text-primary inline-flex items-center gap-1.5 rounded-full border px-3 py-1.5 text-sm font-bold">
          <Icon icon="info" size="sm" color="secondary" />
          {t('cowatch.install.updateFailed.signedIn')}
        </p>
      )}
      <p
        role="status"
        className={
          notice === null ? 'sr-only' : 'text-primary text-sm font-bold'
        }
      >
        {notice !== null && t(NOTICE_KEYS[notice])}
      </p>
      {/* 칸 간격 12px에 8px을 더해 화면별 안내까지 20px이다. */}
      {chatOnly !== undefined && <div className="mb-2 w-full">{chatOnly}</div>}
      {footnote !== null && (
        <p className="text-secondary text-[13px]">{t(footnote)}</p>
      )}
    </div>
  )
}

function footnoteKey(
  view: InstallView,
  targetKind: HandoffTarget['kind'],
  isMember: boolean,
): string | null {
  switch (view) {
    case 'install':
      return 'cowatch.install.missing.footnote'
    case 'update':
      return isMember
        ? 'cowatch.install.update.footnote'
        : 'cowatch.install.update.footnoteGuest'
    case 'updating':
      return 'cowatch.install.updating.footnote'
    case 'reload':
      if (targetKind === 'room') {
        return isMember
          ? 'cowatch.install.reload.footnote'
          : 'cowatch.install.reload.footnoteGuest'
      }
      return isMember ? 'cowatch.install.reload.footnoteOther' : null
    default:
      return null
  }
}
