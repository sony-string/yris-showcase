import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  READING_HISTORY_VERSION,
  readingHistoryAdapter,
} from '@/lib/reading-history'
import { STORAGE_KEYS } from '@/lib/storage'

/**
 * 로컬 저장 모듈 (SPEC-FDH-121-progress-fe §4 케이스 1·2·3·6·7·8·9·10·26 — 단위 계층).
 *
 * 저장소는 실물 `window.localStorage`를 쓴다 — 모킹은 네트워크 레벨(MSW)뿐이고, 이 모듈의
 * 관심사가 곧 저장소 왕복이라 대역으로 바꾸면 검증할 것이 남지 않는다.
 */

const ANIME = 42

function storedRaw(): string | null {
  return window.localStorage.getItem(STORAGE_KEYS.readingHistory)
}

function stored(): Record<string, unknown> {
  return JSON.parse(storedRaw() ?? '{}') as Record<string, unknown>
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('읽음 이력 로컬 어댑터', () => {
  it('케이스 1 — 비로그인 선언은 진행도 축에 저장되고 저장분에 v가 포함된다', () => {
    readingHistoryAdapter.declareProgress(ANIME, { season: 2, episode: 5 })

    const snapshot = stored()
    expect(snapshot.v).toBe(READING_HISTORY_VERSION)
    expect(snapshot.progress).toEqual({
      '42': { season: 2, episode: 5, updatedAt: expect.any(Number) },
    })
  })

  it('케이스 2 — 조회 성립 기록은 최근 조회 축만 갱신한다', () => {
    readingHistoryAdapter.recordRecentView(ANIME, { season: 1, episode: 3 })

    const snapshot = stored()
    expect(snapshot.recentView).toEqual({
      '42': { season: 1, episode: 3, updatedAt: expect.any(Number) },
    })
    expect(snapshot.progress).toEqual({})
  })

  it('케이스 3 — 한 축의 기록이 반대 축의 값을 바꾸지 않는다', () => {
    readingHistoryAdapter.declareProgress(ANIME, { season: 2, episode: 5 })
    const progressBefore = stored().progress

    readingHistoryAdapter.recordRecentView(ANIME, { season: 1, episode: 1 })

    expect(stored().progress).toEqual(progressBefore)
    // 대소 제약도 없다 — 최근 조회가 진행도보다 낮아도 둘 다 그대로 남는다.
    expect(readingHistoryAdapter.recentView(ANIME)).toEqual({
      season: 1,
      episode: 1,
    })
  })

  it('케이스 6 — 판이 다르거나 깨진 저장분은 이력 없음으로 취급한다', () => {
    const discarded = [
      // v가 다른 판
      JSON.stringify({ v: 2, progress: { '42': ok() }, recentView: {} }),
      // v가 아예 없는 구형
      JSON.stringify({ progress: { '42': ok() }, recentView: {} }),
      // JSON이 아님
      '{not json',
    ]

    for (const raw of discarded) {
      window.localStorage.setItem(STORAGE_KEYS.readingHistory, raw)
      expect(readingHistoryAdapter.landing(ANIME)).toBeNull()
      expect(readingHistoryAdapter.snapshot()).toBeNull()
    }
  })

  it('케이스 7 — 저장소 접근이 막혀도 예외가 밖으로 새지 않는다', () => {
    // 인스턴스 메서드에 스파이를 꽂지 않는다: jsdom의 `Storage`는 Proxy라 인스턴스에 건
    // `getItem`/`setItem` 정의가 프로토타입 메서드를 가리지 못하고 **저장 항목** 쪽으로 흘러,
    // 스파이가 조용히 안 걸린다. 그러면 진짜 저장소가 그대로 돌아 "막힌 저장소"라는 전제가
    // 사라지고, 이 테스트는 통과하는 대신 아무것도 검증하지 않게 된다.
    //
    // 로컬에서 초록이었던 것은 우연이다 — Node 25에서는 `src/test/setup.ts`가 localStorage를
    // 평범한 객체(메모리 대역)로 덮어서 스파이가 걸린다. CI는 Node 24라 jsdom 실물이 오고
    // 거기서만 깨졌다. 접근자 자체를 갈아 끼우면 두 환경에서 같게 성립한다 —
    // `readStored`·`writeStored`가 호출 시점에 `window.localStorage`를 읽기 때문이다.
    const blocked = {
      get length(): number {
        throw new Error('SecurityError')
      },
      key: () => {
        throw new Error('SecurityError')
      },
      getItem: () => {
        throw new Error('SecurityError')
      },
      setItem: () => {
        throw new Error('QuotaExceededError')
      },
      removeItem: () => {
        throw new Error('SecurityError')
      },
      // `clear`만 무해하게 둔다 — 복구가 어긋나도 setup의 afterEach가 여기서 죽지 않는다.
      clear: () => {},
    } as unknown as Storage
    const original = Object.getOwnPropertyDescriptor(window, 'localStorage')
    Object.defineProperty(window, 'localStorage', {
      configurable: true,
      value: blocked,
    })

    try {
      expect(() =>
        readingHistoryAdapter.declareProgress(ANIME, { season: 1, episode: 1 }),
      ).not.toThrow()
      expect(readingHistoryAdapter.landing(ANIME)).toBeNull()
      expect(readingHistoryAdapter.snapshot()).toBeNull()
    } finally {
      if (original) {
        Object.defineProperty(window, 'localStorage', original)
      } else {
        Reflect.deleteProperty(window, 'localStorage')
      }
    }
  })

  it('케이스 8 — 착지는 최근 조회, 없으면 진행도, 둘 다 없으면 null이다', () => {
    expect(readingHistoryAdapter.landing(ANIME)).toBeNull()

    readingHistoryAdapter.declareProgress(ANIME, { season: 1, episode: 2 })
    expect(readingHistoryAdapter.landing(ANIME)).toEqual({
      season: 1,
      episode: 2,
    })

    readingHistoryAdapter.recordRecentView(ANIME, { season: 3, episode: 7 })
    expect(readingHistoryAdapter.landing(ANIME)).toEqual({
      season: 3,
      episode: 7,
    })
  })

  it('케이스 9 — 스냅샷은 서버 요청 본문과 같은 모양이다', () => {
    readingHistoryAdapter.declareProgress(ANIME, { season: 2, episode: 5 })
    readingHistoryAdapter.recordRecentView(7, { season: 1, episode: 1 })

    expect(readingHistoryAdapter.snapshot()).toEqual({
      v: 1,
      progress: {
        '42': { season: 2, episode: 5, updatedAt: expect.any(Number) },
      },
      recentView: {
        '7': { season: 1, episode: 1, updatedAt: expect.any(Number) },
      },
    })
  })

  it('케이스 10 — 저장분이 없으면 스냅샷은 null이다', () => {
    expect(readingHistoryAdapter.snapshot()).toBeNull()

    // 키는 있는데 두 축이 모두 빈 경우도 "없음"이다 — 트리거가 이 판정 하나에 걸려 있다.
    window.localStorage.setItem(
      STORAGE_KEYS.readingHistory,
      JSON.stringify({ v: 1, progress: {}, recentView: {} }),
    )
    expect(readingHistoryAdapter.snapshot()).toBeNull()
  })

  it('케이스 26 — 한 축만 차 있어도 반대 축 키는 빈 객체로 남는다', () => {
    readingHistoryAdapter.declareProgress(ANIME, { season: 2, episode: 5 })

    const snapshot = readingHistoryAdapter.snapshot()
    // 서버는 두 축 객체를 모두 필수로 받는다 — 키가 빠지면 형식 위반 400으로 전체가 거부되고,
    // 400은 재시도를 주지 않으므로 사용자 데이터가 막다른 길로 간다.
    expect(snapshot).not.toBeNull()
    expect(Object.keys(snapshot ?? {})).toContain('recentView')
    expect(snapshot?.recentView).toEqual({})
  })

  it('clear는 키를 지운다 — 로그아웃·동기화 종료가 부르는 유일한 정리 경로', () => {
    readingHistoryAdapter.declareProgress(ANIME, { season: 1, episode: 1 })
    expect(storedRaw()).not.toBeNull()

    readingHistoryAdapter.clear()

    expect(storedRaw()).toBeNull()
    expect(readingHistoryAdapter.snapshot()).toBeNull()
  })
})

function ok() {
  return { season: 1, episode: 1, updatedAt: 1_753_142_400_000 }
}
