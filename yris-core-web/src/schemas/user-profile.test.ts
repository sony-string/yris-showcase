import { describe, expect, it } from 'vitest'
import {
  nicknameErrorKey,
  profileSaveSchema,
  profileUpdateSchema,
  toProfileUpdate,
  toUserProfile,
  userProfileSchema,
} from '@/schemas/user-profile'

/**
 * 닉네임 화면 검증 — SPEC-FDH-128-fe §4 케이스 22·23의 단위 몫.
 *
 * 입력값은 api SPEC 케이스 24·25와 같은 것을 쓴다 — 화면과 서버의 정규식이 갈리면 어느 한쪽이
 * 먼저 깨져야 한다(ARCH §7).
 */
describe('nicknameErrorKey', () => {
  it('완성형 음절·영문·숫자 밖 문자는 문자 오류로 막는다', () => {
    expect(nicknameErrorKey('아리스 왕자')).toBe('funnel.nickname.invalidChars')
    expect(nicknameErrorKey('아리스☆')).toBe('funnel.nickname.invalidChars')
    expect(nicknameErrorKey('아리스２')).toBe('funnel.nickname.invalidChars')
    // 낱자 자모는 완성형 음절이 아니다(moderation SPEC §3.1 확정값).
    expect(nicknameErrorKey('ㅂㅏ보')).toBe('funnel.nickname.invalidChars')
  })

  it('20자를 넘으면 길이 오류로 막는다', () => {
    expect(nicknameErrorKey('가'.repeat(21))).toBe('funnel.nickname.tooLong')
    expect(nicknameErrorKey('가'.repeat(20))).toBeUndefined()
  })

  it('숫자만이면 숫자만 오류로 막는다', () => {
    expect(nicknameErrorKey('1108')).toBe('funnel.nickname.digitsOnly')
  })

  it('한글·영문·숫자를 섞어 써도 통과한다', () => {
    expect(nicknameErrorKey('아리스Aris')).toBeUndefined()
    expect(nicknameErrorKey('son1108')).toBeUndefined()
    expect(nicknameErrorKey('아리스2')).toBeUndefined()
    expect(nicknameErrorKey('2026아리스')).toBeUndefined()
  })

  it('빈 값은 오류가 아니다 — 비우면 현재 이름이 실려 나간다', () => {
    expect(nicknameErrorKey('')).toBeUndefined()
  })
})

/**
 * 프로필 저장 본문 — SPEC-FDH-128-fe §3.5 · §4 케이스 46.
 *
 * 세 항목뿐이고 닉네임은 필수다(ARCH-FDH-128 §6 D-12 · SD-27). 옛 본문(생년월일·표시 언어 포함)이
 * 되살아나면 여기서 잡힌다.
 */
describe('profileUpdateSchema', () => {
  const valid = { nickname: '아리스', gender: 'FEMALE', countryCode: 'KR' }

  it('닉네임·성별·국가 세 항목으로 성립한다', () => {
    expect(profileUpdateSchema.parse(valid)).toStrictEqual(valid)
  })

  it('성별과 국가는 null로 보내 비울 수 있다', () => {
    expect(
      profileUpdateSchema.parse({
        nickname: '아리스',
        gender: null,
        countryCode: null,
      }).gender,
    ).toBeNull()
  })

  it('닉네임이 비거나 허용 문자 밖이면 실패한다', () => {
    expect(
      profileUpdateSchema.safeParse({ ...valid, nickname: '' }).success,
    ).toBe(false)
    expect(
      profileUpdateSchema.safeParse({ ...valid, nickname: '아리스 왕자' })
        .success,
    ).toBe(false)
  })

  it('생년월일과 표시 언어는 본문에 실을 수 없다', () => {
    // 저장 계약에 수정 수단이 없고(§6 D-14) 표시 언어는 브라우저 로컬 전용이다(SD-30).
    expect(
      profileUpdateSchema.safeParse({ ...valid, birthDate: '2001-04-16' })
        .success,
    ).toBe(false)
    expect(
      profileUpdateSchema.safeParse({ ...valid, language: 'ko' }).success,
    ).toBe(false)
  })

  it('국가는 대문자 두 자리 코드만 받고 미상 값도 유효하다', () => {
    expect(
      profileUpdateSchema.safeParse({ ...valid, countryCode: 'ZZ' }).success,
    ).toBe(true)
    expect(
      profileUpdateSchema.safeParse({ ...valid, countryCode: 'kr' }).success,
    ).toBe(false)
    expect(
      profileUpdateSchema.safeParse({ ...valid, countryCode: 'KOR' }).success,
    ).toBe(false)
  })
})

/**
 * 프로필 조회 계약 — SPEC-FDH-209-web §4 케이스 33·34 (→ARCH-FDH-209 §7).
 *
 * 조회 스키마는 **옛·새 서버 응답을 모두** 받는다. 호환이 최종 모양이라 이 두 케이스는 지우지
 * 않는다(§4) — 어느 한쪽이 먼저 배포돼도 프로필 화면이 parse에서 죽지 않는다는 것이 여기서
 * 고정된다.
 */
