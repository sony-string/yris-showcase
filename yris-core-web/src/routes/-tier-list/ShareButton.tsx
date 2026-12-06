import { useRef, useState, type MouseEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { IconButton } from '@astryxdesign/core/IconButton'
import { currentLanguage } from '@/lib/i18n'
import { shareUrl } from '@/lib/share-link'
import { ShareCopyFallback } from './ShareCopyFallback'
import { CheckIcon, ShareIcon } from './TierListIcons'

/**
 * 공유 주소 — `share_lang`은 공유한 사람의 화면 언어로, 서버가 미리보기 문구의 언어를 고르는 데만 쓴다(LD-13).
 * 웹은 이 값을 읽지 않는다 — `lang`으로 실으면 받은 사람의 화면 언어까지 바뀐다.
 */
export function tierShareUrl(boardId: string): string {
  return shareUrl(
    `/event/tierlists/${encodeURIComponent(boardId)}?share_lang=${currentLanguage()}`,
  )
}

/** 복사 결과 — 됐으면 누름마다 다른 `key`라, 말풍선이 떠 있을 때 다시 눌러도 처음부터 다시 뜬다. */
type CopyResult = { kind: 'copied'; key: number } | { kind: 'failed' }

interface ShareButtonProps {
  boardId: string
  isIconOnly?: boolean
}

/**
 * 티어표 「공유하기」 — 공유 창 없이 바로 공유 링크를 복사한다(SPEC-FDH-392-board-web §2 「티어표 화면」).
 *
 * 됐다는 표시는 누른 자리에 둔다 — 아이콘이 체크로 바뀌고 버튼 바로 아래에 「링크를 복사했어요」 말풍선이 튀어
 * 올랐다가 1.8초 뒤 사라지며, 말풍선이 사라지면(animationend) 아이콘도 돌아온다. 화면 아래 알림 막대를 쓰지 않는
 * 이유: 누른 자리(머리 오른쪽 위)에서 멀고, 그 자리에는 PC 홍보 띠와 휴대폰 미선정 칸이 있다. 복사가 막히면 링크를
 * 골라 둔 칸을 띄워 직접 복사하게 한다.
 */
export function ShareButton({ boardId, isIconOnly = false }: ShareButtonProps) {
  const { t } = useTranslation()
  const [result, setResult] = useState<CopyResult | null>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const isCopied = result?.kind === 'copied'

  async function handleShareClick(event: MouseEvent<HTMLButtonElement>) {
    const key = event.timeStamp
    // 누른 처리기에서 기다림 없이 바로 부른다 — 사파리는 사용자 동작에서 벗어난 클립보드 쓰기를 거절한다.
    try {
      await navigator.clipboard.writeText(tierShareUrl(boardId))
      setResult({ kind: 'copied', key })
    } catch {
      setResult({ kind: 'failed' })
    }
  }

  function handleFallbackClose(shouldReturnFocus: boolean) {
    setResult(null)
    if (shouldReturnFocus) buttonRef.current?.focus()
  }

  const label = t('tierList.share.label')
  const icon = isCopied ? (
    <CheckIcon className="size-4.5" />
  ) : (
    <ShareIcon className="size-4.5" />
  )
  return (
    <span className="relative inline-flex">
      {isIconOnly ? (
        <IconButton
          ref={buttonRef}
          label={label}
          variant="ghost"
          icon={icon}
          onClick={handleShareClick}
        />
      ) : (
        <Button
          ref={buttonRef}
          label={label}
          icon={icon}
          size="lg"
          onClick={handleShareClick}
        />
      )}
      {/* 알림 영역은 늘 두고 내용만 바꾼다 — 영역이 문구와 함께 생기면 스크린리더가 읽지 않는 경우가 많다. 휴대폰은
          위쪽 줄 오른쪽 끝 버튼이라 말풍선을 오른쪽 끝에 맞춰 화면 밖으로 나가지 않게 한다. */}
      <span
        role="status"
        className={`pointer-events-none absolute top-full z-30 pt-2 ${isIconOnly ? 'right-0' : 'left-1/2 -translate-x-1/2'}`}
      >
        {isCopied && (
          <span
            key={result.key}
            onAnimationEnd={() => setResult(null)}
            className={`border-border bg-surface shadow-chat-nudge text-primary motion-safe:animate-tier-tap-hint motion-reduce:animate-tier-tap-hint-fade relative block rounded-lg border px-3 py-1.5 text-sm font-bold whitespace-nowrap ${isIconOnly ? 'origin-top-right' : 'origin-top'}`}
          >
            {t('tierList.share.copied')}
            {/* 꼬리 — 버튼 가운데를 가리킨다. 휴대폰 버튼은 32px 정사각이라 오른쪽 끝에서 16px다. */}
            <span
              aria-hidden
              className={`border-border bg-surface absolute -top-1.5 size-3 rotate-135 border-b border-l ${isIconOnly ? 'right-4 translate-x-1/2' : 'left-1/2 -translate-x-1/2'}`}
            />
          </span>
        )}
      </span>
      {result?.kind === 'failed' && (
        <ShareCopyFallback
          url={tierShareUrl(boardId)}
          onClose={handleFallbackClose}
        />
      )}
    </span>
  )
}
