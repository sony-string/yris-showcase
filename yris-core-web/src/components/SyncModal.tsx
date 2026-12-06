import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Banner } from '@astryxdesign/core/Banner'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'

/**
 * 읽음 이력 동기화 모달 3상태 (SPEC-FDH-121-progress-fe §3 · Figma `💻 FDH-28 Auth`의 `SyncModal`).
 *
 * **문구를 짓지 않는다** — KO 정본·EN 확정본은 SPEC-FDH-28-auth-fe §9 문구 표가 이미 확정해
 * 번들에 깔아 뒀다(D-56 — 문구 표는 한 자리). 이 컴포넌트는 `sync.*` 키를 소비만 한다.
 *
 * `state`는 **파생값이 아니라 호출자가 든 진행 상태**다(`use-sync-modal.ts`). 모달이 자기
 * 상태를 들면 제출 중 재제출 차단·실패 후 로컬 보존 같은 판정이 화면 안으로 숨어 버린다.
 *
 * 배치·구조는 `AuthModal`을 그대로 따른다(폭 400, 중앙 정렬 히어로, 전폭 버튼, 우상단 닫기 칩)
 * — 같은 앱의 같은 층위 모달이라 새 형태를 만들 이유가 없다.
 */

export type SyncModalState = 'prompt' | 'done' | 'closeWarn'

interface SyncModalProps {
  state: SyncModalState
  isSubmitting: boolean
  /** 실패 안내 문구 키. 없으면 배너를 렌더하지 않는다. */
  errorKey: string | null
  /** 재시도를 제공하는가 — **400은 false**다(같은 스냅샷의 재전송은 결과가 같다 · 케이스 20). */
  canRetry: boolean
  /** 서버가 건너뛴 항목 수. 0이면 완료 화면에 제외 안내를 싣지 않는다. */
  skippedCount: number
  onSubmit: () => void
  onFinish: () => void
  onRequestClose: () => void
  onDiscard: () => void
  onCancelClose: () => void
}

export function SyncModal({
  state,
  isSubmitting,
  errorKey,
  canRetry,
  skippedCount,
  onSubmit,
  onFinish,
  onRequestClose,
  onDiscard,
  onCancelClose,
}: SyncModalProps) {
  const { t } = useTranslation()
  const titleId = useId()

  const isCloseWarn = state === 'closeWarn'
  const titleKey = isCloseWarn
    ? 'sync.closeWarn.title'
    : state === 'done'
      ? 'sync.done.title'
      : 'sync.prompt.title'
  const descriptionKey = isCloseWarn
    ? 'sync.closeWarn.body'
    : state === 'done'
      ? 'sync.done.description'
      : 'sync.prompt.description'

  return (
    <Dialog
      isOpen
      aria-labelledby={titleId}
      // `form`이라 배경 클릭으로 닫히지 않는다 — 거부는 반드시 경고의 확인을 거친다(케이스 23).
      purpose="form"
      width={400}
      maxHeight="calc(100dvh - 3rem)"
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        // ESC·네이티브 닫힘 요청도 **닫지 않고 경고로 보낸다**. 여기서 그냥 닫으면 로컬이
        // 남은 채 모달만 사라져, 다음 진입에 다시 뜨는 유령이 된다(§2 우회 경로 없음).
        if (!isOpen) onRequestClose()
      }}
    >
      <div className="relative flex flex-col gap-6 overflow-y-auto overscroll-none px-8 pt-6 pb-8">
        <header className="flex flex-col items-center gap-3">
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-11 object-contain"
          />
          <h2
            id={titleId}
            className="font-heading text-primary text-center text-2xl leading-snug font-bold whitespace-pre-line"
          >
            {t(titleKey)}
          </h2>
          <p className="text-secondary text-center text-sm whitespace-pre-line">
            {t(descriptionKey)}
          </p>
        </header>

        {errorKey && (
          <Banner status="error" title={t(errorKey)} container="section" />
        )}

        {state === 'prompt' && (
          <p className="text-secondary text-sm whitespace-pre-line">
            {t('sync.prompt.note')}
          </p>
        )}

        {state === 'done' && skippedCount > 0 && (
          <Banner
            status="info"
            title={t('sync.done.skipped', { count: skippedCount })}
            container="section"
          />
        )}

        {state === 'prompt' &&
          // 재시도 없는 실패(400)에서는 실행 버튼 자체를 걷는다 — 눌러도 결과가 같은 버튼을
          // 남겨 두면 사용자가 같은 실패를 반복한다.
          canRetry && (
            <Button
              variant="primary"
              type="button"
              width="100%"
              label={t('sync.prompt.submit')}
              isLoading={isSubmitting}
              isDisabled={isSubmitting}
              onClick={onSubmit}
            />
          )}

        {state === 'done' && (
          <Button
            variant="primary"
            type="button"
            width="100%"
            label={t('sync.done.submit')}
            onClick={onFinish}
          />
        )}

        {isCloseWarn && (
          <div className="flex gap-3">
            <Button
              variant="secondary"
              type="button"
              width="100%"
              label={t('common.cancel')}
              onClick={onCancelClose}
            />
            <Button
              variant="primary"
              type="button"
              width="100%"
              label={t('common.confirm')}
              onClick={onDiscard}
            />
          </div>
        )}

        {/*
          우상단 원형 닫기 칩. DOM에서 맨 뒤에 두는 이유는 `AuthModal`과 같다 — 앞에 두면
          열자마자 닫기 버튼에 포커스가 잡힌다.

          경고 상태에서는 렌더하지 않는다: 경고가 곧 닫기 확인이라, 그 위에 또 닫기를 두면
          "확인 없이 닫기"라는 우회로가 생긴다.
        */}
        {!isCloseWarn && (
          <span className="absolute top-3 right-3">
            <IconButton
              label={t('common.close')}
              variant="primary"
              size="sm"
              icon={<Icon icon="close" size="sm" />}
              onClick={onRequestClose}
            />
          </span>
        )}
      </div>
    </Dialog>
  )
}
