package com.yris.admin.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 계약 표면 이름은 <strong>두 자리 밖으로 나가지 않는다</strong>(ARCH §6 D-1 · {@code cross-database.md} §9).
 *
 * <p>ArchUnit이 아니라 소스 스캔인 이유: 계약 표면은 타입이 아니라 <strong>문자열</strong>이다. 함수 이름은 SQL 리터럴에, 뷰 이름은
 * {@code @Table}의 애노테이션 값에 산다 — 바이트코드 의존 그래프에는 잡히지 않는 형태라 «누가 그 이름을 쓰는가»를 보려면 원본을 읽는 수밖에 없다.
 *
 * <p><strong>왜 막나</strong>: 파이프라인이 계약을 개명하면 고칠 자리가 몇 곳인지가 이 규율로 정해진다. 이름이 service·controller로 새면 그
 * 교체가 «몇 파일인지 모르는 작업»이 되고, 놓친 한 곳은 런타임에야 드러난다.
 */
class ContractSurfaceNamingTest {

  private static final Path MAIN_SOURCES = Path.of("src", "main", "java");

  /** 이 슬라이스가 쓰는 계약 표면 전량. 슬라이스가 늘면 여기도 는다. */
  private static final List<String> CONTRACT_SURFACES =
      List.of(
          "register_onboarding_config",
          "withdraw_onboarding_config",
          "request_job_cancel",
          "cancel_review_command",
          "correct_anime_meta",
          "enqueue_review_command",
          "withdraw_glossary_entry",
          "register_manual_term",
          "withdraw_manual_term",
          "register_song",
          "record_song_link_verification",
          "map_subtitle_file",
          "promote_views",
          "confirm_quarantine_hold",
          "select_view_version",
          "v_onboarding_registration",
          "v_anime_season_axis",
          "v_anime_job_progress",
          "v_anime_meta",
          "v_review_queue",
          "v_job_status",
          "v_admin_activity",
          "v_enrichment_queue",
          "v_source_mapping",
          "v_subtitle_mapping",
          "v_subtitle_absence_queue",
          "v_glossary",
          "v_glossary_manual_term",
          "v_song_link",
          "v_song_review_queue",
          "v_promotion_queue",
          "v_view_versions",
          "v_review_card_target",
          "v_anime_season_axis",
          "v_delta_fact",
          "v_delta_fact_view_use",
          "v_delta_fact_evidence",
          "v_delta_field_rule",
          "v_view_rebuild_pending",
          "v_episode_plot_basis",
          "preview_name_reveal",
          "save_name_reveal",
          "revert_name_reveal",
          "v_name_reveal",
          "v_name_reveal_change",
          "v_name_reveal_hold",
          "v_character_identity",
          "v_character_cast");

  /**
   * 이름이 살아도 되는 자리.
   *
   * <p>둘인 것은 접근 수단이 둘로 갈리기 때문이다({@code cross-database.md} §5-2) — 함수는 게이트웨이의 SQL로, 뷰는 읽기 전용 엔티티의
   * {@code @Table}로 들어온다. 한 클래스로 모을 수 없어 «게이트웨이 하나»가 아니라 «이 둘»이 경계다.
   */
  private static final List<String> ALLOWED_LOCATIONS =
      List.of("anime/service/OnboardingContractGateway.java", "crossdb/guidegen/");

  @Test
  @DisplayName("계약 함수·뷰 이름은 게이트웨이와 crossdb/guidegen/ 밖에 없다")
  void contractSurfaceNamesStayInsideTheirBoundary() {
    Map<String, List<String>> leaks = leaksBySurface();

    assertThat(leaks)
        .as(
            """
            계약 표면 이름이 경계 밖에서 발견됐다. 그 이름을 아는 자리가 늘면 파이프라인이 계약을 \
            개명할 때 고쳐야 할 곳이 «몇 파일인지 모르는 작업»이 된다 — 게이트웨이를 거쳐 쓰라.\
            """)
        .isEmpty();
  }

  /**
   * 판정이 살아 있는지 스스로 확인한다.
   *
   * <p>위 테스트는 «0건이면 통과»라 스캔이 파일을 하나도 못 읽어도 초록이다. 그래서 허용된 자리에서는 <strong>실제로 발견되는지</strong>를 함께 본다 —
   * 계약 표면을 다루는 코드가 어딘가에는 있어야 한다.
   */
  @Test
  @DisplayName("스캔이 허용된 자리에서는 실제로 이름을 찾아낸다(자체 검증)")
  void scanActuallyFindsNamesWhereTheyBelong() {
    for (String surface : CONTRACT_SURFACES) {
      assertThat(sourceFiles().filter(path -> contains(path, surface)).toList())
          .as("%s 를 쓰는 파일이 하나도 없다 — 스캔이 원본을 못 읽고 있다".formatted(surface))
          .isNotEmpty();
    }
  }

  private static Map<String, List<String>> leaksBySurface() {
    return CONTRACT_SURFACES.stream()
        .collect(
            Collectors.toMap(
                surface -> surface,
                ContractSurfaceNamingTest::leakingPaths,
                (first, second) -> first))
        .entrySet()
        .stream()
        .filter(entry -> !entry.getValue().isEmpty())
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private static List<String> leakingPaths(String surface) {
    return sourceFiles()
        .filter(path -> contains(path, surface))
        .map(path -> path.toString().replace('\\', '/'))
        .filter(path -> ALLOWED_LOCATIONS.stream().noneMatch(path::contains))
        .toList();
  }

  private static Stream<Path> sourceFiles() {
    try (Stream<Path> paths = Files.walk(MAIN_SOURCES)) {
      return paths.filter(path -> path.toString().endsWith(".java")).toList().stream();
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(MAIN_SOURCES.toAbsolutePath()), e);
    }
  }

  private static boolean contains(Path path, String needle) {
    try {
      return Files.readString(path).contains(needle);
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(path), e);
    }
  }
}
