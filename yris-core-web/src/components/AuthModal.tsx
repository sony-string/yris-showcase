import { Fragment, useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Banner } from '@astryxdesign/core/Banner'
import { Button } from '@astryxdesign/core/Button'
import { CheckboxInput } from '@astryxdesign/core/CheckboxInput'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'
import { Text } from '@astryxdesign/core/Text'
import { GoogleIcon } from '@/components/GoogleIcon'
import { PolicyLinks } from '@/components/PolicyLinks'
import { POLICY_NAME_KEYS, POLICY_ROUTES } from '@/lib/policies'
import type { PolicySlug } from '@/schemas/policies'
import type { AuthModalContext } from '@/stores/auth-modal-store'

/**
 * 인증·동의 모달 6상태 (SPEC-FDH-28-auth-fe §3.2 · §5 상태 전이).
 *
 * 배치는 Figma `AuthModal`(`127:70`) 6변형 실측을 따른다 — 폭 400, 상단 중앙 로고 44,
 * 제목·부제 중앙 정렬(제목의 줄바꿈은 **살린다**), 전폭 버튼, 우상단 원형 닫기 칩.
 * 색·컨트롤은 Astryx 토큰이 이긴다(design-system.md §8) — 시안의 검은 버튼도 raw hex가
 * 아니라 `--color-accent` 참조라 `variant="primary"`로 옮긴다.
 *
 * `state`는 **파생값**이다 — 컴포넌트가 자체 보유하지 않고 search param + 체크 상태 +
 * 제출 결과에서 계산돼 내려온다(`use-auth-modal.ts`). 모달이 자기 표시 상태를 들면 새로고침에
 * 복원이 안 되고(케이스 43), 403 게이트가 밖에서 모달을 열 수도 없다.
 *
 * `DialogHeader`를 쓰지 않는 이유: 그것은 좌측 정렬 제목 + 우측 닫기 구조라 시안의 중앙 정렬
 * 히어로(로고 → 제목 → 부제)를 만들 수 없고, `title`이 문자열이라 줄바꿈도 접힌다. 대신
 * `aria-labelledby`로 접근 가능 이름을 직접 잇는다(`DialogProps`가 `BaseProps`를 상속해 통과한다).
 */

import { BirthDateInput } from '@/components/BirthDateInput'

export type AuthModalState =
  | 'default'
  | 'loading'
  | 'error'
  | 'consent'
  | 'consentEmpty'
  | 'consentUnderAge'
  | 'reconsent'

export interface ConsentItem {
  slug: PolicySlug
  /** 정책 문서 조회가 도착하기 전에는 비어 있다 — 버전 없이는 제출할 수 없다. */
  version?: number
}

interface AuthModalProps {
  state: AuthModalState
  consentItems: ConsentItem[]
  checkedSlugs: PolicySlug[]
  errorKey?: string
  isSubmitting: boolean
  /** 가입이 받는 유일한 프로필 항목(SPEC-FDH-128-fe §3.1 · ARCH §6 D-11). 빈 문자열이 미입력이다. */
  birthDate: string
  onBirthDateChange: (next: string) => void
  onGoogleStart: () => void
  onToggle: (slug: PolicySlug) => void
  onSubmit: () => void
  onClose: () => void
  /** 로그인 창을 연 자리의 맥락 — 맥락이 있으면 기본 상태의 제목·부제가 그 맥락의 문구다. */
  context?: AuthModalContext | null
}

/** 기본 상태의 제목·부제 묶음 — 화면이 먼저 연 창은 그 자리에 맞는 문구를 쓴다. */
const LOGIN_COPY_KEYS = {
  cowatch: 'auth.login.cowatch',
  cowatchCreate: 'auth.login.cowatchCreate',
  cowatchCreatePrivate: 'auth.login.cowatchCreatePrivate',
  cowatchSchedule: 'auth.login.cowatchSchedule',
  guide: 'auth.login.guide',
} as const satisfies Record<AuthModalContext, string>

