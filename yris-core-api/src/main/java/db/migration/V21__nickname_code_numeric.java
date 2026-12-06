package db.migration;

import com.yris.core.users.nickname.NicknameCodes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * 식별 코드에서 국가 접두를 뺀다 — 전 행을 난수 6자리로 다시 발급한 뒤 컬럼을 {@code BIGINT}로 바꾼다.
 *
 * <p>일부만 다시 뽑지 않는 이유는 표시 때문이다. 접두만 떼면 {@code KR1233}은 네 자리, {@code KR184233}은 여섯 자리가 되어 자릿수가 섞인 채
 * 굳는다. 어차피 접두를 떼는 순간 같은 닉네임 안에서 코드가 겹칠 수 있어({@code KR184233}·{@code JP184233} → 둘 다 {@code 184233})
 * 충돌 행은 새로 뽑아야 한다.
 *
 * <p>SQL이 아니라 Java인 것은 행마다 난수를 뽑아야 하기 때문이다. 순서도 뒤집을 수 없다 — 값을 먼저 덮어야 옛 접두가 사라지고, 그래야 타입 변환이 통한다.
 *
 * <p>전체가 한 트랜잭션이다. 충돌 해소에 실패하면 값도 타입도 전부 이전 상태로 돌아간다 — 절반만 바뀐 컬럼은 구 코드도 새 코드도 못 쓴다.
 *
 * <p>되돌림은 {@code db/rollback/V21__rollback.sql}이다(Flyway가 읽지 않는 경로). 배포 실패 시 코드만 롤백되고 스키마는 남기 때문에
 * 손으로 돌릴 수단이 같은 변경 묶음에 있어야 한다. 옛 코드 자체는 덮였으므로 복원되지 않는다.
 */
public class V21__nickname_code_numeric extends BaseJavaMigration {

  /** 같은 닉네임 안에서 겹쳤을 때의 재시도 상한 — 앱의 발급 루프와 같은 값이다. */
  private static final int MAX_CODE_ATTEMPTS = 5;

  private final IntSupplier random;

  /** Flyway가 쓰는 생성자 — 실제 난수다. */
  public V21__nickname_code_numeric() {
    this(NicknameCodes::issue);
  }

  /**
   * 난수를 고정해 충돌을 일부러 만드는 자리 — 테스트 전용이다.
   *
   * <p>패키지를 좁히지 못한 이유: 이 클래스는 {@code db.migration}에 있어야 Flyway가 찾는데, 같은 패키지에 통합 테스트를 두면 Spring이 위로
   * 거슬러 올라가며 설정 클래스를 찾다가 실패한다.
   */
  public V21__nickname_code_numeric(IntSupplier random) {
    this.random = random;
  }

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();

    reissueEveryCode(connection);
    changeCodeTypeToNumeric(connection);
  }

  /**
   * 전 행에 새 코드를 넣는다. 이 시점 컬럼은 아직 {@code VARCHAR(8)}이라 0을 채운 문자열로 쓴다.
   *
   * <p>겹침은 <b>같은 닉네임 안에서만</b> 난다({@code UNIQUE (nickname, nickname_code)}). 아직 손대지 않은 행의 옛 코드에는 국가
   * 접두가 붙어 있어 새 값과 겹칠 수 없으므로, 이미 이 루프가 채택한 값만 기억하면 된다 — DB를 매번 되묻지 않는다.
   */
  private void reissueEveryCode(Connection connection) throws Exception {
    Map<String, Set<Integer>> adopted = new HashMap<>();
    for (ProfileRow row : select(connection)) {
      Set<Integer> taken = adopted.computeIfAbsent(row.nickname(), nickname -> new HashSet<>());
      assign(connection, row.id(), issueCode(taken, row.nickname()));
    }
  }

  /** 유니크 인덱스는 PostgreSQL이 타입 변환과 함께 다시 만든다. */
  private void changeCodeTypeToNumeric(Connection connection) throws Exception {
    execute(
        connection,
        "ALTER TABLE user_profiles "
            + "ALTER COLUMN nickname_code TYPE BIGINT USING nickname_code::bigint");
  }

  /**
   * 상한을 넘기면 던진다 — 조용히 중복을 넣으면 유니크 제약이 뒤에서 깨져 어느 행이 원인인지 흐려진다.
   *
   * <p>다시 돌리면 다른 난수를 뽑으므로 재실행이 곧 복구다. 그 전에 로그의 닉네임을 확인한다 — 한 이름에 상한을 넘길 만큼 사람이 몰렸다면 난수 공간이 아니라 그
   * 이름이 문제다.
   */
  private int issueCode(Set<Integer> taken, String nickname) {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      int code = random.getAsInt();
      if (taken.add(code)) {
        return code;
      }
    }
    throw new IllegalStateException(
        "닉네임 코드 재발급에 %d회 실패했습니다: nickname=%s".formatted(MAX_CODE_ATTEMPTS, nickname));
  }

  private void assign(Connection connection, long id, int code) throws Exception {
    try (PreparedStatement statement =
        connection.prepareStatement("UPDATE user_profiles SET nickname_code = ? WHERE id = ?")) {
      statement.setString(1, NicknameCodes.format(code));
      statement.setLong(2, id);
      statement.executeUpdate();
    }
  }

  /** 대상 행을 미리 다 읽어 둔다 — 같은 테이블을 읽으며 쓰면 커서와 갱신이 서로를 본다. */
  private List<ProfileRow> select(Connection connection) throws Exception {
    List<ProfileRow> rows = new ArrayList<>();
    try (Statement statement = connection.createStatement();
        ResultSet resultSet =
            statement.executeQuery("SELECT id, nickname FROM user_profiles ORDER BY id")) {
      while (resultSet.next()) {
        rows.add(new ProfileRow(resultSet.getLong("id"), resultSet.getString("nickname")));
      }
    }
    return rows;
  }

  private void execute(Connection connection, String sql) throws Exception {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  /** 재발급 대상 행. */
  private record ProfileRow(long id, String nickname) {}
}
