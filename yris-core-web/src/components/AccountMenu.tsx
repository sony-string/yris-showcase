import { useTranslation } from 'react-i18next'
import { DropdownMenu } from '@astryxdesign/core/DropdownMenu'
import type { UserMe } from '@/schemas/users'

/**
 * 계정 메뉴 (SPEC-FDH-128-fe §2 헤더 계정 영역 · §3.7 · 케이스 38·40).
 *
 * 표시 축이 **닉네임 하나로 단일화**되면서(ARCH §6 D-3 · SD-15) 아바타와 OAuth 이름이 트리거에서
 * 빠졌다. `GET /v1/users/me`가 사진·이름을 더는 내려주지 않으므로 그릴 값 자체가 없다 —
 * 수집 항목을 줄인 결과이지 표현을 줄인 것이 아니다(NFR-2·NFR-4).
 *
 * 트리거의 **접근 가능 이름은 닉네임 전체**다(§3.7). 시각 잘림은 CSS 말줄임이라 텍스트 내용이
 * 줄지 않고, 그래서 좁은 폭에서도 보조기술에는 온전한 이름이 읽힌다.
 */

interface AccountMenuProps {
  profile: UserMe
  onProfile: () => void
  onSupport: () => void
  onLogout: () => void
}

export function AccountMenu({
  profile,
  onProfile,
  onSupport,
  onLogout,
}: AccountMenuProps) {
  const { t } = useTranslation()

  return (
    <DropdownMenu
      button={{
        // `label`이 접근 가능 이름이고 `children`이 보이는 텍스트다 — 말줄임은 보이는 쪽에만 건다.
        label: profile.nickname,
        // 최대 폭은 SD-15 시안값이다 — 데스크톱·태블릿 120px, 모바일 48px(§3.7).
        children: (
          <span
            data-clarity-mask="true"
            className="block max-w-12 truncate md:max-w-30"
          >
            {profile.nickname}
          </span>
        ),
        variant: 'ghost',
      }}
      hasChevron
      menuWidth={220}
      items={[
        {
          // 섹션 제목이 곧 시안의 이메일 머리다 — 구분선도 섹션이 그린다.
          type: 'section',
          title: profile.email,
          items: [
            { label: t('profile.title'), onClick: onProfile },
            // 고객센터는 프로필과 로그아웃 사이다 — 로그아웃은 메뉴를 끝내는 동작이라 늘 끝에 둔다.
            { label: t('account.support'), onClick: onSupport },
            { label: t('account.logout'), onClick: onLogout },
          ],
        },
      ]}
    />
  )
}
