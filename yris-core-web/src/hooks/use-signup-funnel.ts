import { useQuery, useQueryClient } from '@tanstack/react-query'
import { myProfileQueryOptions } from '@/api/users'
import { updateUserProfile } from '@/api/user-profile'
import { userProfileQueryOptions } from '@/api/user-profile'
import { track, type SignupProfileFailReason } from '@/lib/analytics'
import { profileSaveError } from '@/lib/profile-save-errors'
import { useSignupFunnelStore } from '@/stores/signup-funnel-store'
import type { Gender } from '@/schemas/user-profile'

/**
 * 가입 퍼널의 컨테이너 로직 — 저장 시퀀스와 현재 이름 조회를 소유한다(SPEC-FDH-128-fe §3.2).
 *
 * 현재 이름은 **헤더가 이미 띄워 둔 쿼리**(`['users','me']`)에서 읽는다(ARCH §3) — 퍼널 진입마다
 * 왕복을 하나 더 만들지 않고, 저장 뒤 무효화 하나로 헤더와 완료 화면이 함께 갱신된다.
 *
 * 낙관적 업데이트가 없다(§3.1): 204를 받은 뒤에만 완료 화면으로 간다.
 */
export function useSignupFunnel() {
  const queryClient = useQueryClient()
  const stage = useSignupFunnelStore((state) => state.stage)
  const gender = useSignupFunnelStore((state) => state.gender)
  const skipped = useSignupFunnelStore((state) => state.skipped)
  const error = useSignupFunnelStore((state) => state.error)
  const result = useSignupFunnelStore((state) => state.result)

  const me = useQuery({ ...myProfileQueryOptions, enabled: stage !== null })

  /**
   * @param isNicknameBlank 닉네임 칸을 비워 제출했는가 — 현재 이름이 그대로 실려 건너뛴 것과 같다
   */
  async function save(
    update: {
      nickname: string
      gender: Gender | null
      countryCode: string | null
    },
    isNicknameBlank = false,
  ) {
    const store = useSignupFunnelStore.getState()
    const startedAt = Date.now()
    try {
      await updateUserProfile(update)
    } catch (failure) {
      const saveError = profileSaveError(failure)
      track('signup_profile_fail', {
        fail_reason: profileFailReason(saveError.key),
      })
      store.fail(saveError)
      return
    }
    // 저장이 바꾼 것은 표시 이름과 프로필 상세 둘 다다 — 둘 다 무효화한다(§5).
    await queryClient.invalidateQueries({
      queryKey: userProfileQueryOptions.queryKey,
    })
    await queryClient.invalidateQueries({
      queryKey: myProfileQueryOptions.queryKey,
    })
    // 재조회가 실패했으면 요청 본문의 닉네임과 이전 코드로 그린다(§8).
    const refreshed = queryClient.getQueryState(myProfileQueryOptions.queryKey)
    const isRefreshed =
      refreshed?.status === 'success' && refreshed.dataUpdatedAt > startedAt
    const fresh = isRefreshed
      ? queryClient.getQueryData(myProfileQueryOptions.queryKey)
      : undefined
    store.complete({
      nickname: fresh?.nickname ?? update.nickname,
      nicknameCode: fresh?.nicknameCode ?? me.data?.nicknameCode ?? '',
    })
    // 값은 보내지 않고 건너뛰었는지만 센다 — 성별·닉네임은 GA로 넘기지 않는 정보다.
    track('signup_profile_complete', {
      skipped_gender: store.skipped.gender || store.gender === null,
      skipped_nickname: store.skipped.nickname || isNicknameBlank,
    })
  }

  function handleSubmit(values: { nickname: string; countryCode: string }) {
    const store = useSignupFunnelStore.getState()
    store.submitting()
    // 닉네임이 비면 서버가 발급해 둔 현재 이름을 되돌려 보낸다(FR-11 · ARCH §5).
    void save(
      {
        nickname: values.nickname || (me.data?.nickname ?? ''),
        gender: store.gender ?? 'OTHER',
        countryCode: values.countryCode,
      },
      values.nickname === '',
    )
  }

  function handleSkip(values?: { countryCode: string }) {
    const store = useSignupFunnelStore.getState()
    if (store.stage === 'gender') {
      store.skipGender()
      return
    }
    // 2/2 건너뛰기도 저장을 보낸다 — 입력값은 버리고 현재 이름을 싣는다(케이스 27).
    store.skipNickname()
    void save({
      nickname: me.data?.nickname ?? '',
      gender: store.gender ?? 'OTHER',
      countryCode: values?.countryCode ?? null,
    })
  }

  return {
    isOpen: stage !== null,
    stage,
    gender,
    skipped,
    error,
    result,
    currentCode: me.data?.nicknameCode,
    isNameReady: me.data !== undefined,
    onStart: () => useSignupFunnelStore.getState().start(),
    onLater: dismiss,
    onSelectGender: (next: Gender) =>
      useSignupFunnelStore.getState().selectGender(next),
    onNext: () => useSignupFunnelStore.getState().next(),
    onSkip: handleSkip,
    onBack: () => useSignupFunnelStore.getState().back(),
    onSubmit: handleSubmit,
    onRetryName: () => void me.refetch(),
    onFinish: () => useSignupFunnelStore.getState().close(),
    onClose: dismiss,
  }
}

/** 「나중에」·닫기 — 다 끝낸 뒤(완료 화면)나 저장 중에 닫은 것은 그만둔 것이 아니라 세지 않는다. */
function dismiss(): void {
  const store = useSignupFunnelStore.getState()
  if (
    store.stage === 'intro' ||
    store.stage === 'gender' ||
    store.stage === 'nickname'
  ) {
    track('signup_profile_dismiss', { step: store.stage })
  }
  store.close()
}

function profileFailReason(errorKey: string): SignupProfileFailReason {
  switch (errorKey) {
    case 'funnel.nickname.blocked':
      return 'nickname_blocked'
    case 'funnel.nickname.invalidChars':
      return 'invalid_chars'
    case 'funnel.nickname.attemptsExceeded':
    case 'funnel.nickname.attemptsExceededUntil':
      return 'attempts_exceeded'
    case 'funnel.nickname.cooldown':
    case 'funnel.nickname.cooldownUntil':
      return 'cooldown'
    case 'funnel.nickname.checkUnavailable':
      return 'check_unavailable'
    default:
      return 'temporary'
  }
}
