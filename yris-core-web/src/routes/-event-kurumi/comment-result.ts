import { useTranslation } from 'react-i18next'
import type { EventComment } from '@/schemas/event-kurumi'
import { QUIZ_CHARACTERS, type QuizCharacter } from './quiz'
import { useTradeFormat } from './trade/trade-format'
import {
  decodeRecord,
  resultKeyOf,
  type TradeRecord,
} from './trade/trade-result'
import { useTradeRecordText } from './trade/use-trade-record-text'

/** 결과 줄의 두 조각 — 어느 게임인지(꼬리표)와 그 게임의 결과. */
export interface CommentResultText {
  game: string
  detail: string
}

/**
 * 훈수에 남은 게임 결과를 문구로 — FX 게임은 「청산 · 3초 컷 전사 · 최고 412,000엔」(결과·칭호·최고 잔고), 성향
 * 테스트는 「모치코 닮음」. 무한 모드는 꼬리표에 그 사실이 붙고 개부자가 「은퇴」로 적힌다. 쿠루미 아닌 인물로 한
 * 판은 꼬리표에 인물 이름이 붙고(「청산이냐 개부자냐 · 메부키」) 칭호가 인물 덮어쓰기 문구다 — 쿠루미 판은 예전
 * 그대로다. 결과 코드는 공유 주소 값이라 공유 주소와 같은 판독(`decodeRecord`·인물 키)을 거친다.
 * 문구는 보는 사람의 언어로 그린다. 모르는 게임이거나 읽을 수 없는 코드면 null — 그 훈수는 결과 줄 없이 보인다.
 */
export function useCommentResultText(
  result: EventComment['result'],
): CommentResultText | null {
  const { t } = useTranslation()
  const format = useTradeFormat()
  const text = useTradeRecordText()

  /** FX 게임 꼬리표 — 쿠루미 판은 게임 이름(무한이면 「· 무한」), 다른 인물은 그 사이에 인물 이름. */
  function tradeGameOf(record: TradeRecord): string {
    const isEndless = record.mode === 'endless'
    if (record.character === 'kurumi') {
      return t(
        isEndless
          ? 'event.kurumi.comments.result.tradeEndless'
          : 'event.kurumi.comments.result.trade',
      )
    }
    return t(
      isEndless
        ? 'event.kurumi.comments.result.tradeCharacterEndless'
        : 'event.kurumi.comments.result.tradeCharacter',
      { character: text.character(record.character) },
    )
  }

  if (result === null) return null
  if (result.game === 'TRADE') {
    const record = decodeRecord(result.code)
    if (record === null) return null
    return {
      game: tradeGameOf(record),
      detail: t('event.kurumi.comments.result.tradeDetail', {
        outcome: t(
          `event.kurumi.comments.result.outcome.${resultKeyOf(record)}`,
        ),
        title: text.titleName(record),
        peak: format.yen(record.peak),
      }),
    }
  }
  if (result.game === 'QUIZ' && isQuizCharacter(result.code)) {
    return {
      game: t('event.kurumi.comments.result.quiz'),
      detail: t('event.kurumi.comments.result.quizDetail', {
        character: t(`event.kurumi.quiz.character.${result.code}.name`),
      }),
    }
  }
  return null
}

function isQuizCharacter(code: string): code is QuizCharacter {
  return (QUIZ_CHARACTERS as readonly string[]).includes(code)
}
