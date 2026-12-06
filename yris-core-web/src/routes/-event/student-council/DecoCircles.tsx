import type { QuizState } from './quiz-state'

/**
 * 장식 원 — 흐린 색 원 몇 개를 화면 가장자리에 걸쳐 둔다(시안 자리 그대로, 휴대폰·PC 따로). 글자 뒤에 깔리고
 * 읽기·누르기를 막지 않는다. 화면 밖으로 나간 부분은 페이지가 자른다(가로 스크롤이 생기지 않게).
 */
const CIRCLES: Record<QuizState['screen'], readonly string[]> = {
  start: [
    'bg-(--sc-teal-mist) size-25 top-42.5 -left-12.5 lg:size-55 lg:top-40 lg:-left-23',
    'bg-(--sc-pink-mist) size-30 top-75 -right-15 lg:size-62.5 lg:top-17.5 lg:-right-24',
    'bg-(--sc-yellow-mist) size-25 top-175 -left-17.5 lg:size-45 lg:top-auto lg:bottom-0 lg:left-10',
    'bg-(--sc-purple-mist) size-27.5 -bottom-2.5 -right-9 lg:size-60 lg:top-160 lg:bottom-auto lg:-right-15',
  ],
  question: [
    'bg-(--sc-yellow-mist) size-27.5 top-30 -right-14 lg:size-50 lg:top-10 lg:-right-10',
    'bg-(--sc-teal-mist) size-25 top-141 -left-15 lg:size-55 lg:top-130 lg:-left-22.5',
    'bg-(--sc-purple-mist) size-25 bottom-9 -right-12.5 lg:size-37.5 lg:bottom-auto lg:top-175 lg:-right-4',
  ],
  result: [
    'bg-(--sc-yellow-mist) size-27.5 top-30 -right-14 lg:bg-(--sc-pink-mist) lg:size-60 lg:top-10 lg:-right-15',
    'bg-(--sc-teal-mist) size-27.5 top-131 -left-17.5 lg:size-50 lg:top-160 lg:-left-20',
    'bg-(--sc-purple-mist) size-22.5 top-250 -right-11 lg:hidden',
    'bg-(--sc-pink-mist) size-22.5 -bottom-11 -left-4 lg:bg-(--sc-yellow-mist) lg:size-40 lg:left-auto lg:-right-10 lg:-bottom-25',
  ],
}

interface DecoCirclesProps {
  screen: QuizState['screen']
}

export function DecoCircles({ screen }: DecoCirclesProps) {
  return (
    <div
      aria-hidden="true"
      className="pointer-events-none absolute inset-0 -z-10"
    >
      {CIRCLES[screen].map((circle) => (
        <span key={circle} className={`absolute rounded-full ${circle}`} />
      ))}
    </div>
  )
}
