import { describe, expect, it } from 'vitest'
import {
  reconsentSubmissionSchema,
  refreshResponseSchema,
  signupSubmissionSchema,
} from '@/schemas/auth'

/** 케이스 40 중 인증 계약 몫 (§3.6) — 요청 본문도 경계에서 검증한다. */
describe('refreshResponseSchema', () => {
  it('AT 하나만 담긴 응답을 통과시킨다', () => {
    expect(refreshResponseSchema.parse({ accessToken: 'jwt' })).toStrictEqual({
      accessToken: 'jwt',
    })
  })

  it('빈 문자열 AT나 여분 필드는 실패한다', () => {
    expect(refreshResponseSchema.safeParse({ accessToken: '' }).success).toBe(
      false,
    )
    expect(
      refreshResponseSchema.safeParse({ accessToken: 'jwt', refreshToken: 'x' })
        .success,
    ).toBe(false)
  })
})

describe('signupSubmissionSchema', () => {
  const valid = {
    consents: [
      { policySlug: 'privacy-policy', version: 3 },
      { policySlug: 'terms', version: 2 },
    ],
    profile: { birthDate: '2001-04-16' },
  }

  it('동의 2건과 생년월일만으로 성립한다', () => {
    expect(signupSubmissionSchema.parse(valid)).toStrictEqual(valid)
  })

  it('생년월일 밖의 프로필 항목을 실으면 실패한다', () => {
    // 가입 본문의 프로필은 생년월일 하나다(ARCH-FDH-128 §6 D-11 · SD-26). 닉네임·성별·국가는
    // 가입 트랜잭션이 채우고 퍼널 2/2가 저장 계약으로 보낸다 — 옛 폼이 되살아나면 여기서 잡힌다.
    const result = signupSubmissionSchema.safeParse({
      ...valid,
      profile: {
        birthDate: '2001-04-16',
        nickname: 'meowing',
        gender: 'MALE',
        countryCode: 'KR',
        language: 'ko',
      },
    })

    expect(result.success).toBe(false)
  })

  it('표시 언어 필드를 담지 않는다 — 동의 이력에 언어를 기록하지 않는다', () => {
    // ARCH §4 ⑦(`user_policy_consent.lang` 제거) · 케이스 8. 옛 구현이 실어 보내던 `lang`이
    // 다시 들어오면 여기서 잡힌다.
    const result = signupSubmissionSchema.safeParse({ ...valid, lang: 'ko' })

    expect(result.success).toBe(false)
  })

  it('생년월일이 없으면 실패한다 — 법률 필수라 요청 자체를 만들지 않는다', () => {
    const result = signupSubmissionSchema.safeParse({
      ...valid,
      profile: { nickname: 'meowing' },
    })

    expect(result.success).toBe(false)
  })

  it('생년월일이 ISO date 형식이 아니면 실패한다', () => {
    expect(
      signupSubmissionSchema.safeParse({
        ...valid,
        profile: { birthDate: '2001/04/16' },
      }).success,
    ).toBe(false)
  })

  it('닉네임 코드는 요청에 실을 수 없다 — 서버 발급 전용이다', () => {
    const result = signupSubmissionSchema.safeParse({
      ...valid,
      profile: { birthDate: '2001-04-16', nicknameCode: '001233' },
    })

    expect(result.success).toBe(false)
  })

  it('동의가 0건이면 실패한다', () => {
    expect(
      signupSubmissionSchema.safeParse({ ...valid, consents: [] }).success,
    ).toBe(false)
  })
})

describe('reconsentSubmissionSchema', () => {
  it('개정분 동의만 담는다', () => {
    const submission = { consents: [{ policySlug: 'terms', version: 2 }] }

    expect(reconsentSubmissionSchema.parse(submission)).toStrictEqual(
      submission,
    )
  })

  it('프로필을 담으면 실패한다 — 재동의는 프로필을 다루지 않는다', () => {
    const result = reconsentSubmissionSchema.safeParse({
      consents: [{ policySlug: 'terms', version: 2 }],
      profile: { birthDate: '2001-04-16' },
    })

    expect(result.success).toBe(false)
  })
})
