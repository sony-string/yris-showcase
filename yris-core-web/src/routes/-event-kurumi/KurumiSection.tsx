import { useId, type ReactNode } from 'react'
import { BODY_FONT, DISPLAY_FONT } from './kurumi-theme'

interface KurumiSectionProps {
  title: string
  /** 한 줄 안내 — 결과처럼 세로 자리가 빠듯한 화면은 뺀다. */
  lead?: string
  /** 화면 바탕 — 민트 띠 또는 연분홍 바탕(성향 테스트·훈수). */
  tone: 'band' | 'bg'
  children: ReactNode
}

/**
 * 이벤트의 화면 하나(성향 테스트·훈수 등) — 칩 줄 아래 남은 높이를 바탕으로 채우고(`flex-1`)
 * 내용은 위에서부터 가운데 760 열(휴대폰은 좌우 16)에 둔다. 위 여백은 화면마다 같아 화면을 옮겨도 제목 자리가
 * 그대로이고, 휴대폰 한 화면(390×844)에 내용이 들어가도록 시안의 구역 여백보다 줄였다. 제목이 그 화면의 h1이자
 * 구역의 접근 가능 이름이고, 한 줄 안내가 뒤따른다.
 */
export function KurumiSection({
  title,
  lead,
  tone,
  children,
}: KurumiSectionProps) {
  const titleId = useId()

  return (
    <section
      aria-labelledby={titleId}
      className={`flex-1 ${tone === 'band' ? 'bg-(--ku-band)' : 'bg-(--ku-bg)'} px-4 pt-5 pb-6 md:pt-10 md:pb-14`}
    >
      <div className="mx-auto flex w-full max-w-190 flex-col gap-4 md:gap-5">
        <div className="flex flex-col gap-1.5">
          <h1
            id={titleId}
            className={`m-0 text-[28px] leading-[1.25] break-keep text-(--ku-ink) md:text-[32px] ${DISPLAY_FONT}`}
          >
            {title}
          </h1>
          {lead !== undefined && (
            <p
              className={`m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink) md:text-[15px] ${BODY_FONT}`}
            >
              {lead}
            </p>
          )}
        </div>
        {children}
      </div>
    </section>
  )
}
