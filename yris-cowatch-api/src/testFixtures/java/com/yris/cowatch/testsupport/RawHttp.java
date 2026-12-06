package com.yris.cowatch.testsupport;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 요청 줄을 글자 그대로 보내는 HTTP 클라이언트 — 실제 서버 포트에 소켓으로 붙는다.
 *
 * <p>깨진 퍼센트 인코딩({@code %zz}) 같은 요청은 보통의 클라이언트로는 보낼 수 없다. {@code URI}가 만들 때 거부하고, MockMvc는 서블릿 컨테이너를
 * 거치지 않아 컨테이너의 파라미터 해석을 타지 않는다. 그런 요청이 서버에서 어떻게 끝나는지 보려면 요청 줄을 직접 써야 한다.
 *
 * <p>HTTP/1.0으로 보낸다 — 서버가 본문을 청크로 나누지 않고 연결을 닫아 끝을 알리므로 응답을 끝까지 읽기만 하면 된다.
 */
public final class RawHttp {

  /**
   * 응답 하나.
   *
   * @param status 상태 코드
   * @param headers 헤더 — 이름은 소문자
   * @param body 본문
   */
  public record Response(int status, Map<String, String> headers, String body) {}

  private RawHttp() {}

  /**
   * GET 한 번.
   *
   * @param port 서버 포트
   * @param requestTarget 요청 줄에 그대로 실을 경로와 쿼리(예: {@code /v1/rooms?x=%zz})
   * @param headerLines 더 실을 헤더 줄(예: {@code Authorization: Bearer …})
   */
  public static Response get(int port, String requestTarget, String... headerLines) {
    return send(port, "GET", requestTarget, null, headerLines);
  }

  /**
   * 요청 한 번 — 메서드와 본문을 글자 그대로 보낸다.
   *
   * @param port 서버 포트
   * @param method 요청 메서드
   * @param requestTarget 요청 줄에 그대로 실을 경로와 쿼리
   * @param body 본문 — 없으면 null. {@code Content-Length}는 여기서 붙인다
   * @param headerLines 더 실을 헤더 줄(예: {@code Content-Type: application/x-www-form-urlencoded})
   */
  public static Response send(
      int port, String method, String requestTarget, String body, String... headerLines) {
    byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
    StringBuilder request = new StringBuilder();
    request.append(method).append(' ').append(requestTarget).append(" HTTP/1.0\r\n");
    request.append("Host: localhost:").append(port).append("\r\n");
    for (String line : headerLines) {
      request.append(line).append("\r\n");
    }
    if (body != null) {
      request.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
    }
    request.append("\r\n");
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(10_000);
      OutputStream out = socket.getOutputStream();
      out.write(request.toString().getBytes(StandardCharsets.UTF_8));
      out.write(bodyBytes);
      out.flush();
      return parse(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Response parse(String raw) {
    int headEnd = raw.indexOf("\r\n\r\n");
    String head = headEnd < 0 ? raw : raw.substring(0, headEnd);
    String body = headEnd < 0 ? "" : raw.substring(headEnd + 4);
    String[] lines = head.split("\r\n");
    int status = Integer.parseInt(lines[0].split(" ")[1]);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0) {
        headers.put(
            lines[i].substring(0, colon).toLowerCase(Locale.ROOT),
            lines[i].substring(colon + 1).trim());
      }
    }
    return new Response(status, headers, body);
  }
}
