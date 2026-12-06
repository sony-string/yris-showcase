import { z } from 'zod'

/**
 * 프로필 일괄 조회·수정 계약 (SPEC-FDH-28-auth-fe §3.6 · 짝: `api/user-profile.ts`).
 *
 * 표시 조회(`GET /v1/users/me` — `schemas/users.ts`)와 **다른 계약**이다. 3종 조회는 필드가
 * 정확히 3개인 것 자체가 NFR-2 계약이라 프로필 항목이 거기로 새면 안 된다(ARCH §8).
 */

/**
 * 선택 항목. 미응답은 값이 아니라 **필드를 비운 것**(`null`)이다 — 선택 항목에 '선택 안 함'
 * 값을 하나 더 만들면 "비움"과 "선택 안 함을 골랐음"이 DB에서 구분되지 않는다(§3.6).
 */
export const GENDERS = ['MALE', 'FEMALE', 'OTHER'] as const

export const genderSchema = z.enum(GENDERS)

export type Gender = z.infer<typeof genderSchema>

/**
 * ISO 3166-1 alpha-2 — 닉네임 코드 프리픽스가 이 형식을 전제한다(FDH-103 §3 발급 규칙).
 *
 * 미상 값 `ZZ`도 정규식이 그대로 받는다(SPEC-FDH-128-fe §3.5) — 사용자 지정 코드라 형식이
 * 같고, 선택란에는 「응답 안 함」 항목으로 나온다(ARCH §6 D-6 · SD-32) — 유추 불가와 무응답이 같은 값이다.
 */
export const countryCodeSchema = z.string().regex(/^[A-Z]{2}$/)

/**
 * 닉네임 입력 검증 — 완성형 음절·영문·숫자 1~20자, 글자 1개 이상(SPEC-FDH-128-fe §3.5 · FR-20 ·
 * SD-22).
 *
 * moderation SPEC §3.1·api SPEC §3.2와 **같은 정규식**이다. 숫자만·낱자 자모(`ㅂㅏ보`)·공백·
 * 기호·전각은 불허다 — 서버가 400으로 막는 것을 화면이 먼저 막아 왕복을 없앤다.
 */
export const nicknameSchema = z
  .string()
  .regex(/^(?=.*[가-힣A-Za-z])[가-힣A-Za-z0-9]{1,20}$/)

/** 닉네임 최대 길이 — 길이 초과와 문자 위반의 안내가 갈리므로 정규식과 별개로 센다(§9). */
const NICKNAME_MAX_LENGTH = 20

/**
 * 화면 검증 결과 → §9 문구 키. 통과면 `undefined`.
 *
 * 빈 값은 오류가 아니다 — 퍼널 2/2에서 비우면 현재 이름이 실려 나가고(FR-11), `/profile`의
 * 「닉네임 필수」는 저장 버튼 활성 조건이지 입력 밴드가 아니다(§2).
 *
 * 길이를 먼저 본다: 21자는 정규식에도 걸리지만 그때 「한글·영문·숫자만」이라고 안내하면 사용자가
 * 문자를 고치다가 원인을 못 찾는다. 숫자만인 값은 쓸 수 있는 문자만 썼으니 문자 오류와 문구를 가른다.
 */
export function nicknameErrorKey(value: string): string | undefined {
  if (value === '') return undefined
  if (value.length > NICKNAME_MAX_LENGTH) return 'funnel.nickname.tooLong'
  if (nicknameSchema.safeParse(value).success) return undefined
  return /^[0-9]+$/.test(value)
    ? 'funnel.nickname.digitsOnly'
    : 'funnel.nickname.invalidChars'
}

/**
 * `PUT /v1/users/me/profile` 요청 본문 — **전체 교체**다(ARCH §6 D-12 · SD-27).
 *
 * 세 항목뿐이고 닉네임은 필수다. 생년월일은 수정 수단이 아예 없고(§6 D-14) 표시 언어는 브라우저
 * 로컬 전용이라 계약에서 빠졌다(SD-5 · SD-30). 성별·국가는 `null`로 보내 비운다 — 안 실으면
 * 서버가 같은 결과를 내지만, 비움이 의도임을 와이어에 남긴다.
 */
export const profileUpdateSchema = z.strictObject({
  nickname: nicknameSchema,
  gender: genderSchema.nullable(),
  countryCode: countryCodeSchema.nullable(),
})

export type ProfileUpdate = z.infer<typeof profileUpdateSchema>

/**
 * 로그인 수단 — 계정당 1개다(ARCH-FDH-209 §2 규모). 화면 문구는 이 값을 소문자로 바꿔
 * `profile.provider.*` 키로 찾는다(decisions.md D-43 · SPEC-FDH-209-web §5).
 */
export const PROVIDERS = ['GOOGLE', 'KAKAO', 'NAVER'] as const

