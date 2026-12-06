import { useId, useState } from 'react'
import type { ReactNode } from 'react'
import { createFileRoute, redirect, useBlocker } from '@tanstack/react-router'
import type { ShouldBlockFn } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { AlertDialog } from '@astryxdesign/core/AlertDialog'
import { Button } from '@astryxdesign/core/Button'
import { Text } from '@astryxdesign/core/Text'
import { updateUserProfile, userProfileQueryOptions } from '@/api/user-profile'
import { myProfileQueryOptions } from '@/api/users'
import { AccountActions } from '@/components/AccountActions'
import { AccountInfoCard } from '@/components/AccountInfoCard'
import { BlockedUsersSection } from '@/components/BlockedUsersSection'
import { InlineFailure } from '@/components/InlineFailure'
import { ProfileForm } from '@/components/ProfileForm'
import { WithdrawConfirmModal } from '@/components/WithdrawConfirmModal'
import { useAccountActions } from '@/hooks/use-account-actions'
import { ensureBootSession } from '@/lib/boot-session'
import {
  isNicknameFieldErrorKey,
  profileSaveError,
} from '@/lib/profile-save-errors'
import {
  nicknameErrorKey,
  toProfileUpdate,
  type ProfileUpdate,
} from '@/schemas/user-profile'
import { useAuthStore } from '@/stores/auth-store'
import { useDocumentHead } from '@/hooks/use-document-head'

/**
 * 프로필 조회/수정 (SPEC-FDH-209-web §3.1) — 계정 정보·프로필 정보·차단 목록·계정 관리 4구역.
 * 차단 목록 구역은 SPEC-FDH-243-block-list 소유다.
 *
 * **보호 라우트**다 — 가드는 컴포넌트 안 if문이 아니라 `beforeLoad`에 둔다(conventions.md §7).
 * 컴포넌트에서 막으면 리다이렉트 전에 쿼리가 이미 요청을 보내 "프로필 요청 0회"가 깨진다.
 *
 * 판정 전에 부팅 세션을 직접 기다린다 — 그 이유는 `beforeLoad` 본문에 적혀 있다.
 */
export const Route = createFileRoute('/profile')({
  beforeLoad: async ({ search }) => {
    // **여기서만** 부팅 세션을 기다린다(`lib/boot-session.ts`). 셸 전체를 기다리게 하면
    // 헤더·푸터까지 왕복만큼 늦게 뜨고, 기다리지 않으면 새로고침으로 이 경로에 직접 들어온
    // 로그인 사용자가 미확정 상태로 판정받아 메인으로 튕긴다. 메모된 promise라 왕복은 1회다.
    await ensureBootSession(search.auth === undefined)
    if (!useAuthStore.getState().accessToken) {
      throw redirect({ to: '/' })
    }
  },
  component: ProfilePage,
})

