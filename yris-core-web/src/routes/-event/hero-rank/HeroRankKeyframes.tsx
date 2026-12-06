/**
 * 이 이벤트만 쓰는 움직임 — 만화 연출(흔들림·튀어나옴·도장 찍기·펀치 미트 흔들림…). 사이트 스타일시트에 얹지 않고
 * 페이지 안 `<style>` 하나로 둔다 — 다른 화면에 새지 않고 이벤트를 내릴 때 같이 걷히게. 이름은 모두 `hr-`로 시작한다.
 *
 * 화면 쪽은 Tailwind 임의 값으로 부른다(`animate-[hr-pop_0.35s_ease-out]`). 움직임 줄이기 설정이면 화면 쪽이
 * `motion-reduce:animate-none`으로 끈다.
 */
const KEYFRAMES = `
@keyframes hr-pop { 0% { transform: scale(0.4); opacity: 0 } 60% { transform: scale(1.15); opacity: 1 } 100% { transform: scale(1) } }
@keyframes hr-bump { 0% { transform: scale(1) } 40% { transform: scale(1.25) } 100% { transform: scale(1) } }
@keyframes hr-shake { 0%, 100% { transform: translate(0, 0) } 20% { transform: translate(-6px, 3px) } 40% { transform: translate(5px, -4px) } 60% { transform: translate(-4px, -2px) } 80% { transform: translate(3px, 4px) } }
@keyframes hr-swing { 0% { transform: rotate(0deg) } 30% { transform: rotate(-22deg) } 65% { transform: rotate(8deg) } 100% { transform: rotate(0deg) } }
@keyframes hr-jab { 0% { transform: translateX(0) } 35% { transform: translateX(46px) } 100% { transform: translateX(0) } }
@keyframes hr-pow { 0% { transform: scale(0.3) rotate(-12deg); opacity: 0 } 25% { transform: scale(1.2) rotate(4deg); opacity: 1 } 100% { transform: scale(1.4) rotate(8deg); opacity: 0 } }
@keyframes hr-stamp { 0% { transform: scale(3) rotate(-25deg); opacity: 0 } 70% { transform: scale(0.92) rotate(-8deg); opacity: 1 } 100% { transform: scale(1) rotate(-8deg); opacity: 1 } }
@keyframes hr-float { 0%, 100% { transform: translateY(0) } 50% { transform: translateY(-8px) } }
@keyframes hr-flash { 0%, 100% { background-color: var(--hr-red) } 50% { background-color: #ff7b85 } }
@keyframes hr-spin { to { transform: rotate(360deg) } }
@keyframes hr-rise { 0% { transform: translateY(40%) scale(0.7); opacity: 0 } 70% { transform: translateY(-4%) scale(1.05); opacity: 1 } 100% { transform: translateY(0) scale(1) } }
@keyframes hr-jump { 0% { left: 8%; bottom: 0 } 50% { bottom: 64px } 100% { left: var(--hr-land); bottom: 0 } }
@keyframes hr-dust { 0% { transform: scale(0.4); opacity: 0.9 } 100% { transform: scale(1.6); opacity: 0 } }
@keyframes hr-fill { from { width: 0 } }
@keyframes hr-blink { 0%, 100% { opacity: 1 } 50% { opacity: 0.25 } }
@keyframes hr-alarm { 0%, 100% { opacity: 0.4 } 50% { opacity: 0.08 } }
@keyframes hr-stripes { to { background-position: 34px 0 } }
@keyframes hr-slam { 0% { transform: scale(1.6) rotate(-6deg) } 100% { transform: scale(1) rotate(-2deg) } }
@keyframes hr-shine { 0% { background-position: 160% 0 } 60%, 100% { background-position: -60% 0 } }
`

export function HeroRankKeyframes() {
  return <style>{KEYFRAMES}</style>
}