/**
 * 계정 정보 3종 — 소셜 계정에서 온 사실이라 이 화면에서 바뀌지 않는다(ARCH-FDH-209 §6 LD-1).
 * 이메일은 `users`가 아니라 `user_email` 현재 행이 원천이다(§4).
 */
export const accountSchema = z.strictObject({
  name: z.string(),
  email: z.email(),
  provider: z.enum(PROVIDERS),
})

export type Account = z.infer<typeof accountSchema>

/**
 * 프로필 5종 — 조회 응답에서 `account`를 뺀 모양이고, 저장 응답이 정확히 이 모양이다
 * (ARCH-FDH-209 §5 · §6 LD-6).
 *
 * 닉네임·코드는 **null이 없다**. 둘 다 `V19` 뒤 `NOT NULL`이라 옛 서버도 null을 주지 않는다
 * (ARCH-FDH-128 §6 D-4). 코드에 6자리 정규식을 걸지 않는 것은 의도다 — 형식은 서버가 지키고,
 * 한 필드가 어긋나 parse 전체가 실패하면 프로필 화면이 통째로 오류가 된다(SPEC-FDH-209-web §3.5).
 * 저장 응답 parse가 깨지면 서버엔 저장됐는데 화면은 실패로 안내하게 되므로 같은 이유가 더 무겁다.
 */
const profileFields = {
  birthDate: z.iso.date(),
  nickname: z.string(),
  // 저장값의 0 채움 6자리 그대로다 — `#`는 화면이 붙이고 0을 떼거나 채우지 않는다(FDH-128 SD-33).
  nicknameCode: z.string(),
  gender: genderSchema.nullable(),
  countryCode: z.string().nullable(),
}

/**
 * `GET /v1/users/me/profile` 200 — **옛·새 서버 응답을 모두 받는다**(ARCH-FDH-209 §7).
 *
 * - 새 서버: `account`가 있고 `language`·`languageSource`·`profileImageUrl`이 없다(§5 · SD-3).
 * - 옛 서버: `account`가 없고 옛 3필드가 있다.
 *
 * api와 web 중 어느 쪽이 먼저 나가도 parse가 깨지지 않게 하려는 것이다. 이 호환이 최종 모양이며
 * 좁히는 후속 배포는 두지 않는다(SPEC-FDH-209-web §3.5). 옛 3필드는 받기만 하고
 * {@link toUserProfile}이 버린다 — 값을 쓰지 않으므로 형식도 묻지 않는다.
 *
 * `strictObject`는 유지한다. 위 둘 밖의 필드가 오면 계약이 또 바뀐 것이라 여기서 터져야 한다.
 */
export const userProfileSchema = z.strictObject({
  account: accountSchema.optional(),
  ...profileFields,
  language: z.string().optional(),
  languageSource: z.string().optional(),
  profileImageUrl: z.string().optional(),
})

export type UserProfileResponse = z.infer<typeof userProfileSchema>

/** 화면이 쓰는 프로필 — 옛 3필드를 버린 조회 결과다. `account`는 옛 서버면 없다. */
export type UserProfile = Omit<
  UserProfileResponse,
  'language' | 'languageSource' | 'profileImageUrl'
>

/**
 * 조회 응답 정규화 — 옛 3필드를 버리고, `account`가 없으면 **그대로 비워 둔다**.
 *
 * 없는 `account`를 빈 문자열로 채우지 않는 이유: 화면은 `account`가 없을 때 계정 카드를 그리지
 * 않는다(SPEC-FDH-209-web §9). 빈 값으로 채우면 카드가 빈 칸 셋으로 그려진다.
 */
export function toUserProfile(response: UserProfileResponse): UserProfile {
  const profile: UserProfile = {
    birthDate: response.birthDate,
    nickname: response.nickname,
    nicknameCode: response.nicknameCode,
    gender: response.gender,
    countryCode: response.countryCode,
  }
  return response.account ? { account: response.account, ...profile } : profile
}

/**
 * `PUT /v1/users/me/profile` 200 — 저장된 프로필 5종(ARCH-FDH-209 §6 LD-6).
 *
 * `account`는 이 화면이 바꾸지 못하는 값이라 싣지 않는다. 옛 서버는 본문 없는 204를 주므로
 * 호출부는 이 스키마를 거치지 않은 `undefined`도 받는다(`api/user-profile.ts`).
 */
export const profileSaveSchema = z.strictObject(profileFields)

export type ProfileSaved = z.infer<typeof profileSaveSchema>

/**
 * 조회 결과 → 폼 입력값.
 *
 * 생년월일·닉네임 코드·계정 정보는 폼 값이 아니다 — 저장 계약에 없고(ARCH-FDH-128 §6 D-12 ·
 * D-14) 화면에서는 표시 전용이다.
 */
export function toProfileUpdate(profile: UserProfile): ProfileUpdate {
  return {
    nickname: profile.nickname,
    gender: profile.gender,
    countryCode: profile.countryCode,
  }
}
