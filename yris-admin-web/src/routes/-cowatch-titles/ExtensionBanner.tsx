import { COWATCH_MESSAGES } from './messages'
import { BUTTON, Banner } from './ui'
import type { NetflixExtension } from './use-netflix-extension'

const BANNER_TITLE = {
  missing: COWATCH_MESSAGES.extensionMissing,
  outdated: COWATCH_MESSAGES.extensionOutdated,
  disabled: COWATCH_MESSAGES.extensionDisabled,
} as const

/**
 * ② 맨 위 어드민 확장 상태 칸(SPEC-FDH-230-web §3.5) — 확장이 없거나, 업데이트가 필요하거나, 툴바
 * 팝업에서 꺼졌을 때(SD-29)만 선다. 그동안 넷플릭스 버튼은 각 자리에서 꺼진다. 확인 중에는 배너 없이
 * 버튼만 꺼 둔다.
 *
 * 설치는 스토어 없이 개발자 모드 로드다(SPEC-FDH-230-ext §6, 레포 `yris-admin-extension`). 다시
 * 로드하거나 켠 뒤 「다시 확인」을 누르면 화면을 새로 읽지 않고 이어서 쓴다.
 */
export function ExtensionBanner({
  extension,
}: {
  extension: NetflixExtension
}) {
  const { status } = extension
  if (status !== 'missing' && status !== 'outdated' && status !== 'disabled') {
    return null
  }
  const isMissing = status === 'missing'

  return (
    <Banner tone="warn" title={BANNER_TITLE[status]}>
      <div className="flex flex-wrap items-center gap-2">
        {isMissing && (
          <p>
            크롬 확장 프로그램 관리(chrome://extensions)에서 개발자 모드를 켜고,
            yris-admin-extension에서 <code>npm run build</code>로 만든{' '}
            <code>dist</code>를 압축해제된 확장 프로그램으로 로드해 주세요
          </p>
        )}
        <button
          type="button"
          className={BUTTON.small}
          onClick={extension.recheck}
        >
          {COWATCH_MESSAGES.extensionRecheck}
        </button>
      </div>
    </Banner>
  )
}
