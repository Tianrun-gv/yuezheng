package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.common.Json;
import com.yuezheng.config.Me;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import tools.jackson.databind.JsonNode;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 引导用的素材：学过的课文和新闻，全校老师共用。课文老师核对后启用，新闻老师审核后学生才看得到。 */
@Service
@RequiredArgsConstructor
public class MaterialService {
    /** 从早到晚。班级学到哪一册，就只用这一册和以前的。 */
    static final List<String> BOOKS = List.of("小学", "初中", "必修上册", "必修下册", "选择性必修上册", "选择性必修中册", "选择性必修下册");
    private static final String SITE = "https://www.chinanews.com.cn/", SOURCE = "中国新闻网";
    private static final int MAX_FEED = 1024 * 1024;
    private final TextMaterialMapper texts;
    private final NewsMaterialMapper news;
    private final ClazzProgressMapper progress;
    private final ClazzMemberMapper members;
    private final Access access;
    private final AiClient ai;
    private final Audit audit;
    private final TransactionTemplate tx;
    @Value("${yz.news}")
    private List<String> feeds;

    // ---------- 给引导用 ----------
    /** 没有设过进度的班，只用初中和以前的课文。 */
    String bookOf(long clazz) {
        ClazzProgress p = progress.selectById(clazz);
        return p == null ? "初中" : p.getBook();
    }

    /** 这个班学过的，离现在近的在前。 */
    List<Map<String, Object>> learned(long clazz) {
        int at = BOOKS.indexOf(bookOf(clazz));
        return texts.selectList(Wrappers.<TextMaterial>lambdaQuery().eq(TextMaterial::getEnabled, true).in(TextMaterial::getBook, BOOKS.subList(0, at + 1)).orderByAsc(TextMaterial::getId)).stream()
                .sorted(Comparator.comparingInt((TextMaterial t) -> -BOOKS.indexOf(t.getBook()))).map(MaterialService::show).toList();
    }

    List<Map<String, Object>> approvedNews() {
        return news.selectList(Wrappers.<NewsMaterial>lambdaQuery().eq(NewsMaterial::getStatus, "used").orderByDesc(NewsMaterial::getPublishedOn, NewsMaterial::getId).last("LIMIT 200")).stream().map(MaterialService::show).toList();
    }

    private static List<String> split(String themes) {
        return themes.isBlank() ? List.of() : List.of(themes.split(" "));
    }

    private static Map<String, Object> show(TextMaterial t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("title", t.getTitle());
        m.put("author", t.getAuthor());
        m.put("book", t.getBook());
        m.put("themes", split(t.getThemes()));
        m.put("about", t.getAbout());
        return m;
    }

    private static Map<String, Object> show(NewsMaterial t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("title", t.getTitle());
        m.put("source", t.getSource());
        m.put("url", t.getUrl());
        m.put("date", t.getPublishedOn().toString());
        m.put("themes", split(t.getThemes()));
        return m;
    }

    // ---------- 老师管理 ----------
    public Map<String, Object> view() {
        return Map.of("books", BOOKS, "themes", ai.meta().path("themes"),
                "clazzes", members.clazzesOf(Me.now().id()).stream().map(c -> Map.of("id", c.getId(), "name", c.getName(), "book", bookOf(c.getId()), "set", progress.selectById(c.getId()) != null)).toList(),
                "texts", texts.selectList(Wrappers.<TextMaterial>lambdaQuery().orderByAsc(TextMaterial::getId)).stream().map(t -> {
                    Map<String, Object> m = show(t);
                    m.put("enabled", t.getEnabled());
                    m.put("checked_by", t.getCheckedBy());
                    return m;
                }).toList(),
                "news", news.selectList(Wrappers.<NewsMaterial>lambdaQuery().ne(NewsMaterial::getStatus, "no").orderByDesc(NewsMaterial::getPublishedOn, NewsMaterial::getId).last("LIMIT 300")).stream().map(t -> {
                    Map<String, Object> m = show(t);
                    m.put("status", t.getStatus());
                    return m;
                }).toList());
    }

