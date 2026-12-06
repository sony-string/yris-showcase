import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Banner } from '@astryxdesign/core/Banner'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { RadioList, RadioListItem } from '@astryxdesign/core/RadioList'
import { Selector } from '@astryxdesign/core/Selector'
import { Text } from '@astryxdesign/core/Text'
import { NicknameField } from '@/components/NicknameField'
import { countryOptionsWithUnknown } from '@/lib/country-options'
import {
  isNicknameFieldErrorKey,
  profileSaveErrorText,
  type ProfileSaveError,
} from '@/lib/profile-save-errors'
import { defaultCountryCode } from '@/lib/signup-rules'
import { useLanguage } from '@/hooks/use-language'
import { GENDERS, nicknameErrorKey, type Gender } from '@/schemas/user-profile'
import type {
  SignupFunnelResult,
  SignupFunnelStage,
} from '@/stores/signup-funnel-store'

/**
 * 가입 퍼널 화면 (SPEC-FDH-128-fe §3.1 · Figma `SignupFunnelModal` `2218:81` 12변형).
 *
 * `AuthModal`과 같은 셸 안에서 이어 붙는다(ARCH §6 D-8 · SD-8) — 전용 라우트가 없으므로
 * 동의 → 인트로 전환에 화면 이동이 끼지 않는다.
 *
 * `stage`는 **파생값**이다: 컴포넌트가 단계를 들지 않고 퍼널 스토어에서 내려받는다(§3.1).
 * 닉네임·국가 입력값만 여기 산다 — 단계 안에서만 사는 폼 상태라 스토어에 둘 이유가 없고,
 * 저장이 실패해 2/2로 되돌아와도 이 컴포넌트가 언마운트되지 않아 값이 그대로 남는다(FR-13).
 *
 * 색·컨트롤 토큰은 Astryx가 이긴다(`design-system.md` §8) — 시안의 체크 표시가 라디오 점으로,
 * 검은 버튼이 `variant="primary"`로 옮겨진다.
 */

interface SignupFunnelModalProps {
  stage: SignupFunnelStage
  gender: Gender | null
  skipped: { gender: boolean; nickname: boolean }
  /** 미리보기 칩에 붙일 현재 식별 코드. 조회 전에는 비어 있다(§3.3). */
  currentCode?: string
  /**
   * 현재 이름 조회가 끝났는가 — 끝나기 전에는 제출을 막는다(ARCH §6 D-12).
   *
   * 값 자체(`currentName`)는 여기 내려오지 않는다: 닉네임을 비우고 제출했을 때 현재 이름을
   * 싣는 것은 저장 시퀀스의 일이고(§3.2), 화면이 그 값을 그리는 자리는 어디에도 없다.
   */
  isNameReady: boolean
  /** 저장 실패 사유. 닉네임 사유는 입력칸 밴드, 나머지는 모달 머리 밴드다(§3.3). */
  error?: ProfileSaveError
  result?: SignupFunnelResult
  onStart: () => void
  onLater: () => void
  onSelectGender: (gender: Gender) => void
  onNext: () => void
  /** 1/2는 인자 없이, 2/2는 선택란 국가를 실어 부른다(2/2 건너뛰기도 저장을 보낸다 — §3.2). */
  onSkip: (values?: { countryCode: string }) => void
  onBack: () => void
  onSubmit: (values: { nickname: string; countryCode: string }) => void
  onRetryName: () => void
  onFinish: () => void
  onClose: () => void
}