function ProfilePage() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.profile.title'), isIndexable: false })
  const queryClient = useQueryClient()
  const { data, error, isPending, refetch } = useQuery(userProfileQueryOptions)
  const { logout, withdraw, isWithdrawing } = useAccountActions()
  // 사용자가 손댄 값만 로컬에 든다. 서버 값을 효과로 state에 복사하면 이중 원천이 되고
  // (conventions.md §6) 저장 후 재조회가 편집 중인 화면을 덮어쓸 수 있다 —
  // **draft가 있으면 draft, 없으면 서버 값**이라는 한 줄이 그 두 문제를 함께 없앤다.
  const [draft, setDraft] = useState<ProfileUpdate>()
  const [isSaved, setIsSaved] = useState(false)
  // 탈퇴 확인 모달 — 탈퇴 진입점은 이 화면 하나라 열림 상태도 여기서 갖는다(§6).
  const [isWithdrawOpen, setIsWithdrawOpen] = useState(false)

  const serverForm = data ? toProfileUpdate(data) : undefined
  const form = draft ?? serverForm
  // 이탈 확인의 유일한 조건이다(§6). draft가 **있다는 것만으로** 막으면 같은 값으로 되돌린 뒤에도
  // 확인이 뜬다 — 서버 값과 세 항목을 얕게 비교한다(§3.6). 저장 성공은 draft를 비워 자동으로 풀린다.
  const isDirty =
    draft !== undefined &&
    serverForm !== undefined &&
    !isSameProfile(draft, serverForm)

  const save = useMutation({
    mutationFn: updateUserProfile,
    onSuccess: async (saved) => {
      // 저장 응답을 받은 뒤에만 완료 안내를 띄운다 — 낙관적 표시 없음(§6).
      setIsSaved(true)
      // 저장이 끝났으니 화면의 원천을 서버로 되돌린다. 이것이 이탈 확인도 푼다(§3.6).
      setDraft(undefined)
      if (saved) {
        // 새 서버는 저장된 프로필을 돌려준다(ARCH-FDH-209 §6 LD-6) — 재조회 없이 캐시에 합친다.
        // `account`는 이 화면이 바꾸지 못하는 값이라 응답에 없고 캐시 값을 그대로 둔다.
        queryClient.setQueryData(
          userProfileQueryOptions.queryKey,
          (current) => current && { ...current, ...saved },
        )
      } else {
        // 옛 서버의 204·빈 200 — 본문이 없으니 조회를 다시 받아 갱신한다(§9).
        await queryClient.invalidateQueries({
          queryKey: userProfileQueryOptions.queryKey,
          exact: true,
        })
      }
      // 헤더가 닉네임을 보이므로 표시 조회는 늘 다시 받는다(ARCH §3). `exact`가 빠지면
      // `['users','me']`가 접두사라 프로필 조회(`['users','me','profile']`)까지 함께 재요청된다.
      await queryClient.invalidateQueries({
        queryKey: myProfileQueryOptions.queryKey,
        exact: true,
      })
    },
  })

  const saveError = save.isError ? profileSaveError(save.error) : undefined
  // 금칙어·문자·변경 쿨다운·검사 불가는 입력칸 밴드로, 나머지는 표면 안내로 간다(SPEC-FDH-128-fe §3.4).
  const fieldError = isNicknameFieldErrorKey(saveError?.key)
    ? saveError
    : undefined

  async function handleWithdrawConfirm() {
    await withdraw()
    setIsWithdrawOpen(false)
  }

  // 조회가 끝나기 전·실패면 입력칸을 그리지 않는다(FR-2) — 빈 폼을 먼저 그리면 사용자가 서버 값이
  // 도착하기 전에 고치기 시작하고, 그 값이 도착한 값인지 빈 값인지 구분할 수 없다.
  if (isPending) {
    return (
      <ProfileFrame>
        <Text size="sm" color="secondary">
          {t('common.loading')}
        </Text>
      </ProfileFrame>
    )
  }

  if (error || !data || !form) {
    return (
      <ProfileFrame>
        <InlineFailure
          message={t('common.error.temporary')}
          retryLabel={t('common.retry')}
          onRetry={() => void refetch()}
        />
      </ProfileFrame>
    )
  }

  return (
    <ProfileFrame>
      {/* 옛 서버 응답에는 계정 정보가 없다(배포 겹침) — 빈 카드 대신 구역째 건너뛰고 나머지는
          그린다. 화면이 통째로 실패하지 않는다(§9). */}
      {data.account && (
        <ProfileSection title={t('profile.section.account')}>
          <AccountInfoCard account={data.account} />
        </ProfileSection>
      )}

      <ProfileSection title={t('profile.section.profile')}>
        {/* 폼과 저장 버튼이 한 카드 안이다(시안 `ProfileCard` 640 · 패딩 32). */}
        <div className="bg-surface border-border flex flex-col gap-5 rounded-2xl border p-6 sm:p-8">
          <ProfileForm
            value={form}
            birthDate={data.birthDate}
            nicknameCode={data.nicknameCode}
            nicknameError={fieldError}
            onChange={(next) => {
              // 저장 안내는 다음으로 값을 고칠 때 사라진다 — 시간 기반 소멸은 두지 않는다(§3.7).
              setIsSaved(false)
              setDraft(next)
            }}
          />

          {/* 좁은 화면에선 저장 버튼이 카드 폭을 채운다(시안 375). */}
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:gap-4">
            <div className="w-full sm:w-35">
              <Button
                variant="primary"
                size="lg"
                width="100%"
                type="button"
                label={t('profile.save')}
                isLoading={save.isPending}
                // 닉네임이 비거나 허용 문자 밖이면 저장 자체를 막는다 — 요청을 보내고 400을 받는 것이
                // 아니다(ARCH-FDH-128 §6 D-12 — 저장 본문에서 닉네임은 필수다).
                isDisabled={
                  !form.nickname ||
                  nicknameErrorKey(form.nickname) !== undefined
                }
                onClick={() => save.mutate(form)}
              />
            </div>
            {isSaved && <Text color="secondary">{t('profile.saved')}</Text>}
            {save.isError && !fieldError && (
              <Text color="secondary">{t('profile.error.saveFailed')}</Text>
            )}
          </div>
        </div>
      </ProfileSection>

      {/* 목록은 구역이 프로필 조회와 따로 받는다 — 실패해도 이 구역만 실패한다. */}
      <ProfileSection title={t('profile.section.blocked')}>
        <BlockedUsersSection />
      </ProfileSection>

      <ProfileSection title={t('profile.section.manage')}>
        <AccountActions
          onLogout={() => void logout()}
          onWithdrawRequest={() => setIsWithdrawOpen(true)}
          isWithdrawing={isWithdrawing}
        />
      </ProfileSection>

      {isWithdrawOpen && (
        <WithdrawConfirmModal
          isPending={isWithdrawing}
          onCancel={() => setIsWithdrawOpen(false)}
          onConfirm={() => void handleWithdrawConfirm()}
        />
      )}

      <LeaveConfirm when={isDirty} />
    </ProfileFrame>
  )
}

