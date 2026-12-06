import { describe, expect, it } from 'vitest'
import {
  applySnapshot,
  applyViewerCount,
  memberLabel,
  sortMembers,
} from '@/lib/cowatch/room/apply'
import {
  roomStateSnapshotSchema,
  viewerCountEventSchema,
  type Member,
} from '@/schemas/room-events'
import {
  JUNHO,
  MINWOO,
  R,
  UIHYEON,
  YEONGPYO,
  snapshotOf,
  viewerCount,
} from '@/test/cowatch/room-testbed'

const MEMBERS = [MINWOO, YEONGPYO, JUNHO, UIHYEON]
const labels = (members: Member[]) =>
  members.map((member) => memberLabel(member, '알 수 없음'))

describe('sortMembers', () => {
  it('방장 → 나 → 나머지 닉네임 가나다순으로 민우·영표·의현·준호다 — #15', () => {
    expect(labels(sortMembers(MEMBERS, 'U1', 'U3'))).toEqual([
      '민우#001233',
      '영표#000412',
      '의현#007781',
      '준호#000077',
    ])
  })

  it('내가 방장이면 한 줄에 둘 다 붙어 맨 위이고 나머지는 가나다순이다 — #16', () => {
    expect(labels(sortMembers(MEMBERS, 'U1', 'U1'))).toEqual([
      '민우#001233',
      '영표#000412',
      '의현#007781',
      '준호#000077',
    ])
  })

  it('닉네임이 null인 줄은 「알 수 없음」만 쓰고 맨 뒤에 두며 그 안은 userId 순이다 — #17', () => {
    const unknownB = {
      ...JUNHO,
      userId: 'U2',
      nickname: null,
      nicknameCode: null,
    }
    const unknownA = {
      ...JUNHO,
      userId: 'U0',
      nickname: null,
      nicknameCode: null,
    }

    const sorted = sortMembers(
      [unknownB, MINWOO, unknownA, YEONGPYO, UIHYEON],
      'U1',
      'U3',
    )

    expect(sorted.map((member) => member.userId)).toEqual([
      'U1',
      'U3',
      'U4',
      'U0',
      'U2',
    ])
    expect(labels(sorted).slice(-2)).toEqual(['알 수 없음', '알 수 없음'])
  })

  it('닉네임이 같으면 식별 코드 오름차순이다', () => {
    const twin = { ...UIHYEON, userId: 'U9', nicknameCode: '000001' }

    expect(
      sortMembers([UIHYEON, twin], 'U1', 'U3').map((m) => m.nicknameCode),
    ).toEqual(['000001', '007781'])
  })
})

describe('applyViewerCount', () => {
  const record = applySnapshot(
    null,
    roomStateSnapshotSchema.parse(snapshotOf(R)),
    {
      myUid: 'U3',
      connection: null,
      now: 0,
    },
  )
  const payload = (memberVersion: number) =>
    viewerCountEventSchema.parse(viewerCount(memberVersion)).payload

  it.each([
    [51, 'stale'],
    [52, 'stale'],
    [53, 'applied'],
    [54, 'gap'],
  ] as const)('가진 52에 v%s면 %s다 — #19·#20 경계', (version, kind) => {
    expect(applyViewerCount(record, payload(version), 'U3', 0).kind).toBe(kind)
  })

  it('목록 버전을 모르면 틈으로 본다 — #20', () => {
    const unknown = { ...record, members: null, memberVersion: null }

    expect(applyViewerCount(unknown, payload(53), 'U3', 0).kind).toBe('gap')
  })
})
