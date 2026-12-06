/**
 * 쿠루미 이벤트 글꼴 — Bagel Fat One(큰 제목·연출 도장)과 Gothic A1 500·700·800·900(그 밖의 글). 둘 다 Google Fonts의
 * OFL 글꼴을 같은 한글 분할(unicode-range)로 묶어 배포하는 Fontsource 사본이라, 바깥 글꼴 서버에 요청하지 않고
 * 화면에 실제로 쓰인 글자의 조각 파일만 받는다.
 *
 * 사이트 글꼴(`styles.css`)에 두지 않고 이 이벤트 화면의 부품만 이 파일을 읽는다 — 라우터가 화면 코드를 따로
 * 떼어 내므로(autoCodeSplitting) 아래 CSS도 이 경로의 조각에만 실린다. 받는 동안은 시스템 글꼴로 먼저 그린다
 * (`font-display: swap`).
 */
import '@fontsource/bagel-fat-one/400.css'
import '@fontsource/gothic-a1/500.css'
import '@fontsource/gothic-a1/700.css'
import '@fontsource/gothic-a1/800.css'
import '@fontsource/gothic-a1/900.css'
