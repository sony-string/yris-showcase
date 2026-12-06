import { useTranslation } from 'react-i18next'
import { DISPLAY_FONT, HEROINE_FILL } from './sc-theme'
import { useImageFailure } from './use-image-failure'
import type { Heroine } from './quiz-data'

/**
 * 육각형 틀의 크기 — 시안 S 66×76(2위 히로인) · M 100×115(휴대폰 시작 판) · L 132×152(PC 시작 판).
 *
 * 폭만 정하고 높이는 비율로 따라오게 해, 좁은 화면에서 판의 칸이 줄면 틀도 함께 준다. 시작 판(`board`)은
 * 휴대폰 M, PC L이다. 친구의 결과(`friend`)는 글자 옆에 놓여 줄지 않는 84·100 폭이다. `width`·`height` 속성은
 * 그림이 오기 전에 자리를 잡는 비율이다.
 */
const SIZES = {
  s: { box: 'w-16.5 shrink-0', width: 57, height: 65 },
  friend: { box: 'w-21 shrink-0 lg:w-25', width: 73, height: 84 },
  board: { box: 'w-full max-w-25 lg:max-w-33', width: 86, height: 99 },
} as const

/**
 * 육각형은 Figma 다각형처럼 상자에 내접한다 — 꼭짓점이 위·아래 가운데와 높이 1/4·3/4 자리에 있고, 좌우 끝은
 * 상자 폭의 √3/2(약 86.6%)다. 그래서 상자보다 좌우가 조금 좁은 세로로 긴 육각형이 된다.
 *
 * 그림 자리 — 틀 상자 안쪽 9 · 10.5(L 기준)만큼 들어간 상자에 같은 식으로 내접한다. 위치·자르기 모두 상자
 * 비율이라 크기와 무관하다. 그림은 대체 요소라 좌우 위치만으로는 늘지 않아 폭·높이를 함께 준다.
 */
const HEX_SLOT =
  'absolute top-[6.9%] left-[6.8%] h-[86.2%] w-[86.4%] [clip-path:polygon(50%_0,93.3%_25%,93.3%_75%,50%_100%,6.7%_75%,6.7%_25%)]'

/**
 * 틀의 선 — L(132×152) 좌표로 그리고 크기에 맞게 늘린다. 선 두께는 늘이지 않는다(`non-scaling-stroke`).
 * 바깥 띠는 바깥 육각형에서 그림 자리를 뺀 고리(`evenodd`)이고, 바깥 먹선은 띠 안쪽으로 1.5만큼 들여 그린다.
 */
const RING =
  'M66 0L123.16 38V114L66 152L8.84 114V38Z M66 10.5L115.36 43.25V108.75L66 141.5L16.64 108.75V43.25Z'
const OUTER_LINE =
  '66,1.8 121.66,38.8 121.66,113.2 66,150.2 10.34,113.2 10.34,38.8'
const INNER_LINE =
  '66,10.5 115.36,43.25 115.36,108.75 66,141.5 16.64,108.75 16.64,43.25'

interface HexFrameProps {
  heroine: Heroine
  size: keyof typeof SIZES
  /** 처음 화면에 바로 보이는 그림이면 켠다 — 끄면 화면에 다가올 때 받는다. */
  isEager?: boolean
}

/**
 * 히로인 육각형 틀 — 바깥은 히로인 색 띠에 먹 테두리, 안쪽은 관계도 그림. 대체 텍스트는 히로인 이름이다.
 * 그림이 안 오면 안쪽을 흰 바탕 + 이름 첫 글자로 바꾸고 이름은 그대로 읽히게 한다.
 */
export function HexFrame({ heroine, size, isEager = false }: HexFrameProps) {
  const { t } = useTranslation()
  const { isFailed, handleImageError } = useImageFailure(heroine.imageUrl)
  const name = t(heroine.nameKey)
  const { box, width, height } = SIZES[size]

  return (
    <span className={`@container relative block aspect-[132/152] ${box}`}>
      {isFailed ? (
        <span
          role="img"
          aria-label={name}
          className={`grid place-items-center bg-(--sc-paper) text-[37cqw] leading-none text-(--sc-ink) ${HEX_SLOT} ${DISPLAY_FONT}`}
        >
          <span aria-hidden="true">{Array.from(name)[0]}</span>
        </span>
      ) : (
        <img
          src={heroine.imageUrl}
          alt={name}
          width={width}
          height={height}
          loading={isEager ? 'eager' : 'lazy'}
          decoding="async"
          draggable={false}
          onError={handleImageError}
          className={`bg-(--sc-paper) object-cover ${HEX_SLOT}`}
        />
      )}
      <svg
        aria-hidden="true"
        viewBox="0 0 132 152"
        className="pointer-events-none absolute inset-0 size-full overflow-visible"
      >
        <path
          d={RING}
          fillRule="evenodd"
          className={HEROINE_FILL[heroine.id]}
        />
        <polygon
          points={OUTER_LINE}
          fill="none"
          strokeWidth={3}
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
          className="stroke-(--sc-ink)"
        />
        <polygon
          points={INNER_LINE}
          fill="none"
          strokeWidth={2}
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
          className="stroke-(--sc-ink)"
        />
      </svg>
    </span>
  )
}
