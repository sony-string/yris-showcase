package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 검색 정규화 함수 {@code cowatch_search_norm}과 그 전제인 DB 환경. 표시 이름의 {@code #n}은 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다.
 *
 * <p>{@code lower()}와 POSIX 문자 클래스는 DB의 LC_CTYPE을 따른다. C 로케일이면 비ASCII 대소문자·구두점이 그대로 남아 정규화 표본이 거짓으로
 * 갈리므로, 환경 게이트를 표본과 같은 클래스에 둔다. 표본 기대값은 core {@code anime_search_norm}과 같은 값이다 — 두 함수는 본문이 같아야 하고,
 * 어드민이 두 DB의 이름을 이 함수로 비교한다.
 */
@PostgresDataJpaTest
class CowatchSearchNormTest {

  @Autowired private DataSource dataSource;

  private JdbcClient jdbc;

  @BeforeEach
  void setUp() {
    jdbc = JdbcClient.create(dataSource);
  }

  @Nested
  @DisplayName("환경 게이트")
  class EnvironmentGate {

    @Test
    @DisplayName("#18 — PostgreSQL 메이저가 13 이상이다 — normalize() 내장 최소 버전")
    void postgresIsAtLeast13() {
      int versionNum =
          Integer.parseInt(jdbc.sql("SHOW server_version_num").query(String.class).single());
      assertThat(versionNum).isGreaterThanOrEqualTo(130000);
    }

    @Test
    @DisplayName("#18 — 서버 인코딩이 UTF-8이다")
    void serverEncodingIsUtf8() {
      assertThat(jdbc.sql("SHOW server_encoding").query(String.class).single()).isEqualTo("UTF8");
    }

    @Test
    @DisplayName("#18 — LC_CTYPE이 C·POSIX가 아니다 — 비ASCII 케이스폴딩·구두점 분류의 전제")
    void lcCtypeIsNotC() {
      String ctype =
          jdbc.sql("SELECT datctype FROM pg_database WHERE datname = current_database()")
              .query(String.class)
              .single();
      assertThat(ctype).isNotIn("C", "POSIX");
    }
  }

  @Nested
  @DisplayName("정규화 표본")
  class Samples {

    @ParameterizedTest(name = "#19 \"{0}\" → \"{1}\"")
    @DisplayName("#19 — 표본이 core 함수와 같은 값으로 정규화된다")
    @MethodSource("com.yris.cowatch.catalog.CowatchSearchNormTest#samples")
    void normalizes(String input, String expected) {
      assertThat(norm(input)).isEqualTo(expected);
    }

    @Test
    @DisplayName("#19 — NULL은 NULL이다(STRICT)")
    void nullStaysNull() {
      assertThat(norm(null)).isNull();
    }
  }

  /**
   * 입력 → 기대값 표. core {@code AnimeApiIntegrationTest} #22~#30·#48~#50의 입력과 같이보기 작품명 셋, 구두점·공백뿐인
   * 입력이다.
   */
  static Stream<Arguments> samples() {
    return Stream.of(
        // core #22~#27 — 대소문자·NFKC 전각·공백·구두점
        Arguments.of("FULLMETAL", "fullmetal"),
        Arguments.of("Ｆｕｌｌｍｅｔａｌ", "fullmetal"),
        Arguments.of("  연금  ", "연금"),
        Arguments.of("강철 연금", "강철연금"),
        Arguments.of("fullmetal-alchemist", "fullmetalalchemist"),
        Arguments.of("강철의연금술사", "강철의연금술사"),
        // core #28·#29 — 빈 문자열·공백뿐
        Arguments.of("", ""),
        Arguments.of("   ", ""),
        // core #30 — 패턴 메타문자도 구두점이라 지워진다(매칭은 position()이라 와일드카드가 아니다)
        Arguments.of("100%", "100"),
        Arguments.of("a_b", "ab"),
        // core #48~#50 — 일본어 중점·괄호, 비ASCII 대문자
        Arguments.of("ドラゴンボールZ・改", "ドラゴンボールz改"),
        Arguments.of("「鋼」の錬金術師", "鋼の錬金術師"),
        Arguments.of("Pokémon", "pokémon"),
        Arguments.of("POKÉMON", "pokémon"),
        // 같이보기 작품명
        Arguments.of("【최애의 아이】", "최애의아이"),
        Arguments.of("SPY×FAMILY 스파이 패밀리", "spyfamily스파이패밀리"),
        Arguments.of("장송의 프리렌 ★", "장송의프리렌"),
        // 구두점뿐
        Arguments.of("!!!", ""));
  }

  private String norm(String input) {
    return jdbc.sql("SELECT cowatch_search_norm(?)")
        .param(input)
        .query(String.class)
        .list()
        .getFirst();
  }
}
