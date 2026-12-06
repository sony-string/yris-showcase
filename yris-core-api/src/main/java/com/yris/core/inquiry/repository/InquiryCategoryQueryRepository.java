package com.yris.core.inquiry.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 카테고리 목록 읽기 — 라벨·안내가 공통 번역 테이블에 있어 조인이 필요하다.
 *
 * <p>엔티티가 아니라 SQL 로 읽는 이유는 가이드 조회와 같다: 번역 포인터는 스칼라라 JPA 연관으로 따라갈 수 없고, 언어 선택은 {@code CASE WHEN} 한
 * 줄로 끝난다.
 *
 * <p>요청 언어 값이 비면 한국어로 대신한다 — 번역 테이블은 공백만 든 값을 제약으로 막으므로 NULL 이 곧 미저작이다. 안내는 원래 없을 수 있어 조인도 값 해소도
 * LEFT 다.
 */
@Repository
public class InquiryCategoryQueryRepository {

  private final NamedParameterJdbcTemplate jdbc;

  public InquiryCategoryQueryRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * 그 경로가 고를 수 있는 카테고리 — 정렬은 계약이다(표시 순서, 동률은 id).
   *
   * <p>회원 전용 창구는 비회원 목록에서 <b>빠진다</b>. 흐리게 그려 두고 누르면 막는 대신 아예 내리지 않는 것은, 비회원이 그런 창구의 존재를 알 이유가 없고
   * 화면에 영영 죽어 있는 분기를 만들지 않기 위해서다.
   *
   * <p>비회원 경로의 조건은 「회신 이메일 필수 여부가 정해져 있는가」다 — 값의 있음이 곧 개방이고, NULL 은 그 창구가 비회원의 물음 대상이 아니라는 뜻이다.
   */
  public List<CategoryRow> findVisible(String lang, boolean visitorPath) {
    return jdbc.query(
        """
        select c.slug as slug,
               coalesce(case when :lang = 'ko' then label.ko_text else label.en_text end,
                        label.ko_text) as label,
               coalesce(case when :lang = 'ko' then description.ko_text else description.en_text end,
                        description.ko_text) as description,
               c.display_order as display_order
          from inquiry_category c
          join translation label on label.id = c.label_translation_id
          left join translation description on description.id = c.description_translation_id
         where c.hidden = false
           and (:visitorPath = false or c.visitor_email_required is not null)
         order by c.display_order, c.id
        """,
        new MapSqlParameterSource().addValue("lang", lang).addValue("visitorPath", visitorPath),
        (rs, rowNum) ->
            new CategoryRow(
                rs.getString("slug"),
                rs.getString("label"),
                rs.getString("description"),
                rs.getInt("display_order")));
  }

  /**
   * 카테고리 라벨 한 건 — 알림 요약이 쓴다.
   *
   * <p>숨김 여부를 보지 않는다: 숨긴 카테고리의 기존 문의도 알림을 받을 수 있고, 그때 slug 대신 사람이 읽는 이름이 필요하다.
   */
  public Optional<String> findLabel(String slug, String lang) {
    List<String> found =
        jdbc.query(
            """
            select coalesce(case when :lang = 'ko' then label.ko_text else label.en_text end,
                            label.ko_text) as label
              from inquiry_category c
              join translation label on label.id = c.label_translation_id
             where c.slug = :slug
            """,
            new MapSqlParameterSource().addValue("slug", slug).addValue("lang", lang),
            (rs, rowNum) -> rs.getString("label"));
    return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
  }

  /** 목록 한 행 — 안내는 미저작이면 {@code null}이다. */
  public record CategoryRow(String slug, String label, String description, int displayOrder) {}
}
