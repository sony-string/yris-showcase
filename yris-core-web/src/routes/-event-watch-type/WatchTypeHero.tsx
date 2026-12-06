import { useTranslation } from 'react-i18next'
import { tagsOf, type WatchType } from './watch-type-data'
import { TypeEmblem } from './TypeEmblem'

interface WatchTypeHeroProps {
  type: WatchType
  /** 남의 결과(공유로 들어옴)면 「나의」 대신 「친구의」. */
  isMine: boolean
}

/**
 * 결과 머리 — 「나의 애니 시청 유형은」, 호칭, 유형 그림, 한 줄 소개, 성향 태그 넷.
 *
 * 머리는 유형만으로 선다 — 호칭이 시청 행동 자체라 작품을 몰라도 바로 읽힌다. 유형 코드(`BATO`)는 내지
 * 않는다 — 처음 보는 네 글자는 읽는 사람에게 암호다. 축은 태그와 아래 성향 막대가 보여 준다.
 */
export function WatchTypeHero({ type, isMine }: WatchTypeHeroProps) {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="watch-type-name"
      className="flex flex-col items-center gap-5 text-center"
    >
      <div className="flex flex-col items-center gap-1">
        <p className="text-ev-accent text-base font-black">
          {isMine
            ? t('event.watchType.result.youAre')
            : t('event.watchType.result.friendIs')}
        </p>
        <h1
          id="watch-type-name"
          className="text-[32px] leading-tight font-black text-balance"
        >
          {type.name}
        </h1>
      </div>
      <TypeEmblem type={type} size="lg" isEager />
      <p className="text-[17px] leading-snug font-black text-balance">
        {type.tagline}
      </p>
      <ul
        aria-label={t('event.watchType.result.tagsLabel')}
        className="flex flex-wrap justify-center gap-1.5"
      >
        {tagsOf(type).map((tag) => (
          <li
            key={tag}
            className="bg-ev-surface text-ev-ink-soft rounded-full px-3 py-1 text-xs font-black"
          >
            #{tag}
          </li>
        ))}
      </ul>
    </section>
  )
}
