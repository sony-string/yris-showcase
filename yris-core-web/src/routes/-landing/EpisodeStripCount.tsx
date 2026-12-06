/** 숫자가 바뀐 방향 — 늘면 아래에서 굴러 올라오고, 줄면 위에서 내려온다. 처음엔 움직이지 않는다. */
export type RollDirection = 'up' | 'down' | 'none'

const ROLL_CLASS: Record<RollDirection, string> = {
  up: 'motion-safe:animate-landing-roll-up',
  down: 'motion-safe:animate-landing-roll-down',
  none: '',
}

interface EpisodeStripCountProps {
  value: number
  direction: RollDirection
}

/**
 * 「N화까지」의 N — 값이 바뀌면 새 숫자가 한 칸 굴러 들어온다(240ms, 움직임 줄이기면 즉시).
 *
 * 숫자 칸은 한 줄 높이로 잘라 두고, 값이 바뀔 때마다 `key`로 안쪽 글자를 새로 붙여 애니메이션을
 * 다시 튼다. `<Trans>`의 자리 요소로 넘겨도 된다 — 넘겨받은 자식 글자는 쓰지 않고 `value`를 그린다.
 */
export function EpisodeStripCount({
  value,
  direction,
}: EpisodeStripCountProps) {
  return (
    <span className="inline-flex h-[1lh] overflow-hidden align-bottom tabular-nums">
      <span key={value} className={`block ${ROLL_CLASS[direction]}`}>
        {value}
      </span>
    </span>
  )
}
