import { queryOptions } from '@tanstack/react-query'
import { apiRequest } from '@/lib/api-client'
import {
  profileSaveSchema,
  profileUpdateSchema,
  toUserProfile,
  userProfileSchema,
  type ProfileSaved,
  type ProfileUpdate,
  type UserProfile,
} from '@/schemas/user-profile'

/**
 * 프로필 일괄 조회·수정 (SPEC-FDH-209-web §3.5 · 짝: `schemas/user-profile.ts`).
 *
 * 표시용 3종 조회(`api/users.ts`)와 **다른 엔드포인트·다른 캐시**다. 하나로 합치면 헤더 닉네임이
 * 프로필 페이지 전용 항목까지 끌고 다니게 되고, `GET /v1/users/me`의 3필드 계약(NFR-2)이 깨진다.
 */

/** 옛·새 조회 응답을 모두 받아 화면이 쓰는 한 모양으로 좁힌다(ARCH-FDH-209 §7). */
export async function fetchUserProfile(): Promise<UserProfile> {
  return toUserProfile(
    userProfileSchema.parse(
      await apiRequest('/v1/users/me/profile', { auth: true }),
    ),
  )
}

export const userProfileQueryOptions = queryOptions({
  queryKey: ['users', 'me', 'profile'],
  queryFn: fetchUserProfile,
  retry: false,
})

/**
 * **일괄 교체**다 — 부분 수정이 아니다(멱등). 본문은 세 항목뿐이다(ARCH-FDH-128 §6 D-12 · SD-27).
 *
 * 퍼널 2/2와 `/profile`이 **같은 함수**를 쓴다 — 저장 규칙이 한 곳이라 두 화면이 같은 판정을
 * 받는다. 성공 뒤에만 화면 상태를 바꾼다(낙관적 업데이트 없음).
 *
 * 새 서버는 200 + 저장된 프로필 5종을 돌려주고(ARCH-FDH-209 §6 LD-6), 옛 서버는 본문 없는
 * 204를 준다. 본문이 없으면(204·빈 200) `undefined`다 — 호출부는 그때 조회를 다시 받는다
 * (SPEC-FDH-209-web §9). 퍼널은 반환값을 쓰지 않고 표시 조회를 다시 받으므로 어느 쪽이든 같다.
 */
export async function updateUserProfile(
  update: ProfileUpdate,
): Promise<ProfileSaved | undefined> {
  const body = await apiRequest('/v1/users/me/profile', {
    method: 'PUT',
    auth: true,
    body: profileUpdateSchema.parse(update),
  })
  return body === undefined ? undefined : profileSaveSchema.parse(body)
}
