-- 0165 · process 소유 · name_exposure_policy.readings (0013·0028 확장)
-- 원어 병기 원본(가나·한자 포함) 컬럼 — **마스킹 표면이 아니라 증거 연결·결정적 스캔 축**이다.
-- 자막 derive의 이름 스캔 우주(NameSurfacePort)가 이 값을 읽어, 로스터가 선언한 원어 표기가
-- 자막에서 처음 불린 회차를 결정적 사실로 남긴다(이름 노출 근거의 비LLM 축 확장). 정책 산출은
-- 같은 표기 대조(`name_policy._subtitle_reveal_for`)로 그 행의 reveal_start를 내린다.
--
-- surfaces(0028 — 누출 검사·마스킹 다표면)와 축이 다르다: 가나·한자 병기를 surfaces에 실으면
-- 프로즈 부분문자열 치환이 본문을 갉으므로(0028 도입 근거) 마스킹 축에는 올리지 않고, 스캔·대조
-- 전용 컬럼으로 분리해 영속한다. 빈 배열이 정상값이다(원어 병기가 없는 이름 — CHECK 불요).

ALTER TABLE name_exposure_policy
    ADD COLUMN IF NOT EXISTS readings TEXT[] NOT NULL DEFAULT '{}';
