import { Button } from '@astryxdesign/core'
import { REVIEW_MESSAGES } from './messages'

interface ComposerLaunchRowProps {
  areShortcutsEnabled: boolean
  isPicking: boolean
  /** 값 교정을 열 수 없는 이유 — 있으면 입구를 비활성으로 두고 그 문면을 안내한다(수집 블록·고칠 카드 없음). */
  correctionDisabledReason?: string | null
  /** 재번역을 열 수 없는 이유 — 원어 뷰에는 지울 번역이 없다. */
  retranslateDisabledReason?: string | null
  onOpen: (commandType: string) => void
  onTogglePicking: () => void
}

/**
 * 명령 적재의 입구.
 *
 * 값 교정만 폼이 아니라 프리뷰 지목 모드를 연다 — 누르면 버튼이 「지목 취소」로 바뀌고 그 아래
 * 안내가 서며, 프리뷰에서 카드를 고른 뒤에야 값 교정 폼이 열린다.
 */
export function ComposerLaunchRow({
  areShortcutsEnabled,
  isPicking,
  correctionDisabledReason = null,
  retranslateDisabledReason = null,
  onOpen,
  onTogglePicking,
}: ComposerLaunchRowProps) {
  return (
    <div className="flex flex-col gap-2">
      <div className="grid grid-cols-3 gap-2">
        <Button
          variant="secondary"
          size="sm"
          label={areShortcutsEnabled ? '블록 재생성 (R)' : '블록 재생성'}
          onClick={() => onOpen('block_regen')}
        />
        <Button
          variant="secondary"
          size="sm"
          label="재번역"
          isDisabled={retranslateDisabledReason !== null}
          onClick={() => onOpen('retranslate')}
        />
        <Button
          variant={isPicking ? 'primary' : 'secondary'}
          size="sm"
          label={isPicking ? '지목 취소' : '값 교정'}
          isDisabled={correctionDisabledReason !== null}
          onClick={onTogglePicking}
        />
      </div>
      {isPicking && (
        <p className="text-secondary text-[12px]">{REVIEW_MESSAGES.pickCard}</p>
      )}
      {retranslateDisabledReason && (
        <p className="text-secondary text-[12px]">
          {retranslateDisabledReason}
        </p>
      )}
      {correctionDisabledReason && (
        <p className="text-secondary text-[12px]">{correctionDisabledReason}</p>
      )}
    </div>
  )
}
