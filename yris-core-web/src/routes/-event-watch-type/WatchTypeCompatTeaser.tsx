import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import type { WatchType } from './watch-type-data'
import {
  EV_BUTTON_PRIMARY,
  EV_CARD,
  EV_SECTION_TITLE,
  WATCH_TYPE_PATH,
} from './watch-type-layout'
import { TypeEmblem } from './TypeEmblem'

interface WatchTypeCompatTeaserProps {
  /** 공유한 친구의 유형(지금 보고 있는 결과). */
  friend: WatchType
}

/**
 * 궁합 가림 카드 — 친구가 공유한 결과로 들어왔는데 아직 테스트를 안 한 사람에게, 친구 그림 × 물음표와 「??%」를
 * 보여 주고 테스트로 잇는다.
 *
 * 링크를 누른 이유는 테스트가 아니라 친구에 대한 궁금증이다 — 친구 결과를 보고 나면 그 궁금증이 풀려 창을 닫기
 * 쉽다. 숫자 자리를 비워 「우리 궁합은 몇 %지?」라는 새 궁금증을 만든다. 지어낸 숫자를 흐리게 깔지 않고 「??」로
 * 둔다. 테스트를 마치면 결과 머리 아래에 실제 궁합 카드가 뜬다(`with`).
 */
export function WatchTypeCompatTeaser({ friend }: WatchTypeCompatTeaserProps) {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="watch-type-teaser"
      className={`${EV_CARD} flex flex-col items-center gap-4 text-center`}
    >
      <h2 id="watch-type-teaser" className={EV_SECTION_TITLE}>
        {t('event.watchType.teaser.title')}
      </h2>
      <div className="grid w-full grid-cols-[1fr_auto_1fr] items-center gap-2">
        <div className="flex min-w-0 flex-col items-center gap-1">
          <TypeEmblem type={friend} size="sm" />
          <span className="text-ev-ink-soft text-xs font-bold">
            {t('event.watchType.compat.friend')}
          </span>
          <span className="text-sm leading-tight font-black">
            {friend.name}
          </span>
        </div>
        <span
          aria-hidden="true"
          className="text-ev-ink-soft text-xl font-black"
        >
          ×
        </span>
        <div className="flex min-w-0 flex-col items-center gap-1">
          <span
            aria-hidden="true"
            className="border-ev-line text-ev-ink-soft flex size-20 items-center justify-center rounded-2xl border-2 border-dashed text-4xl font-black"
          >
            ?
          </span>
          <span className="text-ev-ink-soft text-xs font-bold">
            {t('event.watchType.compat.me')}
          </span>
          <span className="text-sm leading-tight font-black">
            {t('event.watchType.teaser.unknown')}
          </span>
        </div>
      </div>
      <p className="text-ev-accent text-5xl leading-none font-black tabular-nums">
        ??%
      </p>
      <p className="text-sm leading-relaxed font-bold">
        {t('event.watchType.teaser.lead')}
      </p>
      <Link
        to={WATCH_TYPE_PATH}
        search={{ with: friend.slug }}
        className={EV_BUTTON_PRIMARY}
      >
        {t('event.watchType.teaser.cta')}
      </Link>
    </section>
  )
}