export function SignupFunnelModal({
  stage,
  gender,
  skipped,
  currentCode,
  isNameReady,
  error,
  result,
  onStart,
  onLater,
  onSelectGender,
  onNext,
  onSkip,
  onBack,
  onSubmit,
  onRetryName,
  onFinish,
  onClose,
}: SignupFunnelModalProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const titleId = useId()
  const [nickname, setNickname] = useState('')
  // 국가 기본값은 브라우저 로캘이고 서버에 묻지 않는다(§3.6 · ARCH §6 D-6).
  const [countryCode, setCountryCode] = useState(() =>
    defaultCountryCode(
      typeof navigator === 'undefined' ? undefined : navigator.language,
    ),
  )

  const isNicknameStage = stage === 'nickname' || stage === 'saving'

  const hasStepHeader = stage === 'gender' || isNicknameStage
  // 닉네임 밴드는 `NicknameField`가 그린다 — 나머지 사유는 모달 머리의 밴드다(§3.3).
  const isFieldError = isNicknameFieldErrorKey(error?.key)
  const canSubmit = isNameReady && nicknameErrorKey(nickname) === undefined
  const titleKey = TITLE_KEYS[stage]

  function handleSubmit() {
    onSubmit({ nickname, countryCode })
  }

  return (
    <Dialog
      isOpen
      aria-labelledby={titleId}
      // 입력이 있는 단계에서는 배경 클릭으로 닫히지 않게 한다 — 고른 값이 통째로 날아간다.
      purpose={stage === 'intro' || stage === 'complete' ? 'info' : 'form'}
      width={400}
      maxHeight="calc(100dvh - 3rem)"
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div
        // 단계 화면은 상단 행을 모서리 닫기 칩과 같은 줄에 올린다(`StepHeader`) — 그래서 위 여백이
        // 칩의 `top-3`과 같다. 나머지 화면은 제목 블록이 바로 오므로 기존 여백 그대로.
        className={`relative flex flex-col gap-6 overflow-y-auto overscroll-none px-8 pb-8 ${hasStepHeader ? 'pt-3' : 'pt-6'}`}
      >
        {hasStepHeader && (
          <StepHeader
            current={stage === 'gender' ? 1 : 2}
            stageName={t(titleKey)}
            onBack={isNicknameStage ? onBack : undefined}
            onSkip={
              stage === 'saving'
                ? undefined
                : () => onSkip(isNicknameStage ? { countryCode } : undefined)
            }
            isSkipDisabled={isNicknameStage && !isNameReady}
          />
        )}

        {/* `<header>`가 아니라 `<div>`다 — `<dialog>` 안의 `<header>`는 페이지 배너 랜드마크가
            되어 셸의 헤더와 둘이 된다(실측: `getByRole('banner')`가 둘을 찾는다). */}
        <div className="flex flex-col items-center gap-3">
          {(stage === 'intro' || stage === 'complete') && (
            // 장식용 로고라 대체 텍스트를 비운다 — 바로 아래 제목이 같은 정보를 준다.
            <img
              src="/images/yris-logo.png"
              alt=""
              className="size-11 object-contain"
            />
          )}
          <h2
            id={titleId}
            className="font-heading text-primary text-center text-2xl leading-snug font-bold"
          >
            {t(titleKey)}
          </h2>
          <p className="text-secondary text-center text-sm">
            {t(DESCRIPTION_KEYS[stage])}
          </p>
        </div>

        {error && !isFieldError && (
          <Banner
            status="error"
            title={profileSaveErrorText(error, t, language)}
            container="section"
          />
        )}

        {stage === 'gender' && (
          <RadioList
            label={t('funnel.gender.title')}
            isLabelHidden
            value={gender ?? ''}
            onChange={(next) => onSelectGender(next as Gender)}
          >
            {GENDERS.map((choice) => (
              <RadioListItem
                key={choice}
                value={choice}
                label={t(`profile.gender.${choice.toLowerCase()}`)}
              />
            ))}
          </RadioList>
        )}

        {isNicknameStage && (
          <div className="flex flex-col gap-4">
            <NicknameField
              value={nickname}
              error={isFieldError ? error : undefined}
              previewCode={currentCode}
              onChange={setNickname}
            />
            <Selector
              label={t('profile.field.country')}
              hasSearch
              options={countryOptionsWithUnknown(
                language,
                t('profile.country.unknown'),
              )}
              value={countryCode}
              onChange={setCountryCode}
            />
            <Text size="sm" color="secondary">
              {t('funnel.nickname.codeHint')}
            </Text>
            {!isNameReady && (
              <Banner
                status="error"
                title={t('funnel.nickname.nameUnavailable')}
                container="section"
                endContent={
                  <Button
                    variant="secondary"
                    size="sm"
                    label={t('common.retry')}
                    onClick={onRetryName}
                  />
                }
              />
            )}
          </div>
        )}

        {stage === 'complete' && (
          <CompleteCard
            result={result}
            hasSkipped={skipped.gender || skipped.nickname}
          />
        )}

        <div className="flex flex-col items-center gap-3">
          <Button
            variant="primary"
            type="button"
            width="100%"
            label={t(SUBMIT_KEYS[stage])}
            isLoading={stage === 'saving'}
            isDisabled={
              (stage === 'gender' && gender === null) ||
              (isNicknameStage && !canSubmit)
            }
            onClick={PRIMARY_ACTIONS[stage]({
              onStart,
              onNext,
              onSubmit: handleSubmit,
              onFinish,
            })}
          />
          {stage === 'intro' && (
            <Button
              variant="ghost"
              type="button"
              label={t('funnel.intro.later')}
              onClick={onLater}
            />
          )}
        </div>

        {/*
          닫기는 동의·인트로와 같은 **우상단 원형 칩** 하나다 — 화면마다 닫기 자리가 옮겨 다니지
          않는다. 1/2·2/2의 상단 행은 이 칩과 같은 줄에 올리고 오른쪽 칸을 칩 폭만큼 비워 둔다
          (`StepHeader`). 저장 중·완료에는 없다 — 전자는 이탈할 지점이 아니고 후자는 진입 버튼
          하나뿐이다.
        */}
        {stage !== 'saving' && stage !== 'complete' && (
          <span className="absolute top-3 right-3">
            <IconButton
              label={t('common.close')}
              variant="primary"
              size="sm"
              icon={<Icon icon="close" size="sm" />}
              onClick={onClose}
            />
          </span>
        )}
      </div>
    </Dialog>
  )
}

