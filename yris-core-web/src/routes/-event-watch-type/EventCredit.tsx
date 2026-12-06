import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { WATCH_TYPE_EVENT_ID } from './watch-type-layout'

const SITE_HREF =
  '/?utm_source=event&utm_medium=credit&utm_campaign=event_watch_type'

const FEATURE_KEYS = [
  'event.watchType.frame.featureGuide',
  'event.watchType.frame.featureChart',
  'event.watchType.frame.featureCowatch',
] as const

/**
 * 이벤트 화면 바닥줄의 내용 — 이 테스트를 만든 서비스(Yris)로 가는 유일한 길이다.
 *
 * 사이트 바닥줄처럼 읽히게 한다: 로고·YRIS·「스포일러 없는 애니 가이드」, 「스포 없이 애니 보러 가기」 버튼, 아래 작은
 * 두 줄에 서비스가 하는 일 세 가지와 「이 테스트는 Yris가 만들었어요」. 버튼은 테스트의 주요 버튼과 같은 채운 모양에
 * 눌렀을 때 얻는 것을 적는다 — Yris를 모르는 사람에게 「둘러보기」는 누를 이유가 되지 못한다. 휴대폰은 로고 줄 아래
 * 전체 폭, PC는 오른쪽이다. 본문 아래 따로 떠 있는 카드로 세우지 않는다 —
 * 콘텐츠 사이에 끼운 광고처럼 보인다.
 *
 * 사이트로 넘어가면 앱을 새로 띄운다(`<a href>`) — 이벤트의 셸 없는 화면에서 사이트 셸로 깨끗이 바뀐다.
 */
export function EventCredit() {
  const { t } = useTranslation()
  const handleSiteClick = () =>
    track('event_site_click', {
      event_id: WATCH_TYPE_EVENT_ID,
      click_from: 'credit',
    })

  return (
    <div className="flex flex-col gap-4 lg:gap-3">
      <div className="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
        <div className="flex min-w-0 items-center gap-2.5">
          <img
            src="/images/yris-logo.png"
            alt=""
            width={40}
            height={40}
            className="size-10 shrink-0 object-contain"
          />
          <div className="flex min-w-0 flex-col gap-0.5">
            <p className="text-lg leading-none font-black tracking-wide">
              YRIS
            </p>
            <p className="text-ev-ink-soft text-xs font-bold">
              {t('event.watchType.frame.credit')}
            </p>
          </div>
        </div>
        <a
          href={SITE_HREF}
          onClick={handleSiteClick}
          className="border-ev-ink shadow-ev-button bg-ev-accent text-ev-on-accent focus-visible:outline-ev-accent active:shadow-ev-button-pressed inline-flex h-12 w-full shrink-0 items-center justify-center gap-1.5 rounded-full border-2 px-6 text-[15px] font-black transition-[transform,box-shadow] duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-4 active:translate-y-1 motion-reduce:transition-none lg:w-auto"
        >
          {t('event.watchType.frame.visit')}
          <span aria-hidden="true">→</span>
        </a>
      </div>
      <div className="text-ev-ink-soft flex flex-col gap-0.5 text-xs leading-relaxed">
        <p>
          {FEATURE_KEYS.map((key, index) => (
            // 하는 일 하나가 두 줄로 갈리지 않게 「· 이름」을 한 덩이로 묶는다.
            <span key={key} className="whitespace-nowrap">
              {index > 0 && <span aria-hidden="true"> · </span>}
              {t(key)}
            </span>
          ))}
        </p>
        <p>{t('event.watchType.frame.madeBy')}</p>
      </div>
    </div>
  )
}
