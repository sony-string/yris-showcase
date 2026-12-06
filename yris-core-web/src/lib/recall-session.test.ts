import { describe, expect, it } from 'vitest'
import {
  clearRecallMemos,
  currentRecallUid,
  readRecallMemo,
  recallMemoKey,
  uidFromAccessToken,
  writeRecallMemo,
} from '@/lib/recall-session'
import { useAuthStore } from '@/stores/auth-store'
import type { RecallMemo } from '@/schemas/episode-recall'

/**
 * 대화 메모 저장소 (SPEC-FDH-112-web §3.5) — 화면 케이스(61·55·47)의 바닥을 유닛으로 고정한다.
 * 화면 동작 자체는 `hooks/use-recall-chat.recovery.test.tsx`가 본다.
 */

function fakeAccessToken(sub: string): string {
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/=+$/, '')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
  return `${encode({ alg: 'HS256' })}.${encode({ sub, exp: 9_999_999_999 })}.sig`
}

const memo: RecallMemo = {
  chatId: '6f1c1f2e-8f0e-4a51-9d7c-1e2b3c4d5e6f',
  uid: 'uid-a',
  lang: 'ko',
  nextSeq: 2,
  answered: true,
  bubbles: [],
  pending: null,
}

describe('recall-session', () => {
  it('쓴 메모를 같은 작품 키로 다시 읽는다', () => {
    writeRecallMemo(7, memo)

    expect(readRecallMemo(7)).toStrictEqual(memo)
    expect(readRecallMemo(8)).toBeNull()
  })

  it('JSON이 깨졌거나 스키마에 맞지 않으면 지우고 없는 것으로 본다', () => {
    window.sessionStorage.setItem(recallMemoKey(7), '{not json')
    expect(readRecallMemo(7)).toBeNull()
    expect(window.sessionStorage.getItem(recallMemoKey(7))).toBeNull()

    window.sessionStorage.setItem(
      recallMemoKey(8),
      JSON.stringify({ ...memo, extra: 1 }),
    )
    expect(readRecallMemo(8)).toBeNull()
    expect(window.sessionStorage.getItem(recallMemoKey(8))).toBeNull()
  })

  it('yris.recall. 키만 전부 지운다', () => {
    writeRecallMemo(7, memo)
    writeRecallMemo(8, memo)
    window.sessionStorage.setItem('other.key', 'keep')

    clearRecallMemos()

    expect(window.sessionStorage.getItem(recallMemoKey(7))).toBeNull()
    expect(window.sessionStorage.getItem(recallMemoKey(8))).toBeNull()
    expect(window.sessionStorage.getItem('other.key')).toBe('keep')
  })

  it('AT payload의 sub를 소문자로 읽고, 읽을 수 없으면 빈 문자열이다', () => {
    expect(uidFromAccessToken(fakeAccessToken('ABC-Uid'))).toBe('abc-uid')
    expect(uidFromAccessToken('mock-access-token')).toBe('')
    expect(uidFromAccessToken('a.%%%.c')).toBe('')
  })

  it('AT가 없으면 현재 계정은 null이다(대조하지 않는다)', () => {
    expect(currentRecallUid()).toBeNull()
    useAuthStore.getState().setAccessToken(fakeAccessToken('uid-b'))
    expect(currentRecallUid()).toBe('uid-b')
  })
})
