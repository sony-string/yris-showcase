import type { ReactNode } from 'react'

/**
 * 블록 본문 글 — 가이드 문장에 실려 오는 마크다운을 그린다.
 *
 * 받는 문법은 문단(빈 줄) · 줄바꿈 · 목록(`- ` · `1. `) · 제목 줄(`# `) · 굵게(`**`) · 기울임(`*`)이다.
 * **링크·취소선·HTML은 일부러 받지 않는다** — 스포일러 가림 표기가 `[???](으)로` · `~~의 거인`
 * 꼴로 본문에 그대로 실려 와서, 링크나 취소선으로 풀면 가림 문구가 깨진다. 태그를 만들지 않고
 * React 노드만 세우므로 본문에 섞인 HTML은 글자로 보인다.
 * ponytail: 부분 문법만 직접 푼다. 표·코드·중첩 목록이 본문에 실리기 시작하면 react-markdown에
 * 링크·취소선 구문을 끈 설정으로 바꾸는 것이 다음 단계다.
 */
export function Markdown({
  text,
  className,
}: {
  text: string
  className?: string
}) {
  const blocks = text
    .replace(/\r\n?/g, '\n')
    .split(/\n{2,}/)
    .map((block) => block.trim())
    .filter((block) => block !== '')

  return (
    <div className={`flex flex-col gap-[0.6em] ${className ?? ''}`}>
      {blocks.map((block, index) => renderBlock(block, index))}
    </div>
  )
}

const BULLET = /^\s*[-*•]\s+/
const NUMBERED = /^\s*\d+[.)]\s+/
const HEADING = /^#{1,6}\s+/

function renderBlock(block: string, key: number): ReactNode {
  const lines = block.split('\n')
  if (lines.every((line) => BULLET.test(line))) {
    return (
      <ul key={key} className="flex list-disc flex-col gap-1 pl-5">
        {lines.map((line, index) => (
          <li key={index}>{renderInline(line.replace(BULLET, ''))}</li>
        ))}
      </ul>
    )
  }
  if (lines.every((line) => NUMBERED.test(line))) {
    return (
      <ol key={key} className="flex list-decimal flex-col gap-1 pl-5">
        {lines.map((line, index) => (
          <li key={index}>{renderInline(line.replace(NUMBERED, ''))}</li>
        ))}
      </ol>
    )
  }
  return (
    <p key={key}>
      {lines.map((line, index) => (
        <span key={index}>
          {index > 0 ? <br /> : null}
          {/* 본문 안의 제목 줄은 카드의 제목 계층을 흩뜨리지 않게 굵은 줄로만 세운다. */}
          {HEADING.test(line) ? (
            <strong>{renderInline(line.replace(HEADING, ''))}</strong>
          ) : (
            renderInline(line)
          )}
        </span>
      ))}
    </p>
  )
}

/** 굵게(`**…**`)와 기울임(`*…*`) — 짝이 맞지 않는 별표는 글자 그대로 둔다. */
function renderInline(text: string): ReactNode[] {
  return text
    .split(/(\*\*[^*\n]+\*\*|\*[^*\s][^*\n]*\*)/)
    .map((part, index) => {
      if (/^\*\*[^*\n]+\*\*$/.test(part)) {
        return <strong key={index}>{part.slice(2, -2)}</strong>
      }
      if (/^\*[^*\s][^*\n]*\*$/.test(part)) {
        return <em key={index}>{part.slice(1, -1)}</em>
      }
      return part
    })
}
