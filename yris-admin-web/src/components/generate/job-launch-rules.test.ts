import { describe, expect, it } from 'vitest'
import {
  buildLaunchArgv,
  deriveInitialJobType,
  overlapsCompleted,
  prefillRange,
  resolveJobType,
  validateRange,
} from './job-launch-rules'

describe('deriveInitialJobType', () => {
  it('성공한 실행이 없으면 온보딩으로 시작한다', () => {
    expect(deriveInitialJobType(null)).toBe('onboarding')
  })

  it('진행 회차가 있으면 증분으로 시작한다', () => {
    expect(deriveInitialJobType(7)).toBe('incremental')
  })
})

describe('prefillRange', () => {
  it('증분은 진행 회차 다음부터 열 편을 채운다', () => {
    expect(prefillRange('incremental', 7)).toStrictEqual({
      start: '8',
      end: '17',
    })
  })

  it('온보딩은 1화부터 열 편을 채운다', () => {
    expect(prefillRange('onboarding', 7)).toStrictEqual({
      start: '1',
      end: '10',
    })
  })

  it('성공한 잡이 없는 작품의 증분은 구간을 비워 둔다', () => {
    expect(prefillRange('incremental', null)).toStrictEqual({
      start: '',
      end: '',
    })
  })
})

describe('validateRange', () => {
  it('시작이 진행 회차 다음이면 구간이 선다', () => {
    const validation = validateRange({ start: '8', end: '17' }, 7)

    expect(validation.startError).toBeNull()
    expect(validation.range).toStrictEqual({ start: 8, end: 17 })
  })

  it('시작이 상한을 넘으면 상한과 이유를 알린다', () => {
    const validation = validateRange({ start: '9', end: '17' }, 7)

    expect(validation.startError).toBe(
      '시작 회차는 8화까지입니다 — 회차를 건너뛰면 나중에 빈 회차를 메우며 이후 회차를 다시 만들어야 합니다',
    )
    expect(validation.range).toBeNull()
  })

  it('성공 이력이 없는 작품의 상한은 1화다', () => {
    expect(validateRange({ start: '2', end: '10' }, null).startError).toBe(
      '시작 회차는 1화까지입니다 — 회차를 건너뛰면 나중에 빈 회차를 메우며 이후 회차를 다시 만들어야 합니다',
    )
  })

  it('끝이 시작보다 앞서면 구간이 서지 않는다', () => {
    const validation = validateRange({ start: '1', end: '0' }, 7)

    expect(validation.endError).not.toBeNull()
    expect(validation.range).toBeNull()
  })

  it('정수가 아닌 입력은 형식 오류로 막는다', () => {
    const validation = validateRange({ start: '1', end: '3.5' }, 7)

    expect(validation.endError).toBe('회차는 1 이상의 정수로 입력하세요')
    expect(validation.range).toBeNull()
  })

  it('빈 입력도 형식 오류로 막는다', () => {
    expect(validateRange({ start: '', end: '10' }, 7).range).toBeNull()
  })
})

describe('resolveJobType', () => {
  it('시작이 1이면 진행 상태와 무관하게 온보딩으로 판별한다', () => {
    expect(resolveJobType({ start: 1, end: 10 }, 7)).toBe('onboarding')
  })

  it('시작이 1보다 크면 증분으로 판별한다', () => {
    expect(resolveJobType({ start: 8, end: 17 }, 7)).toBe('incremental')
  })

  it('구간을 생략하면 성공 이력 유무가 유형을 가른다', () => {
    expect(resolveJobType(undefined, null)).toBe('onboarding')
    expect(resolveJobType(undefined, 7)).toBe('incremental')
  })
})

describe('overlapsCompleted', () => {
  it('지정 범위가 만들어둔 회차와 겹치면 참이다', () => {
    expect(overlapsCompleted({ start: 1, end: 10 }, 12)).toBe(true)
  })

  it('만들어둔 회차 뒤에서 시작하면 겹치지 않는다', () => {
    expect(overlapsCompleted({ start: 13, end: 20 }, 12)).toBe(false)
  })

  it('자동 결정에는 지정 범위가 없어 겹치지 않는다', () => {
    expect(overlapsCompleted(undefined, 12)).toBe(false)
  })
})

describe('buildLaunchArgv', () => {
  it('유형·구간·명령 범위를 지정하면 세 플래그를 모두 싣는다', () => {
    const argv = buildLaunchArgv({
      episodeRange: { start: 8, end: 17 },
      commandScope: ['command-a', 'command-b'],
      progressedThrough: 7,
    })

    expect(argv).toBe(
      '--job-type incremental --episode-range 8-17 --command-scope command-a,command-b',
    )
  })

  it('자동 결정·미소화 전체면 유형 플래그만 남는다', () => {
    const argv = buildLaunchArgv({
      episodeRange: undefined,
      commandScope: undefined,
      progressedThrough: 7,
    })

    expect(argv).toBe('--job-type incremental')
  })

  it('증분을 골라도 시작이 1이면 온보딩으로 표시된다', () => {
    const argv = buildLaunchArgv({
      episodeRange: { start: 1, end: 10 },
      commandScope: undefined,
      progressedThrough: 7,
    })

    expect(argv).toBe('--job-type onboarding --episode-range 1-10')
  })
})