    private String themes(JsonNode body) {
        Set<String> all = new HashSet<>(), got = new LinkedHashSet<>();
        ai.meta().path("themes").forEach(t -> all.add(t.asString()));
        for (String t : Input.lines(body, "themes", "主题")) {
            if (!all.contains(t)) throw ApiException.bad("没有“" + t + "”这个主题");
            got.add(t);
        }
        if (got.isEmpty() || got.size() > 4) throw ApiException.bad("主题选 1 到 4 个");
        return String.join(" ", got);
    }

    /** 新增，或者核对后修改。老师保存过就算核对过。 */
    @Transactional
    public void saveText(Long id, JsonNode body) {
        TextMaterial t = id == null ? new TextMaterial() : texts.selectById(id);
        if (t == null) throw ApiException.missing("这篇课文");
        if (id == null) {
            t.setTitle(Input.text(body, "title", 60, "篇名", true));
            t.setAuthor(Input.text(body, "author", 40, "作者", true));
        }
        t.setBook(Input.pick(BOOKS, body, "book", "册次"));
        t.setThemes(themes(body));
        t.setAbout(Input.text(body, "about", 100, "写了什么", true));
        t.setEnabled(Input.flag(body, "enabled"));
        t.setCheckedBy(Me.now().name());
        t.setUpdatedAt(LocalDateTime.now());
        if (id == null) texts.insert(t);
        else texts.updateById(t);
        audit.me(id == null ? "新增课文线索" : "核对课文线索", Audit.About.of("《" + t.getTitle() + "》"), t.getEnabled() ? "启用" : "停用");
    }

    /** 整册一起启用或停用。 */
    @Transactional
    public void switchBook(JsonNode body) {
        String book = Input.pick(BOOKS, body, "book", "册次");
        boolean on = Input.flag(body, "on");
        int n = texts.update(Wrappers.<TextMaterial>lambdaUpdate().eq(TextMaterial::getBook, book).set(TextMaterial::getEnabled, on)
                .set(on, TextMaterial::getCheckedBy, Me.now().name()).set(TextMaterial::getUpdatedAt, LocalDateTime.now()));
        audit.me(on ? "启用整册课文" : "停用整册课文", Audit.About.of(book), n + " 篇");
    }

    @Transactional
    public void setBook(long clazz, JsonNode body) {
        access.inClazz(clazz);
        ClazzProgress p = new ClazzProgress();
        p.setClazzId(clazz);
        p.setBook(Input.pick(BOOKS, body, "book", "学到哪一册"));
        p.setUpdatedAt(LocalDateTime.now());
        if (progress.updateById(p) == 0) progress.insert(p);
        audit.me("修改学习进度", new Audit.About(clazz, null, null, p.getBook()), "");
    }

    /** 审核一条新闻：used 给学生用，no 不用，pending 收回。 */
    @Transactional
    public void judgeNews(long id, JsonNode body) {
        NewsMaterial t = news.selectById(id);
        if (t == null) throw ApiException.missing("这条新闻");
        t.setStatus(Input.pick(List.of("used", "no", "pending"), body, "status", "用不用"));
        if (t.getStatus().equals("used")) t.setThemes(themes(body));
        t.setUpdatedAt(LocalDateTime.now());
        news.updateById(t);
        audit.me("审核新闻", Audit.About.of(t.getTitle()), Map.of("used", "可以用", "no", "不用", "pending", "收回").get(t.getStatus()));
    }