export function AuthModal({
  state,
  context = null,
  consentItems,
  checkedSlugs,
  errorKey,
  isSubmitting,
  birthDate,
  onBirthDateChange,
  onGoogleStart,
  onToggle,
  onSubmit,
  onClose,
}: AuthModalProps) {
  const { t } = useTranslation()
  const titleId = useId()

  const isReconsent = state === 'reconsent'
  const isConsentStage =
    state === 'consent' ||
    state === 'consentEmpty' ||
    state === 'consentUnderAge'
  const isGate = isConsentStage || isReconsent
  const scope = isReconsent ? 'reconsent' : 'consent'
  const loginCopy =
    state === 'default' && context !== null
      ? LOGIN_COPY_KEYS[context]
      : 'auth.login'

  return (
    <Dialog
      isOpen
      aria-labelledby={titleId}
      // 입력이 있는 단계에서는 배경 클릭으로 닫히지 않게 한다 — 체크와 프로필 입력이 통째로 날아간다.
      purpose={isGate ? 'form' : 'info'}
      width={400}
      // 기본값 `75vh`는 창이 짧을 때 **남는 공간을 두고** 스크롤을 만든다(688px 창에서 172px를
      // 놀리고 스크롤). 위아래 여백만 남기고 화면을 다 쓰게 해서, 들어갈 수 있으면 스크롤이
      // 생기지 않도록 한다.
      maxHeight="calc(100dvh - 3rem)"
      // `<dialog>` 자신이 스크롤 컨테이너다(`overflow-y: auto`). Astryx가 거는
      // `overscroll-behavior: contain`은 **부모로의 전파만** 막고 자기 안에서의 고무줄 바운스는
      // 남겨서, 스크롤할 내용이 없어도 당기면 살짝 밀렸다 제자리로 돌아온다(실측 2026-07-27 —
      // `scrollHeight === clientHeight`인데도 튕겼다). `none`이라야 그 바운스까지 없어지고,
      // 내용이 진짜 넘칠 때의 스크롤은 그대로 동작한다.
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      {/*
        **스크롤 컨테이너를 여기로 가져온다.** Astryx가 자식을 감싸는 내부 래퍼는
        `overflow-y: hidden` + `flex-shrink: 1`이라, 창보다 큰 콘텐츠를 스크롤시키는 게 아니라
        **눌러서 잘라 버린다**(902×600에서 682px 콘텐츠가 552px로 눌리고 제출 버튼이 화면 밖으로
        나갔다 — 실측 2026-07-27). 다이얼로그 자신의 `overflow-y:auto`는 그 래퍼가 넘침을 이미
        흡수해 버려서 발동하지 않는다.

        `overscroll-none`은 고무줄 바운스를 막는다 — Astryx가 거는 `contain`은 부모로의 전파만
        막고 자기 안에서 튕기는 것은 남긴다(스크롤할 내용이 없어도 당기면 밀렸다 돌아왔다).
      */}
      <div className="relative flex flex-col gap-6 overflow-y-auto overscroll-none px-8 pt-6 pb-8">
        <header className="flex flex-col items-center gap-3">
          {/* 장식용 로고라 대체 텍스트를 비운다 — 바로 아래 제목이 같은 정보를 준다. */}
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-11 object-contain"
          />
          {/* 제목의 줄바꿈은 시안 그대로 렌더한다 — 문구가 2행 배치를 전제로 쓰여 있다. 창 폭이 모자라
              더 접히는 방식은 `BalancedLines`가 정한다. 부제·안내문도 같다. */}
          <h2
            id={titleId}
            className="font-heading text-primary text-center text-2xl leading-snug font-bold text-balance break-keep"
          >
            <BalancedLines
              text={t(isGate ? `auth.${scope}.title` : `${loginCopy}.title`)}
            />
          </h2>
          <p className="text-secondary text-center text-sm text-balance break-keep">
            <BalancedLines
              text={t(
                isGate ? `auth.${scope}.description` : `${loginCopy}.subtitle`,
              )}
            />
          </p>
        </header>

        {errorKey && (
          <Banner status="error" title={t(errorKey)} container="section" />
        )}

        {isGate ? (
          <GateBody
            scope={scope}
            isConsentStage={isConsentStage}
            isUnderAge={state === 'consentUnderAge'}
            consentItems={consentItems}
            checkedSlugs={checkedSlugs}
            birthDate={birthDate}
            onBirthDateChange={onBirthDateChange}
            onToggle={onToggle}
          />
        ) : (
          <SignInBody state={state} onGoogleStart={onGoogleStart} />
        )}

        {isGate && (
          <Button
            variant="primary"
            type="button"
            width="100%"
            label={t(`auth.${scope}.submit`)}
            isLoading={isSubmitting}
            // 미체크·생년월일 공란이면 **어떤 서버 요청도 보내지 않는다**(FR-2·SC-3).
            // 미달로 막힌 값 그대로의 재제출도 막는다 — 고치면 상태가 `consent`로 돌아온다(§2).
            isDisabled={
              state === 'consentEmpty' ||
              state === 'consentUnderAge' ||
              !isSubmittable(consentItems, checkedSlugs)
            }
            onClick={onSubmit}
          />
        )}

        {/*
          우상단 원형 닫기 칩(시안 `close-chip` 32×32). 위치는 absolute라 화면상 자리는 위지만
          **DOM에서는 맨 뒤**에 둔다 — 네이티브 `<dialog>`는 열릴 때 첫 tabbable에 포커스를 주므로,
          앞에 두면 열자마자 닫기 버튼에 포커스 링이 잡히고(시안에 없는 상태) 동의 모달에서는
          생년월일 입력으로 바로 타이핑할 수 없다(실측 2026-07-27).
        */}
        <span className="absolute top-3 right-3">
          <IconButton
            label={t('common.close')}
            variant="primary"
            size="sm"
            icon={<Icon icon="close" size="sm" />}
            onClick={onClose}
          />
        </span>
      </div>
    </Dialog>
  )
}

