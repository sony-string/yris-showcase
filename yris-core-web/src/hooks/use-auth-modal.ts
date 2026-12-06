import { useCallback, useEffect, useState } from 'react'
import { useNavigate, useSearch } from '@tanstack/react-router'
import { useQueries } from '@tanstack/react-query'
import { policyDocumentQueryOptions } from '@/api/policies'
import { startGoogleOAuth, submitReconsent, submitSignup } from '@/api/auth'
import {
  markLoginStart,
  peekLoginStart,
  takeLoginStart,
  track,
  type SignupConsentFailReason,
} from '@/lib/analytics'
import { isApiError, refreshSession } from '@/lib/api-client'
import { setReconsentGateOpener, settleReconsent } from '@/lib/reconsent-gate'
import { isAtLeastFourteen } from '@/lib/signup-rules'
import { useLanguage } from '@/hooks/use-language'
import { ERROR_TYPES, type PendingPolicy } from '@/schemas/problem-detail'
import { authSearchSchema, type AuthSearch } from '@/schemas/auth-search'
import {
  POLICY_SLUGS,
  parsePolicySlugs,
  type PolicySlug,
} from '@/schemas/policies'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useSignupFunnelStore } from '@/stores/signup-funnel-store'
import type { AuthModalState, ConsentItem } from '@/components/AuthModal'

/**
 * `AuthModal`의 컨테이너 로직 — 표시 상태를 **파생**하고 제출 시퀀스를 소유한다.
 *
 * 제출 시퀀스의 순서가 계약이다(§5): ① signup·reconsent → ② 부팅 refresh → ③ 로컬 상태
 * 전환·param 정리. **②가 실패하면 로그인 상태로 전환하지 않는다** — 서버는 이미 계정을
 * 만들었으므로 재진입으로 회수되고(중복 제출은 409로 흡수), 반대로 하면 AT 없이 로그인으로
 * 보이는 상태가 남는다.
 */
