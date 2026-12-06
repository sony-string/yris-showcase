import { Link } from '@tanstack/react-router'
import type { LinkProps } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'

/**
 * YRIS 워드마크 — 로고 + 로고타입(+ 태그라인). Figma `Wordmark`(node `40:29`) 정합.
 *
 * 시안의 두 변형을 CSS 하나로 잇는다 — `lg` 미만은 Compact(로고 36 + 로고타입),
 * `lg` 이상은 Full(로고 54 + 태그라인 + 로고타입). 서비스명은 항상 **YRIS**다
 * (시안 구버전 워드마크 `SomaWatch`는 무시 — SPEC §2 FR-10 · 전역 D-24).
 *
 * 링크의 접근 가능 이름을 `aria-label`로 못박는다 — 태그라인이 링크 안에 있어서
 * 그대로 두면 이름이 'YRIS'가 아니라 태그라인까지 이어붙은 문장이 된다.
 *
 * 누르면 가는 곳은 자리마다 다르다 — 헤더는 랜딩(`/landing`, 랜딩을 한 번 본 브라우저면 메인), 푸터는 메인(`/`)이다.
 */

interface WordmarkProps {
  /** 푸터처럼 태그라인 없이 항상 Compact로 둘 자리. */
  isCompact?: boolean
  /** 눌렀을 때 갈 곳. 기본은 메인(`/`)이다. */
  to?: LinkProps['to']
}

export function Wordmark({ isCompact = false, to = '/' }: WordmarkProps) {
  const { t } = useTranslation()

  return (
    <Link
      to={to}
      aria-label="YRIS"
      className="flex shrink-0 items-center gap-2 lg:gap-3"
    >
      <img
        src="/images/yris-logo.png"
        alt=""
        className={`size-9 shrink-0 object-contain ${isCompact ? '' : 'lg:size-13.5'}`}
      />
      <span className="flex flex-col items-start gap-0.5">
        {/* 태그라인은 **항상 한 줄**이다(`whitespace-nowrap`) — 폭은 문구가 정하고, 옆의 네비는 그만큼
            오른쪽으로 밀린다. 접어서 2줄로 세우지 않는다. `leading-4`(16px)로 줄높이를 명시해 한 줄
            높이가 폰트 기본값에 좌우되지 않게 한다 — 줄 수가 언어와 무관하게 1이라 아래의 서비스명
            위치도 흔들리지 않는다.

            폭을 문구에 맡긴 대가는 노출 경계가 언어를 따라 갈린다는 것이다(실측 2026-10-13 ·
            계정 슬롯 최대 폭 160px 기준 — ko 252px · en 371px).
            - 기본(`xl` 1280~): ko는 1280에서도 네비와 오른쪽 그룹 사이가 111px 남는다.
            - en(`min-[90rem]` 1440~): 1280에서 네비가 오른쪽 그룹을 108px 침범하고 1400에서야
              겨우 선다(여유 12px). 헤더 폭이 상한(`max-w-360`)에 닿는 1440부터 보인다(여유 52px).
              `:lang(en)`은 `<html lang>`을 따른다(lib/i18n.ts가 표시 언어에 맞춘다).
            더 긴 문구의 언어가 생기면 같은 식으로 경계를 하나 더 둔다.

            `xl` 미만에서 숨는 이유는 그대로다: 1024~1279는 워드마크·네비·검색이 한 줄에 다 서야
            하는 가장 빠듯한 구간이라 태그라인이 들어갈 자리가 없다. 시안의 Full 워드마크는 원래
            넓은 화면 변형이다. */}
        {!isCompact && (
          <span className="text-secondary hidden text-sm leading-4 whitespace-nowrap xl:block xl:[&:lang(en)]:hidden min-[90rem]:[&:lang(en)]:block">
            {t('brand.tagline')}
          </span>
        )}
        <span
          className={`font-heading text-primary leading-none font-medium ${isCompact ? 'text-xl' : 'text-xl lg:text-3xl'}`}
        >
          YRIS
        </span>
      </span>
    </Link>
  )
}
