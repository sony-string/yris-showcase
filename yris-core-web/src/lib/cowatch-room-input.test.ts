import { describe, expect, it } from 'vitest'
import {
  isRoomIdFormat,
  isValidJoinCode,
  isValidRoomTitle,
} from '@/lib/cowatch-room-input'

describe('isValidRoomTitle', () => {
  it('이모지 섞인 50 코드 포인트는 통과하고 51은 거부한다', () => {
    const fifty = '😀'.repeat(10) + '가'.repeat(40)
    expect([...fifty]).toHaveLength(50)
    expect(fifty.length).toBeGreaterThan(50)

    expect(isValidRoomTitle(fifty)).toBe(true)
    expect(isValidRoomTitle(`${fifty}나`)).toBe(false)
  })

  it('공백만·줄바꿈 포함은 거부하고 앞뒤 공백은 걷어서 잰다', () => {
    expect(isValidRoomTitle('   ')).toBe(false)
    expect(isValidRoomTitle('3기\n정주행')).toBe(false)
    expect(isValidRoomTitle('3기 정주행')).toBe(false)
    expect(isValidRoomTitle('  정주행  ')).toBe(true)
  })
})

describe('isValidJoinCode', () => {
  it('「abc 12」·「ab1」·21자·「비번12」는 거부하고 4자·20자는 통과한다', () => {
    expect(isValidJoinCode('abc 12')).toBe(false)
    expect(isValidJoinCode('ab1')).toBe(false)
    expect(isValidJoinCode('a'.repeat(21))).toBe(false)
    expect(isValidJoinCode('비번12')).toBe(false)
    expect(isValidJoinCode('Ab12')).toBe(true)
    expect(isValidJoinCode('A1'.repeat(10))).toBe(true)
  })

  it('앞뒤 공백을 걷지 않는다', () => {
    expect(isValidJoinCode(' Abc123')).toBe(false)
  })
})

describe('isRoomIdFormat', () => {
  it('r_ 뒤 소문자 16진 32자만 받는다', () => {
    expect(isRoomIdFormat('r_00000000000070008000000000000101')).toBe(true)
    expect(isRoomIdFormat('abc')).toBe(false)
    expect(isRoomIdFormat('r_00000000000070008000000000000G01')).toBe(false)
  })
})
