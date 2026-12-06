package com.yris.cowatch.presence.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;

/**
 * 지금 방장과 어긋나 지워진 방장 유예들 — 그 유예의 위임이 반영됐지만 위임 처리(기록·방장 변경 사건)가 끝나지 못했을 수 있다. 한 방에 쌓인 복구 표시를 스윕이 한 번에
 * 넘긴다.
 *
 * @param roomId 방
 * @param currentHostId 지금 방장. 방 상태에 없으면 null
 * @param currentHostVersion 지금 방장 버전
 * @param marks 지워진 유예 — 유예 버전 오름차순
 */
public record StaleGrace(
    String roomId, UUID currentHostId, long currentHostVersion, List<Mark> marks) {

  public StaleGrace {
    marks = List.copyOf(marks);
  }

  /**
   * 지워진 유예 하나.
   *
   * @param graceHostVersion 유예를 건 때의 방장 버전
   * @param absentHostId 유예를 건 부재 방장
   * @param successorHostId 유예 버전 바로 다음 버전의 방장 — 알 수 없으면 null
   */
  public record Mark(long graceHostVersion, UUID absentHostId, UUID successorHostId) {}

  /**
   * @return 다음 방장을 알 수 없는 유예의 버전
   */
  Set<Long> unresolved() {
    Set<Long> versions = new HashSet<>();
    for (Mark mark : marks) {
      if (mark.successorHostId() == null) {
        versions.add(mark.graceHostVersion());
      }
    }
    return versions;
  }

  /**
   * 복구 표시에서 유예마다 바로 다음 버전의 방장을 찾는다. 유예는 그 버전의 방장을 부재 방장으로 적으므로, 다음 버전의 방장은 한 칸 위 표시의 부재 방장이거나 지금
   * 버전이 한 칸 위면 지금 방장이다. 둘 다 아니면 사이에 모르는 교체가 있어 비워 둔다.
   *
   * @param marks 유예 버전 → 부재 방장
   */
  static StaleGrace resolve(
      String roomId, UUID currentHostId, long currentHostVersion, SortedMap<Long, UUID> marks) {
    List<Mark> resolved = new ArrayList<>(marks.size());
    marks.forEach(
        (version, absent) -> {
          UUID successor = marks.get(version + 1);
          if (successor == null && currentHostVersion == version + 1) {
            successor = currentHostId;
          }
          resolved.add(new Mark(version, absent, successor));
        });
    return new StaleGrace(roomId, currentHostId, currentHostVersion, resolved);
  }
}