describe('userProfileSchema', () => {
  const profile = {
    birthDate: '2001-04-16',
    nickname: 'meowing',
    nicknameCode: '184233',
    gender: 'FEMALE',
    countryCode: 'KR',
  }
  const account = {
    name: '의현',
    email: 'yris.user@gmail.com',
    provider: 'GOOGLE',
  }
  const oldResponse = {
    ...profile,
    language: 'ko',
    languageSource: 'saved',
    profileImageUrl: 'https://cdn.yris.test/avatars/1.png',
  }
  const newResponse = { account, ...profile }

  it('옛 조회 응답은 language·profileImageUrl을 담고 account가 없어도 parse에 성공하고 계정 카드 자리를 비워 둔다', () => {
    const parsed = toUserProfile(userProfileSchema.parse(oldResponse))

    // 옛 3필드는 버리고, 없는 account를 빈 값으로 채우지 않는다 — 채우면 카드가 빈 칸 셋으로
    // 그려진다(§9). 키 자체가 없어야 화면이 카드를 건너뛴다.
    expect(parsed).toStrictEqual(profile)
  })

  it('새 조회 응답은 account를 담고 제거된 3필드 없이 parse에 성공하고 계정 카드를 채운다', () => {
    const parsed = toUserProfile(userProfileSchema.parse(newResponse))

    expect(parsed).toStrictEqual({ account, ...profile })
  })

  it('로그인 수단은 GOOGLE·KAKAO·NAVER 셋이다', () => {
    for (const provider of ['GOOGLE', 'KAKAO', 'NAVER']) {
      expect(
        userProfileSchema.safeParse({
          ...newResponse,
          account: { ...account, provider },
        }).success,
      ).toBe(true)
    }
    expect(
      userProfileSchema.safeParse({
        ...newResponse,
        account: { ...account, provider: 'APPLE' },
      }).success,
    ).toBe(false)
  })

  it('닉네임과 식별 코드는 null을 받지 않는다', () => {
    // V19 뒤 NOT NULL이라 옛 서버도 null을 주지 않는다(ARCH-FDH-128 §6 D-4).
    expect(
      userProfileSchema.safeParse({ ...newResponse, nickname: null }).success,
    ).toBe(false)
    expect(
      userProfileSchema.safeParse({ ...newResponse, nicknameCode: null })
        .success,
    ).toBe(false)
  })

  it('식별 코드는 형식을 묻지 않고 받은 문자열 그대로 둔다', () => {
    // 형식은 서버가 지킨다 — 한 필드가 어긋나 조회 전체가 실패하면 화면이 통째로 오류가 된다(§3.5).
    const parsed = userProfileSchema.parse({
      ...newResponse,
      nicknameCode: '001233',
    })

    expect(parsed.nicknameCode).toBe('001233')
  })

  it('계약 밖 필드나 필수 누락은 실패한다', () => {
    expect(
      userProfileSchema.safeParse({ ...newResponse, email: 'x@y.z' }).success,
    ).toBe(false)
    expect(
      userProfileSchema.safeParse({
        ...newResponse,
        account: { ...account, id: 1 },
      }).success,
    ).toBe(false)
    expect(
      userProfileSchema.safeParse({
        account,
        nickname: 'meowing',
        nicknameCode: '184233',
        gender: 'FEMALE',
        countryCode: 'KR',
      }).success,
    ).toBe(false)
  })
})

/** 저장 응답 — ARCH-FDH-209 §6 LD-6. 조회 응답에서 `account`만 뺀 모양이다. */
describe('profileSaveSchema', () => {
  const saved = {
    birthDate: '2001-04-16',
    nickname: 'meowing',
    nicknameCode: '184234',
    gender: 'FEMALE',
    countryCode: 'ZZ',
  }

  it('저장된 프로필 5종으로 성립한다', () => {
    expect(profileSaveSchema.parse(saved)).toStrictEqual(saved)
  })

  it('계정 정보나 옛 3필드를 실으면 실패한다', () => {
    // 저장 응답은 이 화면이 못 바꾸는 account를 싣지 않는다 — 실리면 계약이 바뀐 것이다.
    expect(
      profileSaveSchema.safeParse({
        ...saved,
        account: { name: '의현', email: 'a@b.c', provider: 'GOOGLE' },
      }).success,
    ).toBe(false)
    expect(
      profileSaveSchema.safeParse({ ...saved, language: 'ko' }).success,
    ).toBe(false)
  })

  it('닉네임과 식별 코드는 null을 받지 않는다', () => {
    expect(
      profileSaveSchema.safeParse({ ...saved, nicknameCode: null }).success,
    ).toBe(false)
  })
})

describe('toProfileUpdate', () => {
  it('조회 결과에서 저장 대상 세 항목만 남긴다', () => {
    const form = toProfileUpdate({
      account: { name: '의현', email: 'a@b.c', provider: 'GOOGLE' },
      birthDate: '2001-04-16',
      nickname: 'meowing',
      nicknameCode: '184233',
      gender: 'MALE',
      countryCode: 'KR',
    })

    // 생년월일·코드·계정 정보는 저장 계약에 없다(ARCH-FDH-128 §6 D-12 · D-14).
    expect(form).toStrictEqual({
      nickname: 'meowing',
      gender: 'MALE',
      countryCode: 'KR',
    })
  })
})