/**
 * 진행 표시와 되돌아가기·건너뛰기 — 한 행이다. 1/2에는 되돌아가기가 없다(§2). 닫기는 이 행이
 * 아니라 모달의 모서리 칩이다.
 *
 * 3열 그리드인 이유: 양쪽 칸이 같은 폭이라야 `1 / 2`가 정확히 가운데 온다(고정 폭 `w-16`은 72px
 * 버튼 하나도 못 담았다). 오른쪽 칸의 안쪽 여백은 모서리 칩이 차지하는 폭이다 — 같은 줄에 있어
 * 비워 두지 않으면 건너뛰기가 칩 밑으로 들어간다.
 */
function StepHeader({
  current,
  stageName,
  onBack,
  onSkip,
  isSkipDisabled,
}: {
  current: 1 | 2
  stageName: string
  onBack?: () => void
  onSkip?: () => void
  isSkipDisabled: boolean
}) {
  const { t } = useTranslation()
  const stepText = t('funnel.step', { current, total: 2 })

  return (
    <div className="flex flex-col gap-2">
      <div className="grid grid-cols-[1fr_auto_1fr] items-center gap-2">
        <span className="flex justify-start">
          {onBack && (
            <IconButton
              label={t('funnel.back')}
              variant="ghost"
              size="sm"
              icon={<Icon icon="chevronLeft" size="sm" />}
              onClick={onBack}
            />
          )}
        </span>
        {/* 진행 표시는 단계 이름까지 읽힌다 — "1 / 2"만으로는 무엇의 1단계인지 알 수 없다(§3.1). */}
        <span
          className="text-secondary text-sm"
          aria-label={`${stepText} ${stageName}`}
        >
          {stepText}
        </span>
        <span className="flex items-center justify-end pr-6">
          {onSkip && (
            <Button
              variant="ghost"
              size="sm"
              label={t('funnel.skip')}
              isDisabled={isSkipDisabled}
              onClick={onSkip}
            />
          )}
        </span>
      </div>
      <div className="flex gap-1" aria-hidden="true">
        <span className="bg-accent h-1 flex-1 rounded-full" />
        <span
          className={`h-1 flex-1 rounded-full ${current === 2 ? 'bg-accent' : 'bg-border'}`}
        />
      </div>
    </div>
  )
}

/**
 * 완료 카드 — 새 닉네임과 코드를 보인다. **성별은 없다**(NFR-3 · 케이스 32).
 *
 * 건너뛴 항목이 있으면 이름을 지어 줬다는 안내가 붙는다(US-4.2).
 */
function CompleteCard({
  result,
  hasSkipped,
}: {
  result?: SignupFunnelResult
  hasSkipped: boolean
}) {
  const { t } = useTranslation()

  return (
    <div className="bg-body flex flex-col items-center gap-2 rounded-lg px-4 py-5">
      <p className="text-primary text-lg font-bold">
        {t('funnel.nickname.preview', {
          nickname: result?.nickname ?? '',
          code: result?.nicknameCode ?? '',
        })}
      </p>
      {hasSkipped && (
        <Text size="sm" color="secondary">
          {t('funnel.complete.skippedNote')}
        </Text>
      )}
    </div>
  )
}

const TITLE_KEYS = {
  intro: 'funnel.intro.title',
  gender: 'funnel.gender.title',
  nickname: 'funnel.nickname.title',
  saving: 'funnel.nickname.title',
  complete: 'funnel.complete.title',
} as const satisfies Record<SignupFunnelStage, string>

const DESCRIPTION_KEYS = {
  intro: 'funnel.intro.description',
  gender: 'funnel.gender.description',
  nickname: 'funnel.nickname.description',
  saving: 'funnel.nickname.description',
  complete: 'funnel.complete.description',
} as const satisfies Record<SignupFunnelStage, string>

const SUBMIT_KEYS = {
  intro: 'funnel.intro.start',
  gender: 'funnel.gender.next',
  nickname: 'funnel.nickname.submit',
  saving: 'funnel.nickname.submit',
  complete: 'funnel.complete.submit',
} as const satisfies Record<SignupFunnelStage, string>

interface PrimaryActions {
  onStart: () => void
  onNext: () => void
  onSubmit: () => void
  onFinish: () => void
}

/** 단계마다 주 버튼이 하는 일이 다르다 — 분기를 JSX 밖의 표 하나로 모은다. */
const PRIMARY_ACTIONS = {
  intro: (actions: PrimaryActions) => actions.onStart,
  gender: (actions: PrimaryActions) => actions.onNext,
  nickname: (actions: PrimaryActions) => actions.onSubmit,
  saving: (actions: PrimaryActions) => actions.onSubmit,
  complete: (actions: PrimaryActions) => actions.onFinish,
} as const satisfies Record<
  SignupFunnelStage,
  (actions: PrimaryActions) => () => void
>
