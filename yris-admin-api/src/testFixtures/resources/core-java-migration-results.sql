-- core-api Java 마이그레이션 V19·V21의 스키마 결과 (SPEC-FDH-294-admin-be §6).
--
-- 테스트 적재는 core 원본 .sql 만 실행해 Java 마이그레이션이 빠진다. 그 둘이 남기는 스키마를
-- 여기서 운영과 같게 맞춘다 — TestcontainersConfiguration 이 21번 자리(V20 뒤·V22 앞)에서 실행한다.
--
-- 원본:
--   yris-core-api/src/main/java/db/migration/V19__nickname_not_null.java      (nickname·nickname_code NOT NULL)
--   yris-core-api/src/main/java/db/migration/V21__nickname_code_numeric.java  (nickname_code BIGINT)
-- 이 시점 표는 비어 있어 V19·V21의 값 채움·재발급은 옮기지 않는다. V19의 성별·국가 채움은 제약이 없어 옮길 것이 없다.
-- core 에 Java 마이그레이션이 늘면 CoreJavaMigrations 가 적재를 멈춘다 — 그 결과를 이 파일에 더한다.
ALTER TABLE user_profiles ALTER COLUMN nickname SET NOT NULL;
ALTER TABLE user_profiles
  ALTER COLUMN nickname_code TYPE BIGINT USING nickname_code::bigint;
ALTER TABLE user_profiles ALTER COLUMN nickname_code SET NOT NULL;
