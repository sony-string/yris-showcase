package com.yris.core.support;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 원문 HTTP 요청 줄을 소켓에 직접 쓰는 테스트 클라이언트 — 실제 포트로 띄운 서버에 보낸다.
 *
 * <p>HTTP 클라이언트는 경로를 정규화하거나({@code %69} 해석·점 조각 정리) {@code Host}를 스스로 채워, 막아야 할 변형이 서버에 닿기 전에 사라진다.
 * 그래서 요청 줄과 헤더를 글자 그대로 보낸다.
 */
public final class RawHttp {

  private RawHttp() {}

  /**
   * 원문 요청 줄을 그대로 보낸다. {@code Host}를 따로 주지 않으면 대상 포트로 채운다.
   *
   * @param requestLineWithoutVersion {@code "GET /path"} 꼴 — 프로토콜 버전은 붙여 준다
   * @param headers 추가 헤더 줄
   */
  public static RawResponse send(int port, String requestLineWithoutVersion, String... headers)
      throws IOException {
    StringBuilder request = new StringBuilder(requestLineWithoutVersion).append(" HTTP/1.1\r\n");
    boolean hostGiven =
        Arrays.stream(headers).anyMatch(h -> h.toLowerCase(Locale.ROOT).startsWith("host:"));
    if (!hostGiven) {
      request.append("Host: localhost:").append(port).append("\r\n");
    }
    for (String header : headers) {
      request.append(header).append("\r\n");
    }
    request.append("Connection: close\r\n\r\n");

    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      OutputStream out = socket.getOutputStream();
      out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
      out.flush();
      return RawResponse.parse(socket.getInputStream().readAllBytes());
    }
  }

  public record RawResponse(int status, Map<String, String> headers, byte[] body) {

    public String bodyText() {
      return new String(body, StandardCharsets.UTF_8);
    }

    static RawResponse parse(byte[] raw) throws IOException {
      int headerEnd = indexOf(raw, "\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
      List<String> lines =
          List.of(new String(raw, 0, headerEnd, StandardCharsets.ISO_8859_1).split("\r\n"));
      int status = Integer.parseInt(lines.getFirst().split(" ")[1]);
      Map<String, String> headers = new LinkedHashMap<>();
      for (String line : lines.subList(1, lines.size())) {
        int colon = line.indexOf(':');
        headers.put(
            line.substring(0, colon).strip().toLowerCase(Locale.ROOT),
            line.substring(colon + 1).strip());
      }
      byte[] body = Arrays.copyOfRange(raw, headerEnd + 4, raw.length);
      if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
        body = dechunk(body);
      }
      return new RawResponse(status, headers, body);
    }

    private static byte[] dechunk(byte[] chunked) throws IOException {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      InputStream in = new ByteArrayInputStream(chunked);
      while (true) {
        String sizeLine = readLine(in);
        int size = Integer.parseInt(sizeLine.split(";")[0].strip(), 16);
        if (size == 0) {
          return out.toByteArray();
        }
        out.write(in.readNBytes(size));
        readLine(in);
      }
    }

    private static String readLine(InputStream in) throws IOException {
      StringBuilder line = new StringBuilder();
      int b;
      while ((b = in.read()) != -1 && b != '\n') {
        if (b != '\r') {
          line.append((char) b);
        }
      }
      return line.toString();
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
      for (int i = 0; i <= haystack.length - needle.length; i++) {
        if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
          return i;
        }
      }
      throw new IllegalStateException("응답 머리의 끝을 찾지 못했다");
    }
  }
}
