package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.anime.dto.interdomain.result.AnimeHeaderResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeHeaderService;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import jakarta.persistence.Column;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 헤더 조회를 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>이 슬라이스의 값은 전부 남의 논리 DB에 사는 뷰에서 나오고, 그 뷰는 두 raw 테이블의 합집합 위에 서 있다 — 목으로는 «행이 없다»와 «제목이 없다»가 갈리는
 * 지점 자체가 만들어지지 않는다. 픽스처를 raw 테이블에 직접 넣는 것은 운영에서 불가능한 경로다(작품 메타에는 대응하는 쓰기 계약이 없다).
 *
 * <p>픽스처 넷이 이 계약의 상태 공간 전부다: <strong>제목이 있는 작품</strong>(회차 행까지 딸린) · <strong>한국어만 없는 작품</strong> ·
 * <strong>회차만 수집된 작품</strong>(대표 행은 있고 제목이 하나도 없다) · <strong>아무 행도 없는 식별자</strong>.
 */
@PostgresSpringBootTest
class AnimeHeaderQueryIT {

  /** ⓐ 제목 4축을 갖췄고 회차 행도 쌓인 작품 — 대표 행 필터가 실효하는지 보는 자리다. */
  private static final long WITH_TITLES = 21L;

  /** ⓑ 한국어 제목만 없는 작품 — 폴백 금지가 지켜지는지 보는 자리다. */
  private static final long WITHOUT_KOREAN = 34L;

  /** ⓒ 회차만 수집돼 작품 축이 없는 작품 — 대표 행은 서 있고 제목만 전부 빈다. */
  private static final long EPISODES_ONLY = 35L;

  /** ⓓ 어느 축에도 행이 없는 식별자 — 등록만 되고 잡을 안 돌린 작품이 이 상태다. */
  private static final long ABSENT = 999L;

  /**
   * 뷰가 나르는 13컬럼 중 <strong>엔티티가 매핑하는 몫</strong>. 안 읽는 컬럼은 감지면 밖이다.
   *
   * <p>이 슬라이스가 쓰는 것은 그중 제목 4축과 행 종류 하나지만, 감지면은 엔티티 전체다 — 회차 메타 탭(FDH-181)이 한국어 유래·미확보 두 축과 회차 제목 네
   * 축을 같은 엔티티에 더했고, 그것들이 개명돼도 헤더 조회가 함께 깨진다(같은 매핑을 타기 때문이다).
   *
   * <p>회차 네 축은 헤더도 이 슬라이스도 <strong>읽지 않는다</strong> — 회차 행 조회를 네이티브 SQL이 아니라 JPQL 프로젝션으로 쓰려고 매핑만 해 둔
   * 것이다. 그래도 감지면에 드는 것이 맞다: 개명되면 그 조회가 실제로 깨진다.
   */
  private static final int MAPPED_COLUMN_COUNT = 12;

  @Autowired private AnimeHeaderService animeHeaderService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void insertFixtures() {
    GuideGenJobFixtures.clear(guideGen());
    GuideGenJobFixtures.insertAnimeMeta(
        guideGen(), WITH_TITLES, "원피스", "ONE PIECE", "One Piece", "ワンピース");
    for (int episodeOrdinal = 1; episodeOrdinal <= 3; episodeOrdinal++) {
      GuideGenJobFixtures.insertEpisodeMeta(guideGen(), WITH_TITLES, episodeOrdinal);
    }
    GuideGenJobFixtures.insertAnimeMeta(
        guideGen(), WITHOUT_KOREAN, null, "ONE PIECE", "One Piece", null);
    GuideGenJobFixtures.insertEpisodeMeta(guideGen(), EPISODES_ONLY, 1);
  }

  @AfterEach
  void clearFixtures() {
    GuideGenJobFixtures.clear(guideGen());
  }

  @Test
  @DisplayName("제목이 있는 작품은 한국어 제목이 실린다")
  void readsKoreanTitle() {
    assertThat(animeHeaderService.header(WITH_TITLES).titleKo()).isEqualTo("원피스");
  }

  @Test
  @DisplayName("제목 4축이 각자 필드로 그대로 실린다")
  void carriesEveryTitleAxis() {
    assertThat(animeHeaderService.header(WITH_TITLES))
        .isEqualTo(new AnimeHeaderResult(WITH_TITLES, "원피스", "ワンピース", "ONE PIECE", "One Piece"));
  }

  /**
   * 회차 행이 쌓여 있어도 대표 행 하나로 좁혀진다.
   *
   * <p>좁힘이 사라지면 이 조회는 같은 식별자에 세 행을 더 만나고, 1차 캐시가 그것들을 한 식별자 아래로 합쳐 제목 축이 회차 행 값으로 덮인다 — 예외 없이 결과만
   * 틀어지는 실패라 조회 결과로만 드러난다.
   */
  @Test
  @DisplayName("같은 작품에 회차 행이 쌓여도 대표 행 하나로 좁혀진다")
  void narrowsToTheRepresentativeRowAmongEpisodeRows() {
    assertThat(episodeRowCount(WITH_TITLES)).as("회차 행이 실제로 쌓여 있는가 — 아니면 이 단언이 공허하다").isEqualTo(3);

    assertThat(animeHeaderService.header(WITH_TITLES).titleKo()).isEqualTo("원피스");
  }