/** Default·Loading·Error 공통 본문 — Google 버튼 + 고지 + 정책 링크(시안 `notice` 프레임). */
function SignInBody({
  state,
  onGoogleStart,
}: {
  state: AuthModalState
  onGoogleStart: () => void
}) {
  const { t } = useTranslation()

  return (
    <div className="flex flex-col gap-6">
      <Button
        variant="secondary"
        type="button"
        width="100%"
        icon={<GoogleIcon className="size-5" />}
        label={t(
          state === 'loading'
            ? 'auth.login.googlePending'
            : 'auth.login.google',
        )}
        isLoading={state === 'loading'}
        onClick={onGoogleStart}
      />

      <div className="flex flex-col items-center gap-3">
        <p className="text-secondary text-center text-sm text-balance break-keep">
          <BalancedLines text={t('auth.login.notice')} />
        </p>
        {/* 동의 전 열람 경로 — 새 탭이라 모달이 닫히지 않는다(US-7.1 · 케이스 27과 같은 이유). 다음
            단계에서 동의할 두 문서를 모두 미리 볼 수 있게 둘 다 둔다. */}
        <PolicyLinks />
      </div>
    </div>
  )
}

/**
 * Consent·Reconsent 공통 본문.
 *
 * 순서가 시안 계약이다 — **생년월일 입력이 동의 체크보다 위**다. 동의를 먼저 두면 체크를 마친
 * 뒤에도 입력이 남아 "동의했는데 왜 안 넘어가지"가 된다.
 *
 * 가입이 받는 프로필 항목은 생년월일 하나로 줄었다(ARCH §6 D-11). 닉네임·성별·국가는 가입
 * 트랜잭션이 채우고 퍼널이 이어받으므로, 안내 2줄이 그 사실을 미리 알린다(§9).
 */
