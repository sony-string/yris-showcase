import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import { fetchAdminSession, login, logout } from '@/api/auth'

/**
 * MSW 목 세션 (SPEC-FDH-133-auth-fe §4 케이스 42~43).
 *
 * 셋이 모듈 상태를 공유해 로그인 → 조회 → 로그아웃이 한 흐름으로 이어진다. 고정 응답만 내면
 * dev 서버에서 US-4·US-5 시나리오를 손으로 확인할 수 없다.
 *
 * ⚠ 테스트 셋업이 `onUnhandledRequest: 'error'`라, 3종 중 하나라도 빠지면 이 파일이 아니라
 * 인증과 무관한 셸 테스트가 먼저 죽는다.
 */

const ACCOUNT_ID = 'admin-example'
const PASSWORD = 'yris-admin'

describe('MSW 인증 핸들러', () => {
  it('로그인 · 세션 조회 · 로그아웃 셋이 모두 등록돼 미처리 요청 오류가 나지 않는다', async () => {
    await expect(
      login({ id: ACCOUNT_ID, password: PASSWORD }),
    ).resolves.toBeDefined()
    await expect(fetchAdminSession()).resolves.toBeDefined()
    await expect(logout()).resolves.toBeUndefined()
  })

  it('로그인한 뒤 조회하면 그 계정이 나오고 로그아웃하면 조회가 401 이 된다', async () => {
    const session = await login({ id: ACCOUNT_ID, password: PASSWORD })
    expect(session.accountId).toBe(ACCOUNT_ID)

    const looked = await fetchAdminSession()
    expect(looked).toStrictEqual(session)

    await logout()

    await expect(fetchAdminSession()).rejects.toThrow(ApiError)
  })

  it('로그인 전에는 세션 조회가 401 unauthenticated 를 낸다', async () => {
    await expect(fetchAdminSession()).rejects.toMatchObject({
      status: 401,
      type: 'unauthenticated',
    })
  })

  it('비밀번호가 틀리면 401 invalid-credentials 를 낸다', async () => {
    await expect(
      login({ id: ACCOUNT_ID, password: 'wrong' }),
    ).rejects.toMatchObject({
      status: 401,
      type: 'invalid-credentials',
    })
  })

  it('없는 계정도 비밀번호 불일치와 같은 401 invalid-credentials 를 낸다', async () => {
    await expect(
      login({ id: 'no-such-admin', password: PASSWORD }),
    ).rejects.toMatchObject({
      status: 401,
      type: 'invalid-credentials',
    })
  })

  it('아이디가 비어 있으면 400 invalid-request 를 낸다', async () => {
    await expect(login({ id: '  ', password: PASSWORD })).rejects.toMatchObject(
      {
        status: 400,
        type: 'invalid-request',
      },
    )
  })
})
