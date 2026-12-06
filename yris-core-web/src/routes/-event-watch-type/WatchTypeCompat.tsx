import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import {
  compatSummaryOf,
  compatibilityOf,
  sharedRecommendations,
  type WatchType,
} from './watch-type-data'
import {
  EV_BUTTON_PRIMARY,
  EV_CARD,
  EV_SECTION_TITLE,
} from './watch-type-layout'
import { TypeEmblem } from './TypeEmblem'
import { WatchTypeRecommendations } from './WatchTypeRecommendations'

interface WatchTypeCompatProps {
  mine: WatchType
  friend: WatchType
}

/**
 * 우리 애니 궁합 카드 — 친구의 공유 링크로 들어와 테스트를 마친 사람에게 두 유형의 궁합(%), 같은 점·다른 점,
 * 한 줄 조언, 같이 보면 좋은 작품을 보여 준다. 같이보기 로비로 이어지는 유일한 자리다.
 */
export function WatchTypeCompat({ mine, friend }: WatchTypeCompatProps) {
  const { t } = useTranslation()
  const percent = compatibilityOf(mine, friend)
  const summary = compatSummaryOf(mine, friend)
  const line =
    mine.code === friend.code ? t('event.watchType.compat.same') : summary.line

  return (
    <section
      aria-labelledby="watch-type-compat"
      className={`${EV_CARD} flex flex-col gap-5 text-center`}
    >
      <h2 id="watch-type-compat" className={EV_SECTION_TITLE}>
        {t('event.watchType.compat.title')}
      </h2>
      <div className="grid grid-cols-[1fr_auto_1fr] items-center gap-2">
        <TypeFace type={mine} label={t('event.watchType.compat.me')} />
        <span
          aria-hidden="true"
          className="text-ev-ink-soft text-xl font-black"
        >
          ×
        </span>
        <TypeFace type={friend} label={t('event.watchType.compat.friend')} />
      </div>
      <p>
        <span className="text-ev-accent text-5xl leading-none font-black tabular-nums">
          {percent}%
        </span>
      </p>
      <dl className="flex flex-col gap-1.5 text-left text-sm font-bold">
        {summary.alike.length > 0 && (
          <div className="flex gap-2">
            <dt className="text-ev-good shrink-0 font-black">
              {t('event.watchType.compat.alike')}
            </dt>
            <dd>{summary.alike.map((tag) => `#${tag}`).join(' ')}</dd>
          </div>
        )}
        {summary.differ.length > 0 && (
          <div className="flex gap-2">
            <dt className="text-ev-bad shrink-0 font-black">
              {t('event.watchType.compat.differ')}
            </dt>
            <dd>
              {summary.differ
                .map(([mineTag, friendTag]) => `#${mineTag} ↔ #${friendTag}`)
                .join(', ')}
            </dd>
          </div>
        )}
      </dl>
      <p className="text-sm leading-relaxed font-bold">{line}</p>
      <div className="text-left">
        <WatchTypeRecommendations
          type={mine}
          items={sharedRecommendations(mine, friend)}
          title={t('event.watchType.compat.recs')}
          clickFrom="compat"
        />
      </div>
      <Link to="/cowatch" className={EV_BUTTON_PRIMARY}>
        {t('event.watchType.compat.cowatch')}
      </Link>
    </section>
  )
}

interface TypeFaceProps {
  type: WatchType
  label: string
}

function TypeFace({ type, label }: TypeFaceProps) {
  return (
    <div className="flex min-w-0 flex-col items-center gap-1">
      <TypeEmblem type={type} size="sm" />
      <span className="text-ev-ink-soft text-xs font-bold">{label}</span>
      <span className="text-sm leading-tight font-black">{type.name}</span>
    </div>
  )
}
