import { describe, expect, it } from 'vitest'
import { admitSnapshot, openSnapshotGate } from '@/lib/recall-chat'

/**
 * 스냅샷 반영 관문 (SPEC-FDH-112-web §2.5 2~4) — 케이스 15·16의 입력을 그대로 넣는다.
 *
 * 화면에서는 탭당 요청이 1개이고 최종을 받으면 루프가 멈춰, 같은 순번의 최종 뒤 스냅샷이 네트워크로
 * 오지 않는다. 그래서 상태 기계가 POST 202·GET 200을 넘기는 이 관문에 직접 넣어 본다. 관문이
 * `final`을 준 스냅샷만 말풍선이 된다(`RecallChatController.applySnapshot`). 화면 쪽은
 * `hooks/use-recall-chat.test.tsx`의 케이스 14·15·16 보강이 본다.
 */

describe('스냅샷 반영 관문 (§2.5)', () => {
  it('케이스 15 — 같은 seq에서 succeeded 뒤 running이 오면 버린다', () => {
    const gate = openSnapshotGate(1)

    expect(admitSnapshot(gate, { seq: 1, status: 'running' })).toBe('progress')
    expect(admitSnapshot(gate, { seq: 1, status: 'succeeded' })).toBe('final')
    expect(admitSnapshot(gate, { seq: 1, status: 'running' })).toBe('drop')
    expect(admitSnapshot(gate, { seq: 1, status: 'queued' })).toBe('drop')
  })

  it('케이스 16 — 같은 succeeded가 두 번 와도 반영은 1번이라 봇 말풍선은 1개다', () => {
    const gate = openSnapshotGate(1)
    const verdicts = [
      admitSnapshot(gate, { seq: 1, status: 'succeeded' }),
      admitSnapshot(gate, { seq: 1, status: 'succeeded' }),
    ]

    expect(verdicts).toEqual(['final', 'drop'])
    expect(verdicts.filter((verdict) => verdict === 'final')).toHaveLength(1)
  })

  it('최종은 순번당 1번 — succeeded 뒤 다른 최종(failed·timed_out)도 버린다', () => {
    const gate = openSnapshotGate(2)

    expect(admitSnapshot(gate, { seq: 2, status: 'succeeded' })).toBe('final')
    expect(admitSnapshot(gate, { seq: 2, status: 'failed' })).toBe('drop')
    expect(admitSnapshot(gate, { seq: 2, status: 'timed_out' })).toBe('drop')
  })

  it('기다리는 순번보다 앞은 버리고(케이스 14), 뒤면 다른 탭이 이어 보낸 것이다(§2.5 3)', () => {
    const gate = openSnapshotGate(2)

    expect(admitSnapshot(gate, { seq: 1, status: 'succeeded' })).toBe('drop')
    // 버린 스냅샷은 관문을 올리지 않는다 — 이 순번의 첫 최종은 그대로 받는다.
    expect(admitSnapshot(gate, { seq: 2, status: 'succeeded' })).toBe('final')
    expect(
      admitSnapshot(openSnapshotGate(2), { seq: 3, status: 'queued' }),
    ).toBe('superseded')
  })
})
