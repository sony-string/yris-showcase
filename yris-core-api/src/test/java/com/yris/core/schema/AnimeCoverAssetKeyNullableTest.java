package com.yris.core.schema;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code anime.cover_asset_key}가 NULL을 받는지 카탈로그로 확인한다(V9).
 *
 * <p><strong>왜 이 한 컬럼에 테스트를 두나</strong>: 이 컬럼의 nullable 여부는 <em>다른 서비스</em>의 기능 하나를 통째로 좌우한다. 작품
 * 등록(FDH-135)은 어드민이 <strong>식별자만 든 최소 레코드</strong>를 먼저 만들고 커버를 나중에 올리는 두 단계 흐름이라, 제약이 돌아오는 순간 등록
 * INSERT가 통째로 실패한다. 그 실패는 이 레포의 테스트를 하나도 깨뜨리지 않고 어드민 런타임에서만 드러난다 — 조용히 통과하는 실패 경로라 가드를 둔다.
 *
 * <p>부재를 NULL로 표현하는 이유는 V9 주석에 있다: 빈 문자열을 쓰면 「커버 없음」과 「빈 키」가 같은 값이 되어 서빙이 base + '' 를 조립한다.
 */
@PostgresDataJpaTest
class AnimeCoverAssetKeyNullableTest {

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("anime.cover_asset_key는 NULL을 받는다 — 커버 없는 최소 레코드가 정상 상태다")
  void coverAssetKeyAcceptsNull() {
    Boolean nullable =
        jdbcTemplate.queryForObject(
            """
            SELECT NOT a.attnotnull
              FROM pg_attribute a
              JOIN pg_class c ON c.oid = a.attrelid
             WHERE c.relname = 'anime'
               AND a.attname = 'cover_asset_key'
            """,
            Boolean.class);

    assertThat(nullable).as("커버는 설정 편집에서 나중에 올라온다 — 등록 시점의 부재가 정상이다(FDH-135)").isTrue();
  }
}