function isSameProfile(left: ProfileUpdate, right: ProfileUpdate): boolean {
  return (
    left.nickname === right.nickname &&
    left.gender === right.gender &&
    left.countryCode === right.countryCode
  )
}

/**
 * 같은 경로 안의 이동(계정 메뉴의 「프로필」을 다시 누름 등)은 페이지를 떠나는 것이 아니다 — 화면이
 * 그대로 남아 고친 값도 남으므로 물을 것이 없다.
 */
const isLeavingPage: ShouldBlockFn = ({ current, next }) =>
  current.pathname !== next.pathname

/**
 * 저장 안 한 변경이 있으면 떠나기 전에 확인을 받는다(SPEC-FDH-209-web §3.6 · FR-8 · SC-4).
 *
 * - 라우트 이동: TanStack Router `useBlocker`. 확인 창은 라우터가 멈춰 둔 이동을 이어 가거나
 *   (`proceed`) 되돌린다(`reset`). 머무르면 이동이 취소될 뿐 화면 상태는 그대로라 고친 값이 남는다.
 * - 창 닫기·새로고침: 같은 블로커의 `beforeunload`. 브라우저가 자체 문구를 쓰므로 우리 문구를
 *   넣지 않는다 — 넣어도 최신 브라우저가 무시한다(§9).
 *
 * `when`이 거짓이면 블로커를 아예 걸지 않는다 — 고친 것이 없으면 이동·창 닫기 모두 그냥 지나간다.
 */
function LeaveConfirm({ when }: { when: boolean }) {
  const { t } = useTranslation()
  const blocker = useBlocker({
    shouldBlockFn: isLeavingPage,
    enableBeforeUnload: when,
    disabled: !when,
    withResolver: true,
  })

  if (blocker.status !== 'blocked') return null

  return (
    <AlertDialog
      isOpen
      title={t('profile.leave.title')}
      description={t('profile.leave.body')}
      cancelLabel={t('profile.leave.stay')}
      actionLabel={t('profile.leave.leave')}
      onAction={blocker.proceed}
      // 머무르기·Esc 모두 닫힘으로 온다 — 멈춰 둔 이동을 취소한다.
      onOpenChange={(isOpen) => {
        if (!isOpen) blocker.reset()
      }}
    />
  )
}

/**
 * 구역 하나 — 제목 + 내용의 반복이다(§3.1). 제목이 곧 구역의 접근 가능 이름이라 보조기술에서
 * 계정 정보·프로필 정보·계정 관리가 각각 랜드마크로 잡힌다.
 */
function ProfileSection({
  title,
  children,
}: {
  title: string
  children: ReactNode
}) {
  const titleId = useId()

  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-6">
      {/* 시안은 구역 제목을 카드 위 작은 라벨로 둔다 — 모양은 작아도 구역의 제목(h2)이다. */}
      <h2 id={titleId} className="text-secondary text-xs font-bold">
        {title}
      </h2>
      {children}
    </section>
  )
}

/**
 * 페이지 틀 — 회색 바탕 위 가운데 640 한 줄(시안 `Content`). 제목·부제는 카드 밖 위다.
 *
 * 바탕은 여기서 칠하지 않고 `data-page`로 셸에 알린다(고객센터와 같은 방식). 이 자리에서 칠하면
 * 칠해지는 높이가 내용 높이뿐이라, 조회 중처럼 내용이 짧으면 아래가 셸의 흰 바탕으로 비친다.
 * 로딩·실패도 같은 틀 안에 둬 바탕이 상태마다 바뀌지 않게 한다.
 */
function ProfileFrame({ children }: { children: ReactNode }) {
  const { t } = useTranslation()

  return (
    <div data-page="profile" className="-my-8 py-12 sm:py-20">
      <div className="mx-auto flex w-full max-w-[640px] flex-col gap-6">
        {/* `<header>`로 두면 셸 헤더와 함께 banner 랜드마크가 둘이 된다 — 제목 묶음일 뿐이다. */}
        <div className="flex flex-col gap-1.5">
          <h1 className="text-primary font-heading text-2xl font-bold">
            {t('profile.title')}
          </h1>
          <p className="text-secondary text-xs">{t('profile.subtitle')}</p>
        </div>
        {children}
      </div>
    </div>
  )
}