export function useAuthModal() {
  const navigate = useNavigate()
  const language = useLanguage()
  const search = authSearchSchema.parse(useSearch({ strict: false }))
  const isManuallyOpened = useAuthModalStore((state) => state.isManuallyOpened)
  const context = useAuthModalStore((state) => state.context)
  const entry = useAuthModalStore((state) => state.entry)
  const closeManually = useAuthModalStore((state) => state.close)

  const [checkedSlugs, setCheckedSlugs] = useState<PolicySlug[]>([])
  const [errorKey, setErrorKey] = useState<string>()
  const [isSubmitting, setIsSubmitting] = useState(false)
  const [isGooglePending, setIsGooglePending] = useState(false)
  // 422·403 응답이 알려준 항목 — 서버가 준 최신 버전이라 조회분보다 우선한다.
  const [pinnedItems, setPinnedItems] = useState<ConsentItem[]>()
  const [birthDate, setBirthDate] = useState('')
  // 화면 판정과 서버 422 `underage`가 **같은 밴드**로 수렴한다(§3.4) — 원천이 둘이어도 표현은 하나다.
  const [isUnderAge, setIsUnderAge] = useState(false)

  const mode = resolveMode(search.auth, isManuallyOpened)
  const slugs =
    pinnedItems?.map((item) => item.slug) ??
    (mode === 'consent' ? [...POLICY_SLUGS] : parsePolicySlugs(search.policies))

  // 버전은 정책 문서 조회에서 온다 — 동의 이력에 실을 값이라 화면에 없는 값을 지어낼 수 없다.
  const policyQueries = useQueries({
    queries: slugs.map((slug) => ({
      ...policyDocumentQueryOptions(slug, language),
      enabled: mode === 'consent' || mode === 'reconsent',
    })),
  })

  const consentItems: ConsentItem[] = slugs.map((slug, index) => ({
    slug,
    version:
      pinnedItems?.find((item) => item.slug === slug)?.version ??
      policyQueries[index]?.data?.version,
  }))

  // 아래 둘은 `useCallback`을 걷었다 — 효과 의존성이 아니고, 감싸면 React Compiler가
  // "기존 메모이제이션을 보존할 수 없다"로 컴파일을 건너뛴다(린트 error).
  function clearSearchParams() {
    // 지울 param이 없으면(손으로 연 창) 이동하지 않는다. 라우터(react-router 1.170.46~)는 주소가 그대로인
    // 이동에도 렌더 완료를 알려 스크롤 복원을 돌린다 — 창의 스크롤 잠금이 본문을 고정한 동안(scrollY 0)
    // 찍힌 자리로, 잠금이 풀며 되돌린 읽던 자리를 맨 위로 덮는다.
    if (search.auth === undefined && search.policies === undefined) return
    void navigate({
      to: '.',
      search: (prev: Record<string, unknown>) => ({
        ...prev,
        auth: undefined,
        policies: undefined,
      }),
      replace: true,
    })
  }

  function resetModal() {
    setCheckedSlugs([])
    setErrorKey(undefined)
    setPinnedItems(undefined)
    setIsGooglePending(false)
    setBirthDate('')
    setIsUnderAge(false)
    closeManually()
    clearSearchParams()
  }

  /** 값을 고치면 밴드가 사라진다 — 같은 값의 재제출만 막는 것이 미달 상태의 목적이다(§2). */
  function handleBirthDateChange(next: string) {
    setBirthDate(next)
    setIsUnderAge(false)
  }

  const openReconsent = useCallback(
    (pendingPolicies: PendingPolicy[]) => {
      setPinnedItems(
        pendingPolicies.map((policy) => ({
          slug: policy.slug,
          version: policy.latestVersion,
        })),
      )
      setCheckedSlugs([])
      // 403 게이트도 콜백 302와 **같은 param으로 수렴**한다(§3.1) — 현재 라우트에 얹기만 한다.
      void navigate({
        to: '.',
        search: (prev: Record<string, unknown>): AuthSearch => ({
          ...prev,
          auth: 'reconsent_required',
          policies: pendingPolicies.map((policy) => policy.slug).join(','),
        }),
        replace: true,
      })
    },
    [navigate],
  )

  // 방문 분석 — Google에서 오류로 돌아옴 · 신규 가입자가 동의 화면을 봄. 시작 표시는 가입 완료가 지운다.
  useEffect(() => {
    if (mode === 'error') track('login_fail', {})
    if (mode === 'consent') {
      track('signup_consent_view', {
        entry_point: peekLoginStart()?.entryPoint,
      })
    }
  }, [mode])

  // 403으로 막힌 요청이 생기면 fetch 래퍼가 이 opener로 모달을 연다(§3.5).
  useEffect(() => {
    setReconsentGateOpener(openReconsent)
    return () => setReconsentGateOpener(null)
  }, [openReconsent])

  function handleToggle(slug: PolicySlug) {
    setCheckedSlugs((checked) =>
      checked.includes(slug)
        ? checked.filter((value) => value !== slug)
        : [...checked, slug],
    )
  }

  function handleGoogleStart() {
    setIsGooglePending(true)
    markLoginStart(entry ?? undefined)
    startGoogleOAuth()
  }

  function handleClose() {
    if (mode !== null) track('login_modal_close', { modal_stage: mode })
    // 이탈 — 대기 중인 요청들에 원래의 403을 돌려준다(§3.5 · 케이스 19).
    settleReconsent(false)
    resetModal()
  }

  /** 401·409는 티켓이 죽은 상태라 모달 안에서 회복되지 않는다 — Default로 되돌려 OAuth를 다시 태운다. */
  function fallBackToDefault(nextErrorKey: string) {
    settleReconsent(false)
    setPinnedItems(undefined)
    setCheckedSlugs([])
    setErrorKey(nextErrorKey)
    // 스토어의 `open`을 거치지 않는다 — 사용자가 연 창이 아니라 `login_modal_open`으로 세지 않는다.
    useAuthModalStore.setState({
      isManuallyOpened: true,
      context: null,
      entry: null,
    })
    clearSearchParams()
  }

  function applySubmitError(error: unknown) {
    if (!isApiError(error)) {
      setErrorKey('common.error.temporary')
      return
    }
    const pendingPolicies = error.problem.pendingPolicies ?? []
    switch (error.type) {
      case ERROR_TYPES.consentIncomplete:
        setPinnedItems(
          pendingPolicies.map((policy) => ({
            slug: policy.slug,
            version: policy.latestVersion,
          })),
        )
        setCheckedSlugs([])
        setErrorKey('auth.error.consentIncomplete')
        break
      case ERROR_TYPES.reconsentRequired:
        openReconsent(pendingPolicies)
        setErrorKey('auth.error.reconsentAgain')
        break
      case ERROR_TYPES.alreadyRegistered:
        fallBackToDefault('auth.error.alreadyRegistered')
        break
      case ERROR_TYPES.onboardingTicketInvalid:
        fallBackToDefault('auth.error.ticketInvalid')
        break
      case ERROR_TYPES.underage:
        // 화면 판정을 지나온 값이라도 서버가 최종이다(ARCH §6 D-2) — 입력은 그대로 둔다.
        setIsUnderAge(true)
        break
      default:
        setErrorKey('common.error.temporary')
    }
  }

  async function handleSubmit() {
    const consents = consentItems.flatMap((item) =>
      item.version === undefined
        ? []
        : [{ policySlug: item.slug, version: item.version }],
    )
    // 만 14세 미만이면 **요청 자체를 보내지 않는다**(FR-3·FR-4 · ARCH §6 D-2).
    if (mode === 'consent' && !isAtLeastFourteen(birthDate)) {
      track('signup_consent_fail', { fail_reason: 'underage' })
      setIsUnderAge(true)
      return
    }
    setIsSubmitting(true)
    setErrorKey(undefined)
    try {
      if (mode === 'reconsent') {
        await submitReconsent({ consents })
      } else {
        await submitSignup({ consents, profile: { birthDate } })
      }

      const outcome = await refreshSession()
      if (outcome.status === 'renewed') {
        settleReconsent(true)
        trackAccountReady(mode)
        // 가입이 막 끝난 경우에만 퍼널을 연다 — 재동의는 이어질 단계가 없다(§3.2 · ARCH §6 D-10).
        // 인트로 상태는 먼저 세우지만 화면은 동의 모달이 내려간 뒤에 뜬다(`SignupFunnelGate`) — 두
        // 다이얼로그가 겹치면 스크롤 잠금이 겹쳐 퍼널이 닫힌 뒤 본문이 고정된 채 남는다.
        if (mode === 'consent') {
          useSignupFunnelStore.getState().openIntro()
        }
        resetModal()
      } else if (outcome.status === 'reconsent') {
        trackConsentFail(mode, 'consent_incomplete')
        openReconsent(outcome.pendingPolicies)
        setErrorKey('auth.error.reconsentAgain')
      } else {
        // 계정은 만들어졌지만 세션이 서지 않았다 — 재진입으로 회수된다(§5).
        trackConsentFail(mode, 'session')
        setErrorKey('common.error.temporary')
      }
    } catch (error) {
      trackConsentFail(mode, consentFailReason(error))
      applySubmitError(error)
    } finally {
      setIsSubmitting(false)
    }
  }

  return {
    isOpen: mode !== null,
    state: resolveState(
      mode,
      consentItems,
      checkedSlugs,
      birthDate,
      isUnderAge,
      isGooglePending,
    ),
    consentItems,
    checkedSlugs,
    birthDate,
    // `?auth=error` 착지의 문구는 고정이다 — 사유별 분기를 두지 않는다(FDH-103 §2 ⓓ 정합).
    errorKey: resolveErrorKey(mode, isUnderAge, errorKey),
    isSubmitting,
    onBirthDateChange: handleBirthDateChange,
    onGoogleStart: handleGoogleStart,
    onToggle: handleToggle,
    onSubmit: handleSubmit,
    onClose: handleClose,
    context,
  }
}