    /** 从中国新闻网公开的 RSS 取标题，只存标题、日期和链接。取回来都是待审核。 */
    public int fetchNews() {
        Map<String, NewsMaterial> got = new LinkedHashMap<>();
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        int failed = 0;
        for (String feed : feeds) {
            try {
                HttpResponse<java.io.InputStream> r = http.send(HttpRequest.newBuilder(URI.create(feed)).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofInputStream());
                try (var in = r.body()) {
                    byte[] raw = in.readNBytes(MAX_FEED + 1);
                    if (r.statusCode() != 200 || raw.length > MAX_FEED) failed++;
                    else read(raw).forEach(n -> got.putIfAbsent(n.getUrl(), n));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                failed++;
            }
        }
        if (failed == feeds.size()) throw new ApiException(502, "没有取到新闻，请检查网络后再试");
        Integer n = tx.execute(s -> {
            int added = 0;
            // 两周没人审的就清掉，免得越积越多
            news.delete(Wrappers.<NewsMaterial>lambdaQuery().eq(NewsMaterial::getStatus, "pending").lt(NewsMaterial::getPublishedOn, LocalDate.now().minusDays(14)));
            for (NewsMaterial x : got.values()) {
                if (news.exists(Wrappers.<NewsMaterial>lambdaQuery().eq(NewsMaterial::getUrl, x.getUrl()))) continue;
                news.insert(x);
                added++;
            }
            return added;
        });
        return n == null ? 0 : n;
    }

    static List<NewsMaterial> read(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);  // 不解析外部实体
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        NodeList items = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml)).getElementsByTagName("item");
        List<NewsMaterial> out = new ArrayList<>();
        for (int i = 0; i < items.getLength(); i++) {
            Element e = (Element) items.item(i);
            String title = word(e, "title").replaceAll("&#8226;", "·").replaceAll("\\s+", " "), url = word(e, "link");
            if (title.isEmpty() || title.length() > 200 || !url.startsWith(SITE) || url.length() > 300) continue;
            NewsMaterial n = new NewsMaterial();
            n.setTitle(title);
            n.setUrl(url);
            n.setSource(SOURCE);
            try {
                n.setPublishedOn(ZonedDateTime.parse(word(e, "pubDate"), DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate());
            } catch (DateTimeException x) {
                continue;
            }
            n.setThemes("");
            n.setStatus("pending");
            n.setUpdatedAt(LocalDateTime.now());
            out.add(n);
        }
        return out;
    }

    private static String word(Element e, String tag) {
        NodeList l = e.getElementsByTagName(tag);
        return l.getLength() == 0 ? "" : l.item(0).getTextContent().strip();
    }

    // ---------- 第一次启动 ----------
    /** 内置的课文，库里没有的补上。演示直接启用，正式使用要老师核对后再启用。 */
    void seed(String home, boolean demo) throws IOException {
        Set<String> have = new HashSet<>();
        texts.selectList(null).forEach(t -> have.add(t.getTitle() + "|" + t.getAuthor()));
        String book = "";
        for (String line : Files.readAllLines(Path.of(home, "data", "materials", "texts.txt"))) {
            if (line.startsWith("# ")) book = line.substring(2).strip();
            if (line.isBlank() || line.startsWith("#") || line.startsWith("//")) continue;
            String[] p = line.split("\\|");
            if (have.contains(p[0] + "|" + p[1])) continue;
            TextMaterial t = new TextMaterial();
            t.setTitle(p[0]);
            t.setAuthor(p[1]);
            t.setBook(book);
            t.setThemes(p[2]);
            t.setAbout(p[3]);
            t.setEnabled(demo);
            t.setUpdatedAt(LocalDateTime.now());
            texts.insert(t);
        }
        if (!demo || news.selectCount(null) > 0) return;
        JsonNode f = Json.read(Files.readString(Path.of(home, "demo", "news.json")));
        for (JsonNode r : f.path("rows")) {
            NewsMaterial n = new NewsMaterial();
            n.setTitle(r.get(0).asString());
            n.setUrl(SITE + r.get(1).asString() + ".shtml");
            n.setSource(SOURCE);
            String[] d = r.get(1).asString().split("/");
            n.setPublishedOn(LocalDate.parse(d[1] + "-" + d[2]));
            n.setThemes(r.get(2).asString());
            n.setStatus(r.get(3).asBoolean() ? "used" : "pending");
            n.setUpdatedAt(LocalDateTime.now());
            news.insert(n);
        }
    }
}
