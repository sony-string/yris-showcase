package db.migration;

import com.yris.core.common.Language;
import com.yris.core.users.nickname.NicknameCodes;
import com.yris.core.users.nickname.NicknameGenerator;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * 표시 이름과 식별 코드를 NOT NULL로 만든다 — 폭 확장, 빈 값 채움, 제약 부여 순.
 *
 * <p>SQL이 아니라 Java인 이유는 채우는 값이 낱말 풀 조합이기 때문이다. 이름 발급 규칙을 SQL로 한 벌 더 쓰면 앱과 마이그레이션이 서로 다른 이름을 만들고, 그
 * 차이는 배포 뒤 데이터로만 드러난다.
 *
 * <p>전체가 한 트랜잭션이다. 한 문장이라도 실패하면 폭·값·제약이 전부 이전 상태로 돌아간다 — 절반만 적용된 스키마는 구 코드도 새 코드도 못 쓴다.
 *
 * <p>되돌림은 {@code db/rollback/V19__rollback.sql}이다(Flyway가 읽지 않는 경로). 배포 실패 시 코드만 롤백되고 스키마는 남기 때문에
 * 손으로 돌릴 수단이 같은 변경 묶음에 있어야 한다.
 */
public class V19__nickname_not_null extends BaseJavaMigration {

  /** 발급 코드가 이미 쓰인 조합이면 다시 뽑는다 — 앱의 재시도 상한과 같은 값이다. */
  private static final int MAX_CODE_ATTEMPTS = 5;

  private static final String UNKNOWN_COUNTRY = "ZZ";

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    NicknameGenerator generator = new NicknameGenerator();

    widenCodeColumn(connection);
    fillMissingNicknames(connection, generator);
    fillMissingCodes(connection);
    fillMissingGenderAndCountry(connection);
    enforceNotNull(connection);
  }

  /** 난수가 4자리에서 6자리로 늘었다 — 폭을 먼저 넓히지 않으면 아래 채움이 길이 초과로 깨진다. */
  private void widenCodeColumn(Connection connection) throws Exception {
    execute(connection, "ALTER TABLE user_profiles ALTER COLUMN nickname_code TYPE VARCHAR(8)");
  }

  /**
   * 이름이 없는 행에 이름과 코드를 함께 발급한다.
   *
   * <p>발급 언어는 저장된 표시 언어를 따른다 — 그 칸이 비어 있으면 한국어다. 1차 사용자가 사실상 한국어권이고, 모르는 쪽을 영어로 떨어뜨리면 기존 회원 대부분의
   * 이름이 갑자기 영어가 된다.
   */
  private void fillMissingNicknames(Connection connection, NicknameGenerator generator)
      throws Exception {
    for (ProfileRow row : select(connection, "nickname IS NULL")) {
      String nickname = generator.issue(languageOf(row.language()));
      assign(connection, row.id(), nickname, issueCode(connection, nickname, row.countryCode()));
    }
  }

  /** 이름은 있는데 코드만 빈 행 — 이름을 그대로 두고 코드만 붙인다. */
  private void fillMissingCodes(Connection connection) throws Exception {
    for (ProfileRow row : select(connection, "nickname IS NOT NULL AND nickname_code IS NULL")) {
      assign(
          connection,
          row.id(),
          row.nickname(),
          issueCode(connection, row.nickname(), row.countryCode()));
    }
  }

  /**
   * 성별·국가의 빈 칸을 가입 경로와 같은 값으로 채운다.
   *
   * <p>제약을 걸지는 않는다 — 저장 계약이 두 항목을 비울 수 있게 두므로(삭제 권리) NOT NULL을 걸면 그 계약이 깨진다.
   */
  private void fillMissingGenderAndCountry(Connection connection) throws Exception {
    execute(connection, "UPDATE user_profiles SET gender = 'OTHER' WHERE gender IS NULL");
    execute(
        connection,
        "UPDATE user_profiles SET country_code = '%s' WHERE country_code IS NULL"
            .formatted(UNKNOWN_COUNTRY));
  }

  private void enforceNotNull(Connection connection) throws Exception {
    execute(connection, "ALTER TABLE user_profiles ALTER COLUMN nickname SET NOT NULL");
    execute(connection, "ALTER TABLE user_profiles ALTER COLUMN nickname_code SET NOT NULL");
  }

  /**
   * 이미 쓰인 {@code (nickname, nickname_code)} 조합을 피해 코드를 뽑는다.
   *
   * <p>상한을 넘기면 던진다 — 조용히 중복을 넣으면 뒤따르는 NOT NULL이 아니라 유니크 제약에서 깨져 원인이 흐려진다. 다시 돌리면 다른 난수를 뽑으므로 재실행이 곧
   * 복구다.
   */
  private String issueCode(Connection connection, String nickname, String countryCode)
      throws Exception {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      String code = prefixOf(countryCode) + NicknameCodes.format(NicknameCodes.issue());
      try (PreparedStatement statement =
          connection.prepareStatement(
              "SELECT 1 FROM user_profiles WHERE nickname = ? AND nickname_code = ?")) {
        statement.setString(1, nickname);
        statement.setString(2, code);
        try (ResultSet taken = statement.executeQuery()) {
          if (!taken.next()) {
            return code;
          }
        }
      }
    }
    throw new IllegalStateException(
        "닉네임 코드 발급에 %d회 실패했습니다: nickname=%s".formatted(MAX_CODE_ATTEMPTS, nickname));
  }

  private void assign(Connection connection, long id, String nickname, String code)
      throws Exception {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "UPDATE user_profiles SET nickname = ?, nickname_code = ? WHERE id = ?")) {
      statement.setString(1, nickname);
      statement.setString(2, code);
      statement.setLong(3, id);
      statement.executeUpdate();
    }
  }

  /** 채울 행을 미리 다 읽어 둔다 — 같은 테이블을 읽으며 쓰면 커서와 갱신이 서로를 본다. */
  private List<ProfileRow> select(Connection connection, String where) throws Exception {
    List<ProfileRow> rows = new ArrayList<>();
    String sql =
        "SELECT id, nickname, language, country_code FROM user_profiles WHERE %s ORDER BY id"
            .formatted(where);
    try (Statement statement = connection.createStatement();
        ResultSet resultSet = statement.executeQuery(sql)) {
      while (resultSet.next()) {
        rows.add(
            new ProfileRow(
                resultSet.getLong("id"),
                resultSet.getString("nickname"),
                resultSet.getString("language"),
                resultSet.getString("country_code")));
      }
    }
    return rows;
  }

  private void execute(Connection connection, String sql) throws Exception {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  /** 이 판의 코드 형식 = 국가 2자 + 난수 6자리. 접두는 뒤에 없어졌지만(V21) 이미 적용된 이 판은 그대로 둔다. */
  private static String prefixOf(String countryCode) {
    return countryCode == null || countryCode.isBlank()
        ? UNKNOWN_COUNTRY
        : countryCode.toUpperCase(Locale.ROOT);
  }

  private static Language languageOf(String stored) {
    return Language.EN.name().equals(stored) ? Language.EN : Language.KO;
  }

  /** 채움 대상 행. */
  private record ProfileRow(long id, String nickname, String language, String countryCode) {}
}
