import { describe, expect, it } from 'vitest'
import { userMeSchema } from '@/schemas/users'

/**
 * 표시 조회 계약 — SPEC-FDH-128-fe §4 케이스 42·43.
 *
 * "여분 필드 거부"가 여기서는 엄격함이 아니라 **개인정보 경계 검사**다(ARCH §6 D-3 · NFR-2):
 * 서버가 프로필 항목이나 옛 축(`name`·`profileImageUrl`)을 이 응답에 얹으면 화면 깊숙한 곳이
 * 아니라 이 parse에서 즉시 터진다. 같은 스키마가 `yris.profile` 캐시도 읽으므로 배포 ① 시절의
 * 옛 캐시가 새 화면으로 새지 않는다(§3.8 · 케이스 44는 `auth-login.test.tsx`).
 */
describe('userMeSchema', () => {
  const valid = {
    nickname: '아리스',
    nicknameCode: '184233',
    email: 'member01@example.com',
  }

  it('닉네임 축의 3필드만 담긴 응답을 통과시킨다', () => {
    expect(userMeSchema.parse(valid)).toStrictEqual(valid)
  })

  it('여분 필드가 섞여 오면 실패한다 — 3필드 계약이 곧 개인정보 경계다', () => {
    expect(
      userMeSchema.safeParse({
        ...valid,
        profileImageUrl: 'https://cdn.yris.test/avatars/1.png',
      }).success,
    ).toBe(false)
    expect(
      userMeSchema.safeParse({ ...valid, countryCode: 'KR' }).success,
    ).toBe(false)
  })

  it('옛 축으로 온 응답은 실패한다 — 전환 창이 끝나면 새 축만 남는다', () => {
    expect(
      userMeSchema.safeParse({
        name: '김영표',
        email: 'member01@example.com',
        profileImageUrl: 'https://cdn.yris.test/avatars/1.png',
      }).success,
    ).toBe(false)
  })

  it('필수 필드가 빠지거나 이메일 형식이 아니면 실패한다', () => {
    expect(
      userMeSchema.safeParse({ nickname: '아리스', nicknameCode: '184233' })
        .success,
    ).toBe(false)
    expect(
      userMeSchema.safeParse({ ...valid, email: 'not-an-email' }).success,
    ).toBe(false)
  })
})
