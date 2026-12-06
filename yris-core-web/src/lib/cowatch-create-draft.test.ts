import { describe, expect, it, vi } from 'vitest'
import {
  CREATE_DRAFT_STORAGE_KEY,
  clearCreateDraft,
  readCreateDraft,
  saveCreateDraft,
} from '@/lib/cowatch-create-draft'
import type { CreateDraft } from '@/lib/cowatch-create-draft'

const DRAFT: CreateDraft = {
  cowatchTitleId: 17,
  animeTitle: { ko: '진격의 거인', en: 'Attack on Titan' },
  startCowatchEpisodeId: 4127,
  endCowatchEpisodeId: 4138,
  title: '3기 정주행',
  visibility: 'PRIVATE',
  joinNotice: false,
  provider: 'TVING',
}

describe('saveCreateDraft · readCreateDraft', () => {
  it('저장한 입력값을 그대로 복원한다', () => {
    saveCreateDraft(DRAFT)

    expect(readCreateDraft()).toStrictEqual(DRAFT)
  })

  it('입장 알림 칸이 없는 보관본은 켬으로 복원한다', () => {
    const { joinNotice: _joinNotice, ...older } = DRAFT
    void _joinNotice
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({ v: 1, ...older }),
    )

    expect(readCreateDraft()).toStrictEqual({ ...older, joinNotice: true })
  })

  it('OTT 칸이 없는 옛 v1 보관본은 OTT를 안 고른 채(null) 복원한다', () => {
    const { provider: _provider, ...older } = DRAFT
    void _provider
    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({ v: 1, ...older }),
    )

    expect(readCreateDraft()).toStrictEqual({ ...older, provider: null })
  })

  it('저장본에 비밀번호 키가 없다', () => {
    saveCreateDraft(DRAFT)

    const raw = window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)
    expect(raw).not.toBeNull()
    expect(Object.keys(JSON.parse(raw ?? '{}'))).not.toContain('joinCode')
  })

  it('저장 값 형식이 깨지면 빈 폼이고 키를 지운다', () => {
    window.sessionStorage.setItem(CREATE_DRAFT_STORAGE_KEY, '{not json')
    expect(readCreateDraft()).toBeNull()
    expect(window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)).toBeNull()

    window.sessionStorage.setItem(
      CREATE_DRAFT_STORAGE_KEY,
      JSON.stringify({ ...DRAFT, v: 1, visibility: 'SECRET' }),
    )
    expect(readCreateDraft()).toBeNull()
    expect(window.sessionStorage.getItem(CREATE_DRAFT_STORAGE_KEY)).toBeNull()
  })

  it('저장소 접근이 던져도 삼킨다', () => {
    const setItem = vi
      .spyOn(Storage.prototype, 'setItem')
      .mockImplementation(() => {
        throw new Error('막힘')
      })
    const getItem = vi
      .spyOn(Storage.prototype, 'getItem')
      .mockImplementation(() => {
        throw new Error('막힘')
      })

    expect(() => saveCreateDraft(DRAFT)).not.toThrow()
    expect(readCreateDraft()).toBeNull()
    expect(() => clearCreateDraft()).not.toThrow()

    setItem.mockRestore()
    getItem.mockRestore()
  })
})
