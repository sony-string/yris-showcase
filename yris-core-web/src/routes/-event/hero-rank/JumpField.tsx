import type { CSSProperties } from 'react'
import { Runner } from './Runner'

interface JumpFieldProps {
  /** 방금 뛴 정확도(0~1) — 없으면 아직 도움닫기 중이다. */
  landed: number | undefined
  /** 몇 번째 도전인지 — 바뀌면 사람이 출발선으로 돌아간다. */
  attempt: number
}

const MARKS = ['1m', '2m', '3m'] as const

/** 착지 자리(왼쪽에서 %) — 정확도 0이면 모래판 앞(1.2m), 1이면 맨 끝(3.2m). */
function landingLeft(accuracy: number): string {
  return `${22 + accuracy * 66}%`
}

/** 하늘에 떠가는 구름 한 덩이 — 둥근 조각 셋을 겹친다. */
function Cloud({ className }: { className: string }) {
  return (
    <span className={`absolute flex items-end ${className}`}>
      <span className="h-3 w-5 rounded-full bg-white" />
      <span className="-ml-2 h-5 w-6 rounded-full bg-white" />
      <span className="-ml-2 h-3 w-5 rounded-full bg-white" />
    </span>
  )
}

/**
 * 멀리뛰기 경기장 — 구름 낀 하늘, 왼쪽 도움닫기 길, 오른쪽 모래판과 거리 눈금. 도움닫기 중에는 사람이 통통 뛰고,
 * 멈추면 포물선을 그리며 날아가 착지 자리에 깃발이 선다. 직접 그린 장식이라 읽지 않는다(기록은 글로 따로 보인다).
 */
export function JumpField({ landed, attempt }: JumpFieldProps) {
  const isFlying = landed !== undefined
  const style = isFlying
    ? ({ '--hr-land': landingLeft(landed) } as CSSProperties)
    : undefined

  return (
    <div
      aria-hidden="true"
      className="relative h-32 w-full overflow-hidden rounded-2xl border-[3px] border-(--hr-ink) bg-[linear-gradient(#cfeaff_0_62%,#7fcf6b_62%)]"
    >
      <Cloud className="top-3 left-[18%] animate-[hr-float_3s_ease-in-out_infinite] motion-reduce:animate-none" />
      <Cloud className="top-6 left-[62%] scale-75 animate-[hr-float_4s_ease-in-out_infinite] motion-reduce:animate-none" />
      {/* 모래판과 눈금 */}
      <div className="absolute right-0 bottom-0 h-[38%] w-[72%] bg-[#f3d48b]" />
      {MARKS.map((mark, index) => (
        <span
          key={mark}
          className="absolute bottom-1 text-[10px] font-black text-(--hr-ink)"
          style={{ left: `${33 + index * 22}%` }}
        >
          {mark}
        </span>
      ))}
      <div className="absolute bottom-0 left-[26%] h-[38%] w-1 bg-white" />
      {/* 사람 */}
      <span
        key={`${attempt}-${isFlying}`}
        style={style}
        className={`absolute bottom-0 w-10 ${
          isFlying
            ? 'animate-[hr-jump_0.7s_ease-out_forwards] motion-reduce:animate-none'
            : 'left-[8%] animate-[hr-float_0.35s_ease-in-out_infinite] motion-reduce:animate-none'
        }`}
      >
        <Runner className="h-12 w-10" />
      </span>
      {isFlying && (
        <span
          className="absolute bottom-[38%] animate-[hr-pop_0.3s_ease-out_0.7s_both] text-2xl motion-reduce:animate-none"
          style={{ left: landingLeft(landed) }}
        >
          🚩
        </span>
      )}
    </div>
  )
}