function GateBody({
  scope,
  isConsentStage,
  isUnderAge,
  consentItems,
  checkedSlugs,
  birthDate,
  onBirthDateChange,
  onToggle,
}: {
  scope: 'consent' | 'reconsent'
  isConsentStage: boolean
  isUnderAge: boolean
  consentItems: ConsentItem[]
  checkedSlugs: PolicySlug[]
  birthDate: string
  onBirthDateChange: (next: string) => void
  onToggle: (slug: PolicySlug) => void
}) {
  const { t } = useTranslation()

  return (
    // 안내문이 좁은 화면에서 접힐 때 글자 중간이 아니라 띄어쓰기에서 접는다 — 하위 문구가 물려받는다.
    <div className="flex flex-col gap-6 break-keep">
      {/* 생년월일은 가입에만 붙는다 — 재동의는 프로필을 다루지 않는다(ARCH §5). */}
      {isConsentStage && (
        <div className="flex flex-col gap-2">
          <BirthDateInput
            value={birthDate}
            hasError={isUnderAge}
            onChange={onBirthDateChange}
          />
          <Text size="sm" color="secondary">
            {t('auth.consent.birthDateNote')}
          </Text>
          <Text size="sm" color="secondary">
            {t('auth.consent.laterNote')}
          </Text>
        </div>
      )}

      <div className="flex flex-col gap-3">
        {consentItems.map((item) => (
          <div
            key={item.slug}
            className="flex items-start justify-between gap-3"
          >
            <CheckboxInput
              label={t(`auth.${scope}.item.${POLICY_SHORT_NAMES[item.slug]}`)}
              value={checkedSlugs.includes(item.slug)}
              onChange={() => onToggle(item.slug)}
            />
            {/* 새 탭이라 모달·가입 티켓 상태와 이미 체크한 동의가 그대로 유지된다(케이스 27). */}
            <a
              href={POLICY_ROUTES[item.slug]}
              target="_blank"
              rel="noopener"
              className="text-secondary shrink-0 text-sm underline underline-offset-4"
              aria-label={`${t(POLICY_NAME_KEYS[item.slug])} ${t('common.view')}`}
            >
              {t('common.view')}
            </a>
          </div>
        ))}
      </div>

      {scope === 'reconsent' && (
        <Text size="sm" color="secondary">
          {t('auth.reconsent.notice')}
        </Text>
      )}
    </div>
  )
}

/**
 * 문구를 `\n`마다 따로 선 줄로 그린다 — 창 폭이 모자라 더 접힐 때 낱말 하나만 다음 줄로 떨어지지 않게.
 *
 * 부모가 `break-keep`(띄어쓰기에서만 접기)과 `text-balance`(줄 길이 고르게)를 건다. 그런데 크롬은
 * 강제 줄바꿈이 든 문단에는 줄 고르기를 하지 않아서, `whitespace-pre-line` 한 덩어리로 두면 좁은
 * 화면에서 「보세요」 같은 꼬리가 혼자 남는다. 그래서 줄마다 블록으로 나눈다. 줄 사이의 `\n` 글자는
 * 화면에 보이지 않고 `textContent`만 원문과 같게 둔다.
 *
 * 가운뎃점 앞뒤에는 보이지 않는 단어 결합 문자(U+2060)를 끼워 「개인정보처리방침·이용약관」을 한
 * 덩어리로 둔다. 브라우저는 가운뎃점 앞뒤에서도 줄을 바꿔 「·이용약관」으로 시작하는 줄을 만든다.
 * `white-space: nowrap` 묶음은 크롬의 줄 고르기를 막아서 쓰지 않는다(320px에서 꼬리가 다시 남는다).
 */
function BalancedLines({ text }: { text: string }) {
  return text.split('\n').map((line, index) => (
    <Fragment key={index}>
      {index > 0 && '\n'}
      <span className="block">{line.replaceAll('·', JOINED_DOT)}</span>
    </Fragment>
  ))
}

/** 앞뒤로 줄을 바꾸지 않는 가운뎃점. */
const JOINED_DOT = '\u2060·\u2060'

/** 정책 슬러그 → §9 문구 키의 짧은 이름(`auth.consent.item.privacy`). */
const POLICY_SHORT_NAMES = {
  'privacy-policy': 'privacy',
  terms: 'terms',
} as const satisfies Record<PolicySlug, string>

/** 버전이 아직 안 온 항목이 있으면 제출할 수 없다 — 동의 이력에 버전이 비면 계약 위반이다. */
function isSubmittable(
  consentItems: ConsentItem[],
  checkedSlugs: PolicySlug[],
): boolean {
  return (
    consentItems.length > 0 &&
    consentItems.every(
      (item) => item.version !== undefined && checkedSlugs.includes(item.slug),
    )
  )
}
