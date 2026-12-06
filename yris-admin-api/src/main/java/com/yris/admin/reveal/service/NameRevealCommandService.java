package com.yris.admin.reveal.service;

import com.yris.admin.reveal.dto.interdomain.command.PreviewNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.RevertNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.SaveNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealGroupResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult;
import com.yris.admin.reveal.exception.NameRevealException;
import com.yris.admin.reveal.service.NameRevealContractGateway.ConflictRejection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.ObjectMapper;

/**
 * 미리보기·저장·되돌리기 — 검사 → 계약 함수 한 번 → 충돌이면 지금 줄을 다시 읽어 싣는다.
 *
 * <p><strong>트랜잭션을 열지 않는다.</strong> 계약 호출은 게이트웨이의 트랜잭션 하나이고, 충돌의 다시 읽기는 그 트랜잭션이 되돌려진 뒤 별도 읽기 트랜잭션이다
 * — 이 클래스가 둘을 감싸면 다시 읽기가 중단된 트랜잭션 안에서 돈다.
 *
 * <p>「열 때 본 값」은 서버가 들고 있지 않다. 화면이 상세 응답의 공개 회차·근거를 되돌려 보내고, 계약이 지금 값과 비교한다.
 */
@Service
public class NameRevealCommandService {

  private final NameRevealContractGateway contractGateway;
  private final NameRevealReader nameRevealReader;
  private final NameRevealResultTranslator resultTranslator;
  private final ObjectMapper objectMapper;

  public NameRevealCommandService(
      NameRevealContractGateway contractGateway,
      NameRevealReader nameRevealReader,
      NameRevealResultTranslator resultTranslator,
      ObjectMapper objectMapper) {
    this.contractGateway = contractGateway;
    this.nameRevealReader = nameRevealReader;
    this.resultTranslator = resultTranslator;
    this.objectMapper = objectMapper;
  }

  /**
   * 미리보기 — 줄별 방향·구간과 다시 만들어질 뷰 수. 아무것도 쓰지 않지만 저장과 같은 검사라 충돌을 낼 수 있다.
   *
   * @throws NameRevealException 참조 400 · 본문 400 · 고칠 수 없는 이름 400 · 충돌 409(지금 줄 동봉) · 그사이 묶음 사라짐 404
   *     · 계약 장애 502
   */
  public NameRevealResult preview(PreviewNameRevealCommand command) {
    long animeId = NameRevealQueryParams.animeId(command.animeId());
    String groupKey = GroupRef.decode(command.groupRef());
    String rows = write(NameRevealRequestValidator.changeRows(command.rows()));
    return apply(animeId, groupKey, () -> contractGateway.preview(animeId, groupKey, rows));
  }

  /**
   * 저장 — 세션 행위자로 함수를 한 번 부른다. 전부 아니면 전무다.
   *
   * @throws NameRevealException 미리보기와 같다
   */
  public NameRevealResult save(SaveNameRevealCommand command) {
    long animeId = NameRevealQueryParams.animeId(command.animeId());
    String groupKey = GroupRef.decode(command.groupRef());
    String rows = write(NameRevealRequestValidator.changeRows(command.rows()));
    String reason = NameRevealRequestValidator.reason(command.reason());
    return apply(
        animeId,
        groupKey,
        () -> contractGateway.save(animeId, groupKey, rows, command.actorName(), reason));
  }

  /**
   * 자동값 되돌리기 — 고른 고정 줄의 근거만 비운다.
   *
   * @throws NameRevealException 참조 400 · 본문 400 · 고정 줄 아님 409 · 충돌 409(지금 줄 동봉) · 그사이 묶음 사라짐 404 ·
   *     계약 장애 502
   */
  public NameRevealResult revert(RevertNameRevealCommand command) {
    long animeId = NameRevealQueryParams.animeId(command.animeId());
    String groupKey = GroupRef.decode(command.groupRef());
    String rows = write(NameRevealRequestValidator.revertRows(command.rows()));
    String reason = NameRevealRequestValidator.reason(command.reason());
    return apply(
        animeId,
        groupKey,
        () -> contractGateway.revert(animeId, groupKey, rows, command.actorName(), reason));
  }

  /**
   * 계약 호출 → 결과 번역. 충돌이면 게이트웨이 트랜잭션이 되돌려진 뒤 지금 줄을 새로 읽는다 — 줄이 하나도 없으면 묶음이 사라진 것이다.
   *
   * <p>트랜잭션을 열거나 닫다가 난 실패(풀 고갈·DB 무응답)는 게이트웨이 본문에 닿기 전·후라 그쪽이 잡지 못한다 — 여기서 계약 장애로 접는다. 그대로 흘리면 전역
   * 어드바이스가 잡지 않아 500이 된다.
   */
  private NameRevealResult apply(long animeId, String groupKey, Supplier<String> contractCall) {
    String result;
    try {
      result = contractCall.get();
    } catch (TransactionException exception) {
      throw NameRevealException.contractUnavailable(rootMessage(exception));
    } catch (ConflictRejection rejection) {
      List<NameRevealGroupResult.Row> rows = nameRevealReader.rows(animeId, groupKey);
      if (rows.isEmpty()) {
        throw NameRevealException.notFound(
            "name reveal group %s of anime %d has no rows any more: %s"
                .formatted(groupKey, animeId, rejection.getMessage()));
      }
      throw NameRevealException.conflict(rejection.getMessage(), rows);
    }
    return resultTranslator.translate(result);
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /** 계약 인자 — 순서를 지키는 맵의 배열. {@code null} 값의 키를 지우지 않는다. */
  private String write(List<Map<String, Object>> elements) {
    return objectMapper.writeValueAsString(elements);
  }
}