  @Test
  @DisplayName("한국어 제목이 없으면 null로 실린다")
  void readsNullKoreanTitle() {
    assertThat(animeHeaderService.header(WITHOUT_KOREAN).titleKo()).isNull();
  }

  /** 어드민 공용 표시명이라면 로마자로 접힐 자리다 — 헤더는 그 폴백을 쓰지 않는다. */
  @Test
  @DisplayName("로마자·영문이 있어도 한국어 제목 자리를 대체하지 않는다")
  void neverFallsBackIntoTheKoreanTitle() {
    AnimeHeaderResult header = animeHeaderService.header(WITHOUT_KOREAN);

    assertThat(header.titleKo()).isNull();
    assertThat(header.titleRomaji()).isEqualTo("ONE PIECE");
    assertThat(header.titleEnglish()).isEqualTo("One Piece");
  }

  /**
   * 회차만 수집된 작품은 <strong>대표 행이 있고 제목만 없다</strong>.
   *
   * <p>대표 행의 모수가 작품 축과 회차 축의 합집합이라 생기는 상태다. «행이 없다»(404)와 «제목이 없다»(200 + null)가 다른 상태인 근거가 이것이다.
   */
  @Test
  @DisplayName("회차만 수집된 작품은 200이고 제목 4축이 전부 null이다")
  void readsEpisodeOnlyAnimeWithoutAnyTitle() {
    assertThat(animeHeaderService.header(EPISODES_ONLY))
        .isEqualTo(new AnimeHeaderResult(EPISODES_ONLY, null, null, null, null));
  }

  /** 등록만 되고 잡을 안 돌린 작품도 이 경로를 탄다 — 정상 상태인데 헤더는 실패로 보이는 대가다. */
  @Test
  @DisplayName("대표 행이 없으면 anime-not-found")
  void reportsMissingRepresentativeRow() {
    assertThatThrownBy(() -> animeHeaderService.header(ABSENT))
        .isInstanceOf(AnimeException.class)
        .extracting(exception -> ((AnimeException) exception).getErrorCode())
        .isEqualTo(ErrorCode.ANIME_NOT_FOUND);
  }

  /**
   * 컬럼 드리프트가 <strong>조용히 통과하지 않는다</strong>.
   *
   * <p>{@code ddl-auto: none}이라 부팅 시점에 스키마 검증이 없다 — 매핑한 컬럼이 뷰에서 사라지거나 개명돼도 앱은 뜨고 첫 조회에서야 터진다. 그래서 이
   * 층을 조회로 만든다: 매핑이 아는 이름을 <strong>엔티티에서 그대로 읽어</strong> 뷰에 대조하고, 개명한 이름은 실제로 깨지는지까지 본다.
   *
   * <p>픽스처 DDL을 고쳐 부러뜨리지 않는 것은 그 원본이 파이프라인 레포 소유이기 때문이다 — 이 레포에서 변형하면 «사본을 두지 않는다»는 배선이 무너진다.
   */
  @Test
  @DisplayName("매핑 컬럼은 뷰에 실재하고, 개명한 이름은 조회가 깨진다")
  void detectsMappedColumnDrift() {
    List<String> mappedColumns = mappedColumns();

    assertThat(mappedColumns).as("매핑 컬럼을 못 읽었다면 아래 단언이 공허하다").hasSize(MAPPED_COLUMN_COUNT);

    for (String column : mappedColumns) {
      assertThatCode(() -> countOf(column)).as("매핑 컬럼 %s", column).doesNotThrowAnyException();
      assertThatThrownBy(() -> countOf(column + "_renamed"))
          .as("개명한 %s 는 조회가 깨져야 한다", column)
          .isInstanceOf(DataAccessException.class);
    }
  }

  /** 엔티티가 아는 컬럼 이름 — 목록을 여기 적으면 매핑과 갈릴 수 있어 애노테이션에서 그대로 읽는다. */
  private static List<String> mappedColumns() {
    return Arrays.stream(AnimeMetaView.class.getDeclaredFields())
        .map(field -> field.getAnnotation(Column.class))
        .filter(Objects::nonNull)
        .map(Column::name)
        .toList();
  }

  private int countOf(String column) {
    return guideGen()
        .sql("SELECT count(%s)::int FROM contract.v_anime_meta".formatted(column))
        .query(Integer.class)
        .single();
  }

  private int episodeRowCount(long animeId) {
    return guideGen()
        .sql(
            """
            SELECT count(*)::int FROM contract.v_anime_meta
             WHERE anime_id = :animeId AND episode_ordinal IS NOT NULL
            """)
        .param("animeId", animeId)
        .query(Integer.class)
        .single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
