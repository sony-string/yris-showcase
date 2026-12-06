import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { track } from '@/lib/analytics'
import { CharacterAvatar } from './CharacterAvatar'
import type { WatchType } from './watch-type-data'
import { EV_SECTION_TITLE, WATCH_TYPE_EVENT_ID } from './watch-type-layout'

interface WatchTypeCharacterProps {
  type: WatchType
}

/**
 * 「# 나와 닮은 애니 캐릭터」 — 1화에 나오는 인물 하나와 닮은 이유, 그 1화 가이드로 가는 테두리 버튼.
 *
 * 결과 머리가 아니라 따로 둔다 — 작품을 모르는 사람에게는 낯선 얼굴이라, 이유를 붙여 소개해야 읽힌다. 소개가
 * 궁금증을 만들면 그대로 1화 가이드로 이어진다. 닮은 이유는 1화에서 보이는 모습으로만 쓴다(스포일러 없음).
 */
export function WatchTypeCharacter({ type }: WatchTypeCharacterProps) {
  const { t } = useTranslation()
  const { character } = type
  const handleGuideClick = () =>
    track('event_rec_click', {
      event_id: WATCH_TYPE_EVENT_ID,
      result_type: type.slug,
      anime_id: character.animeId,
      click_from: 'character',
    })

  return (
    <section
      aria-labelledby="watch-type-character"
      className="flex flex-col gap-3"
    >
      <h2 id="watch-type-character" className={EV_SECTION_TITLE}>
        {t('event.watchType.character.title')}
      </h2>
      <div className="bg-ev-surface flex gap-4 rounded-2xl px-4 py-4">
        <CharacterAvatar character={character} size="md" />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <p className="text-base leading-tight font-black">{character.name}</p>
          <p className="text-ev-ink-soft text-xs font-bold">
            {character.animeTitle}
          </p>
          <p className="pt-1 text-sm leading-relaxed font-bold">
            {character.why}
          </p>
          <Link
            to={character.guidePath}
            onClick={handleGuideClick}
            className="border-ev-accent text-ev-accent bg-ev-bg hover:bg-ev-accent-soft focus-visible:outline-ev-accent mt-1.5 self-start rounded-full border-2 px-3.5 py-1.5 text-[13px] font-black transition-colors duration-(--duration-fast) focus-visible:outline-2 focus-visible:outline-offset-2 motion-reduce:transition-none"
          >
            {t('event.watchType.character.guide', {
              name: character.shortName,
            })}
          </Link>
        </div>
      </div>
    </section>
  )
}
