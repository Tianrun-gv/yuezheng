package com.yuezheng.service;

import com.yuezheng.common.ApiException;
import com.yuezheng.common.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** 和 Python AI 服务说话。那边不存数据，要用的内容每次都带过去。 */
@Service
public class AiClient {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
    private final String url, key;
    private volatile JsonNode meta;

    public AiClient(@Value("${yz.ai.url}") String url, @Value("${yz.ai.key}") String key) {
        this.url = url;
        this.key = key;
    }

    /** 评分标准、分档和运行模式。 */
    public JsonNode meta() {
        if (meta == null) meta = call("/meta", null, 5);
        return meta;
    }

    public boolean replay() {
        return "replay".equals(meta().path("mode").asString());
    }

    public JsonNode inspect(Object topic, String title, String text) {
        return call("/inspect", Map.of("topic", topic, "essay", Map.of("title", title, "text", text)), 5);
    }

    public JsonNode settle(Map<String, Integer> scores, JsonNode rules, int typoCount, int punct) {
        return call("/settle", Map.of("scores", scores, "rules", rules, "typo_count", typoCount, "punct", punct), 5);
    }

    public String topicHash(Object topic) {
        return call("/topic-hash", topic, 5).path("topic_hash").asString();
    }

    public JsonNode analyze(Object topic) {
        return call("/analyze", topic, 600);
    }

    /** 构思引导的一条回复。 */
    public JsonNode guide(Object body) {
        return call("/guide", body, 180);
    }

    /** 上次的建议这一版改了没有。 */
    public JsonNode recheck(Object body) {
        return call("/recheck", body, 180);
    }

    /** 把一页手写稿读成文字。 */
    public JsonNode read(byte[] jpeg) {
        return call("/read", Map.of("image", java.util.Base64.getEncoder().encodeToString(jpeg)), 300);
    }

    /** 边评边收。每行一个事件，收到就交给 on；出错抛 ApiException，409 表示这篇要老师自己评。 */
    public void grade(Object body, Consumer<JsonNode> on) {
        try {
            HttpResponse<Stream<String>> r = http.send(request("/grade", body, 1800), HttpResponse.BodyHandlers.ofLines());
            try (Stream<String> lines = r.body()) {
                if (r.statusCode() != 200) throw problem(r.statusCode(), String.join("", lines.toList()));
                boolean[] end = {false};
                lines.filter(s -> !s.isBlank()).map(Json::read).forEach(e -> {
                    String type = e.path("type").asString();
                    if (type.equals("error")) throw new ApiException(502, e.path("error").asString());
                    if (type.equals("end")) end[0] = true;
                    else on.accept(e);
                });
                if (!end[0]) throw new ApiException(502, "评分中途断开了");
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            throw down();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw down();
        }
    }

    private JsonNode call(String path, Object body, int seconds) {
        try {
            HttpResponse<String> r = http.send(request(path, body, seconds), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw problem(r.statusCode(), r.body());
            return Json.read(r.body());
        } catch (IOException e) {
            throw down();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw down();
        }
    }

    private HttpRequest request(String path, Object body, int seconds) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(seconds)).header("X-Key", key);
        return body == null ? b.build() : b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build();
    }

    private static ApiException problem(int status, String body) {
        String said = "";
        try {
            said = Json.read(body).path("error").asString();
        } catch (RuntimeException ignored) {
            // 不是 JSON 就用下面的说法
        }
        return new ApiException(status == 409 || status == 422 ? status : 502, said.isEmpty() ? "AI 服务出错（" + status + "）" : said);
    }

    private static ApiException down() {
        return new ApiException(503, "AI 服务没有启动，请重新运行 start.cmd");
    }
}