type ModalMode = 'login' | 'error' | 'consent' | 'reconsent' | null

/** 미달 밴드는 다른 오류보다 앞선다 — 고쳐야 할 것이 하나뿐이라 안내도 하나여야 한다(§3.4). */
function resolveErrorKey(
  mode: ModalMode,
  isUnderAge: boolean,
  errorKey: string | undefined,
): string | undefined {
  if (mode === 'error') return 'auth.login.error'
  if (isUnderAge) return 'auth.error.underage'
  return errorKey
}

/** 동의·재동의·오류·수동 로그인 중 어느 모달이 떠야 하는지 — `SignupFunnelGate`도 같은 판정으로 자기 차례를 기다린다. */
export function resolveMode(
  auth: string | undefined,
  isManuallyOpened: boolean,
): ModalMode {
  if (auth === 'consent_required') return 'consent'
  if (auth === 'reconsent_required') return 'reconsent'
  if (auth === 'error') return 'error'
  return isManuallyOpened ? 'login' : null
}

function resolveState(
  mode: ModalMode,
  consentItems: ConsentItem[],
  checkedSlugs: PolicySlug[],
  birthDate: string,
  isUnderAge: boolean,
  isGooglePending: boolean,
): AuthModalState {
  if (mode === 'reconsent') return 'reconsent'
  if (mode === 'consent') {
    const allChecked =
      consentItems.length > 0 &&
      consentItems.every((item) => checkedSlugs.includes(item.slug))
    // 생년월일 공란도 `consentEmpty`다 — 제출을 막는 조건이 둘이지 표현이 둘은 아니다(§2).
    if (!allChecked || birthDate === '') return 'consentEmpty'
    return isUnderAge ? 'consentUnderAge' : 'consent'
  }
  if (mode === 'error') return 'error'
  return isGooglePending ? 'loading' : 'default'
}

/**
 * 동의 제출로 세션이 선 순간의 방문 분석. 가입 동의는 계정이 막 생긴 것이라 늘 `sign_up`이고,
 * 재동의는 Google에서 막 돌아온 경우(로그인 시작 표시가 있을 때)만 `login`이다 — 쓰는 도중에 약관이
 * 바뀌어 받는 재동의는 로그인이 아니다.
 */
function trackAccountReady(mode: ModalMode): void {
  const started = takeLoginStart()
  if (mode === 'consent') {
    track('sign_up', { method: 'google', entry_point: started?.entryPoint })
  } else if (started !== null) {
    track('login', { method: 'google', entry_point: started.entryPoint })
  }
}

/** 가입 동의 제출이 막힌 순간 — 재동의는 가입 퍼널이 아니라 세지 않는다. */
function trackConsentFail(
  mode: ModalMode,
  reason: SignupConsentFailReason,
): void {
  if (mode === 'consent') track('signup_consent_fail', { fail_reason: reason })
}

function consentFailReason(error: unknown): SignupConsentFailReason {
  if (!isApiError(error)) return 'temporary'
  switch (error.type) {
    case ERROR_TYPES.consentIncomplete:
    case ERROR_TYPES.reconsentRequired:
      return 'consent_incomplete'
    case ERROR_TYPES.alreadyRegistered:
      return 'already_registered'
    case ERROR_TYPES.onboardingTicketInvalid:
      return 'ticket_invalid'
    case ERROR_TYPES.underage:
      return 'underage'
    default:
      return 'temporary'
  }
}
